// SPDX-License-Identifier: Apache-2.0
package com.ribat.core

/** A commit is a durable marker outside the restorable file set. Staging never advances it. */
interface GenerationStorage {
    fun committed(): Long?
    fun legacy(): PolicySnapshot?
    fun open(generation: Long): PolicySnapshot
    fun stage(snapshot: PolicySnapshot, floor: Long)
    fun mark(generation: Long)
    fun discardExcept(committed: Long?)
}

class GenerationStore(private val storage: GenerationStorage) : StateStore {
    companion object {
        private val writer = Any()
    }

    override fun read(): PolicySnapshot? = synchronized(writer) {
        val floor = storage.committed()
        // Never probe earlier generations if the committed record is absent or fails authentication.
        val current = if (floor == null) storage.legacy()
            else storage.open(floor).also { check(it.generation == floor) }
        storage.discardExcept(floor)
        current
    }

    override fun save(policy: PolicySnapshot) = synchronized(writer) {
        val floor = read()?.generation ?: 0L
        require(policy.generation == floor + 1)
        storage.stage(policy, floor)
        val verified = storage.open(policy.generation)
        check(verified.generation == policy.generation && verified.revision == policy.revision)
        storage.mark(policy.generation)
        check(storage.committed() == policy.generation)
        storage.discardExcept(policy.generation)
    }
}

/** Legacy aliases predate commit markers. Only generation 1 could have been created
 * before the first (empty) policy file existed. Never infer a higher floor from
 * a single in-flight successor. The header only selects a key for authenticated open. */
fun readLegacyPolicy(
    aliases: Collection<Long>,
    record: ByteArray?,
    authenticate: (Long, ByteArray) -> PolicySnapshot,
): PolicySnapshot? {
    if (record == null) {
        check(aliases.isEmpty() || aliases.singleOrNull() == 1L)
        return null
    }
    require(record.size >= 12)
    val generation = java.nio.ByteBuffer.wrap(record).getLong(4)
    check(generation in 1..PolicySnapshot.MAX_REVISION && generation in aliases &&
        aliases.all { it <= generation + 1 })
    return authenticate(generation, record).also { check(it.generation == generation) }
}
