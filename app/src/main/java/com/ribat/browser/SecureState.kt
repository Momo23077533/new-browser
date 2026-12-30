// SPDX-License-Identifier: MPL-2.0
package com.ribat.browser

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.AtomicFile
import com.ribat.core.ClockSource
import com.ribat.core.Edition
import com.ribat.core.GcmStateCodec
import com.ribat.core.PolicySnapshot
import com.ribat.core.StateStore
import java.io.File
import java.security.KeyStore
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class DeviceClock(private val app: Context) : ClockSource {
    override fun elapsedRealtime() = SystemClock.elapsedRealtime()
    override fun wallTime() = System.currentTimeMillis()
    override fun bootId() = Settings.Global.getInt(
        app.contentResolver, Settings.Global.BOOT_COUNT, -1
    ).toLong()
}

/** Alias generations survive app-file rollback. An interrupted key rotation fails closed. */
class SecureState(context: Context) : StateStore {
    private val edition = Edition(context.packageName)
    private val file = AtomicFile(File(context.noBackupFilesDir, edition.filename))
    private val keys by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    private fun generations() = keys.aliases().toList()
        .filter { it.startsWith(edition.keyPrefix) }
        .map { it.removePrefix(edition.keyPrefix).toLong() }

    @Synchronized
    override fun read(): PolicySnapshot? {
        val floor = generations().maxOrNull()
        if (floor == null) {
            check(!file.baseFile.exists())
            return null
        }
        val key = keys.getKey(edition.keyPrefix + floor, null) as SecretKey
        return GcmStateCodec(edition, key).open(file.readFully(), floor).also {
            check(it.generation == floor)
        }
    }

    @Synchronized
    override fun save(policy: PolicySnapshot) {
        val previous = generations()
        val floor = previous.maxOrNull() ?: 0L
        require(policy.generation == floor + 1)
        val spec = KeyGenParameterSpec.Builder(
            edition.keyPrefix + policy.generation,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        ).setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build()
        val key = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
        val bytes = GcmStateCodec(edition, key).seal(policy, floor)
        val stream = file.startWrite()
        try {
            stream.write(bytes)
            file.finishWrite(stream)
        } catch (error: Exception) {
            file.failWrite(stream)
            throw error
        }
        check(read()?.generation == policy.generation)
        previous.forEach { keys.deleteEntry(edition.keyPrefix + it) }
    }
}
