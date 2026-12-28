package veha.core

/** Keeps everything in memory. Used by large simulations. */
class MemoryRelayStore : RelayStore {
    private val items = LinkedHashMap<Id16, Carried>()
    private val seen = HashMap<Id16, Long>()
    private var keys = listOf<TagKey>()
    private val met = mutableListOf<Encounter>()
    private var bytes = 0L

    override fun insert(item: Carried) {
        if (items.putIfAbsent(item.digest, item) == null) bytes += item.size
    }
    override fun get(digest: Id16) = items[digest]
    override fun offerable(now: Long) = items.values.filter { it.envelope.expiresAt > now }.sortedBy { it.receivedAt }
    override fun waitingForMe() = items.values.filter { it.forMe }.sortedBy { it.receivedAt }
    override fun markOpened(digest: Id16) = update(digest) { copy(it, forMe = false, opened = true) }
    override fun replaceEnvelope(digest: Id16, envelope: Envelope) = update(digest) { copy(it, envelope = envelope) }
    override fun recordHandoff(digest: Id16, copiesGiven: Int) =
        update(digest) { copy(it, copies = maxOf(1, it.copies - copiesGiven), handoffs = it.handoffs + 1) }
    override fun handoffs(messageId: Id16) =
        items.values.filter { it.mine && it.envelope.id == messageId }.maxOfOrNull { it.handoffs } ?: 0
    override fun deleteMine(messageId: Id16) =
        items.values.filter { it.mine && it.envelope.id == messageId }.forEach { delete(it.digest) }
    override fun delete(digest: Id16) { items.remove(digest)?.let { bytes -= it.size } }
    override fun totalBytes() = bytes
    override fun carriedForOthers(now: Long) = items.values.count { !it.protected && !it.opened && it.envelope.expiresAt > now }
    override fun evictionCandidate(): Id16? = items.values.filter { !it.protected }
        .groupBy { Id16(it.envelope.relayPk.copyOf(16)) to Id16(it.envelope.relayPk.copyOfRange(16, 32)) }.values
        .maxByOrNull { group -> group.sumOf { it.size } }
        ?.minBy { it.receivedAt }?.digest

    override fun markSeen(digest: Id16, expiresAt: Long) { seen.putIfAbsent(digest, expiresAt) }
    override fun hasSeen(digest: Id16) = digest in seen
    override fun purgeExpired(now: Long): Int {
        val old = items.values.filter { it.envelope.expiresAt <= now }.map { it.digest }
        old.forEach(::delete)
        seen.values.removeIf { it <= now }
        return old.size
    }

    override fun replaceTagKeys(keys: List<TagKey>) { this.keys = keys.sortedBy { it.contactId } }
    override fun tagKeys() = keys

    override fun encounterStarted(peerAlias: String, at: Long) { met += Encounter(peerAlias, at, null) }
    override fun encounterEnded(peerAlias: String, at: Long) {
        for (i in met.indices) if (met[i].peerAlias == peerAlias && met[i].endedAt == null) met[i] = met[i].copy(endedAt = at)
    }
    override fun encounters(since: Long) = met.filter { it.startedAt >= since }.sortedBy { it.startedAt }
    override fun purgeEncounters(before: Long): Int {
        val size = met.size
        met.removeAll { it.startedAt < before }
        return size - met.size
    }

    private fun update(digest: Id16, change: (Carried) -> Carried) { items.computeIfPresent(digest) { _, v -> change(v) } }
    private fun copy(c: Carried, forMe: Boolean = c.forMe, copies: Int = c.copies, handoffs: Int = c.handoffs, envelope: Envelope = c.envelope, opened: Boolean = c.opened) =
        Carried(c.digest, envelope, c.receivedAt, c.mine, forMe, copies, handoffs, c.size, opened)
}
