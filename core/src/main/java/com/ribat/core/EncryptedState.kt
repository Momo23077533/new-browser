// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.nio.ByteBuffer
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec
import javax.crypto.Cipher
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

data class Edition(val id: String) {
    init { require(id.matches(Regex("[a-z][a-z0-9_.]{1,95}"))) }
    val filename = "$id.state"
    val keyPrefix = "$id.policy."
    val saltDomain = "$id.salt"
}

interface StateStore {
    fun read(): PolicySnapshot?
    fun save(policy: PolicySnapshot)
}

interface EncryptedStateCodec {
    fun seal(policy: PolicySnapshot, highWater: Long): ByteArray
    fun open(encoded: ByteArray, highWater: Long): PolicySnapshot
}

enum class RecordType { DEVICE, BACKUP }

class GcmStateCodec(
    private val edition: Edition, private val key: SecretKey,
    private val type: RecordType = RecordType.DEVICE,
) : EncryptedStateCodec {
    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")
    private fun metadata(revision: Long, schema: Int): ByteArray =
        ByteBuffer.allocate(12).putInt(schema).putLong(revision).array()

    private fun bind(cipher: Cipher, header: ByteArray, salt: ByteArray) {
        cipher.updateAAD(edition.saltDomain.toByteArray())
        if (ByteBuffer.wrap(header).int >= 2) {
            cipher.updateAAD(("ribat.policy." + type.name).toByteArray())
        } else require(type == RecordType.DEVICE)
        cipher.updateAAD(header)
        cipher.updateAAD(salt)
    }

    override fun seal(policy: PolicySnapshot, highWater: Long): ByteArray {
        require(highWater >= 0 && policy.generation > highWater)
        val header = metadata(policy.generation, policy.schemaVersion)
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        val cipher = cipher()
        cipher.init(Cipher.ENCRYPT_MODE, key)
        val nonce = cipher.iv
        require(nonce.size == 12)
        bind(cipher, header, salt)
        val stream = java.io.ByteArrayOutputStream()
        java.io.DataOutputStream(stream).use { out ->
            require(policy.rules.size <= 4096 && policy.terms.size <= 4096)
            out.writeInt(policy.rules.size)
            policy.rules.forEach { out.writeUTF(it.hostPattern); out.writeUTF(it.pathPattern) }
            out.writeInt(policy.terms.size)
            policy.terms.forEach(out::writeUTF)
            out.writeByte(policy.feeds.bits())
            if (policy.schemaVersion in 2..4) {
                out.writeLong(policy.revision)
                out.writeLong(policy.focus.untilUtcMs)
                out.writeLong(policy.focus.verifiedFloor)
                out.writeInt(policy.focus.rules.size)
                for (rule in policy.focus.rules) {
                    out.writeUTF(rule.target)
                    out.writeUTF(rule.kind.name)
                    out.writeInt(rule.minutes)
                    out.writeInt(rule.days)
                    out.writeInt(rule.start)
                    out.writeInt(rule.end)
                    out.writeUTF(rule.zone)
                }
                out.writeInt(policy.focus.usage.size)
                policy.focus.usage.forEach { (target, usage) ->
                    out.writeUTF(target)
                    out.writeLong(usage.day)
                    out.writeLong(usage.millis)
                }
                if (policy.schemaVersion >= 3) {
                    out.writeBoolean(policy.voice.enabled)
                    out.writeBoolean(policy.voice.stereo)
                    if (policy.schemaVersion >= 4) out.writeByte(policy.vision.code)
                }
            }
        }
        require(stream.size() <= 1_048_576)
        return header + salt + nonce + cipher.doFinal(stream.toByteArray())
    }

    override fun open(encoded: ByteArray, highWater: Long): PolicySnapshot {
        require(encoded.size in 56..1_048_632 && highWater >= 0)
        val input = ByteBuffer.wrap(encoded)
        val schema = input.int
        val generation = input.long
        require(schema in 1..4 && generation >= highWater)
        val salt = ByteArray(16).also { input.get(it) }
        val nonce = ByteArray(12).also { input.get(it) }
        val cipher = cipher()
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        bind(cipher, metadata(generation, schema), salt)
        val bytes = cipher.doFinal(encoded, input.position(), input.remaining())
        return java.io.DataInputStream(bytes.inputStream()).use { data ->
            fun count() = data.readInt().also { require(it in 0..4096) }
            val rules = List(count()) { SiteRule(data.readUTF(), data.readUTF()) }
            val terms = List(count()) { data.readUTF() }
            // Existing schema 1 records predate the optional feed byte.
            val feeds = if (schema == 1 && data.available() == 0) FeedSettings() else FeedSettings.fromBits(data.readUnsignedByte())
            val revision = if (schema == 1) generation else data.readLong()
            val focus = if (schema == 1) FocusState() else {
                val until = data.readLong()
                val floor = data.readLong()
                val entries = List(count().also { require(it <= 512) }) {
                    FocusRule(data.readUTF(), RuleKind.valueOf(data.readUTF()), data.readInt(),
                        data.readInt(), data.readInt(), data.readInt(), data.readUTF())
                }
                val usage = mutableMapOf<String, Usage>()
                repeat(count().also { require(it <= 512) }) {
                    require(usage.put(data.readUTF(), Usage(data.readLong(), data.readLong())) == null)
                }
                FocusState(entries, usage, until, floor)
            }
            fun flag() = data.readUnsignedByte().also { require(it in 0..1) } == 1
            val voice = if (schema >= 3) VoiceSettings(flag(), flag()) else VoiceSettings()
            val vision = if (schema >= 4) VisionMode.decode(data.readUnsignedByte()) else VisionMode.OFF
            require(data.available() == 0)
            PolicySnapshot.restore(revision, schema, rules, terms, feeds, focus, generation, voice, vision)
        }
    }
}

/** Portable v2 format. The prefix fixes the KDF and cost, and the salt selects the GCM key. */
class PortableBackup(private val edition: Edition) {
    private val magic = "RIBAT02".toByteArray()

    private fun codec(password: CharArray, salt: ByteArray): GcmStateCodec {
        require(password.size in 12..1024)
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        return try {
            val key = SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
            try { GcmStateCodec(edition, SecretKeySpec(key, "AES"), RecordType.BACKUP) }
            finally { key.fill(0) }
        } finally { spec.clearPassword() }
    }

    fun export(policy: PolicySnapshot, password: CharArray): ByteArray {
        require(policy.schemaVersion in 2..4)
        val salt = ByteArray(16).also { java.security.SecureRandom().nextBytes(it) }
        return magic + salt + codec(password, salt).seal(policy, 0)
    }

    fun open(bytes: ByteArray, password: CharArray): PolicySnapshot {
        val offset = magic.size + 16
        require(bytes.size in (offset + 56)..MAX_BYTES && bytes.copyOf(magic.size).contentEquals(magic))
        return codec(password, bytes.copyOfRange(magic.size, offset))
            .open(bytes.copyOfRange(offset, bytes.size), 0)
    }

    companion object { const val MAX_BYTES = 1_048_655 }
}
