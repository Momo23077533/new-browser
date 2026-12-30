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
import com.ribat.core.GenerationStorage
import com.ribat.core.GenerationStore
import com.ribat.core.readLegacyPolicy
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

class SecureState(context: Context) : StateStore by GenerationStore(AndroidGenerations(context))

private class AndroidGenerations(context: Context) : GenerationStorage {
    private val edition = Edition(context.packageName)
    private val dir = context.noBackupFilesDir
    private val original = AtomicFile(File(dir, edition.filename))
    private val slot = edition.keyPrefix + "slot."
    private val marker = edition.keyPrefix + "committed."
    private val keys by lazy { KeyStore.getInstance("AndroidKeyStore").apply { load(null) } }

    private fun file(g: Long) = AtomicFile(File(dir, edition.filename + "." + g))
    private fun ids(prefix: String) = keys.aliases().toList().mapNotNull {
        if (it.startsWith(prefix)) it.removePrefix(prefix).toLongOrNull() else null
    }

    private fun generate(alias: String): SecretKey {
        val spec = KeyGenParameterSpec.Builder(alias,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256).setRandomizedEncryptionRequired(true).build()
        return KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
            .apply { init(spec) }.generateKey()
    }

    override fun committed() = ids(marker).maxOrNull()

    private fun decode(alias: String, bytes: ByteArray, g: Long): PolicySnapshot {
        val key = keys.getKey(alias, null) as SecretKey
        return GcmStateCodec(edition, key).open(bytes, g).also { check(it.generation == g) }
    }

    override fun legacy(): PolicySnapshot? {
        val aliases = ids(edition.keyPrefix)
        val missing = !original.baseFile.exists() && !File(dir, edition.filename + ".bak").exists()
        return readLegacyPolicy(aliases, if (missing) null else original.readFully()) { g, bytes ->
            decode(edition.keyPrefix + g, bytes, g)
        }
    }

    override fun open(generation: Long) =
        decode(slot + generation, file(generation).readFully(), generation)

    override fun stage(snapshot: PolicySnapshot, floor: Long) {
        val g = snapshot.generation
        val key = generate(slot + g)
        val bytes = GcmStateCodec(edition, key).seal(snapshot, floor)
        val atomic = file(g)
        val stream = atomic.startWrite()
        try {
            stream.write(bytes)
            stream.fd.sync()
            atomic.finishWrite(stream)
        } catch (error: Exception) {
            atomic.failWrite(stream)
            throw error
        }
        check(atomic.readFully().contentEquals(bytes))
        val fd = android.system.Os.open(dir.absolutePath, android.system.OsConstants.O_RDONLY, 0)
        try { android.system.Os.fsync(fd) } finally { android.system.Os.close(fd) }
    }

    override fun mark(generation: Long) {
        // Unique non-exportable marker created only after the encrypted file was synced and verified.
        generate(marker + generation)
    }

    override fun discardExcept(committed: Long?) {
        for (g in ids(slot)) if (g != committed) {
            file(g).delete()
            keys.deleteEntry(slot + g)
        }
        if (committed != null) {
            ids(marker).filter { it < committed }.forEach { keys.deleteEntry(marker + it) }
            ids(edition.keyPrefix).forEach { keys.deleteEntry(edition.keyPrefix + it) }
            original.delete()
        }
    }
}
