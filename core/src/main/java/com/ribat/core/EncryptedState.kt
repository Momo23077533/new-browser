// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

import java.nio.ByteBuffer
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

class GcmStateCodec(private val edition: Edition, private val key: SecretKey) : EncryptedStateCodec {
    private fun cipher() = Cipher.getInstance("AES/GCM/NoPadding")
    private fun metadata(revision: Long, schema: Int): ByteArray =
        ByteBuffer.allocate(12).putInt(schema).putLong(revision).array()

    private fun bind(cipher: Cipher, header: ByteArray, salt: ByteArray) {
        cipher.updateAAD(edition.saltDomain.toByteArray())
        cipher.updateAAD(header)
        cipher.updateAAD(salt)
    }

    override fun seal(policy: PolicySnapshot, highWater: Long): ByteArray {
        require(highWater >= 0 && policy.revision > highWater)
        val header = metadata(policy.revision, policy.schemaVersion)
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
        }
        require(stream.size() <= 1_048_576)
        return header + salt + nonce + cipher.doFinal(stream.toByteArray())
    }

    override fun open(encoded: ByteArray, highWater: Long): PolicySnapshot {
        require(encoded.size in 56..1_048_632 && highWater >= 0)
        val input = ByteBuffer.wrap(encoded)
        val schema = input.int
        val revision = input.long
        require(schema == 1 && revision >= highWater)
        val salt = ByteArray(16).also { input.get(it) }
        val nonce = ByteArray(12).also { input.get(it) }
        val cipher = cipher()
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, nonce))
        bind(cipher, metadata(revision, schema), salt)
        val bytes = cipher.doFinal(encoded, input.position(), input.remaining())
        return java.io.DataInputStream(bytes.inputStream()).use { data ->
            fun count() = data.readInt().also { require(it in 0..4096) }
            val rules = List(count()) { SiteRule(data.readUTF(), data.readUTF()) }
            val terms = List(count()) { data.readUTF() }
            // Existing schema 1 records predate the optional feed byte.
            val feeds = if (data.available() == 0) FeedSettings() else FeedSettings.fromBits(data.readUnsignedByte())
            require(data.available() == 0)
            PolicySnapshot.restore(revision, schema, rules, terms, feeds)
        }
    }
}
