package veha.core

data class NodeConfig(
    val routing: Routing = Routing.Epidemic,
    val maxHops: Int = Envelope.DEFAULT_MAX_HOPS,
    val lifetimeMs: Long = 48 * HOUR,
    val storageCapBytes: Long = 50L * 1024 * 1024,
    val maxAcceptedLifetimeMs: Long = 7 * 24 * HOUR,
    val clockSkewMs: Long = 10 * 60_000,
    val requestTimeoutMs: Long = 10_000,
    val summaryIntervalMs: Long = 30_000,
    val purgeIntervalMs: Long = 60_000,
    val refusalMs: Long = 10 * 60_000,
    val senderBurst: Int = 60,
    val senderPerHour: Int = 120,
    val neighbourBurst: Int = 500,
    val neighbourPerHour: Int = 2_000,
    val maxInvalidPerConnection: Int = 20,
) {
    init {
        require(maxHops in 1..Envelope.HOP_CEILING)
        require(lifetimeMs in 60_000..maxAcceptedLifetimeMs)
    }
    companion object { const val HOUR = 3_600_000L }
}

class Outbound(val peer: String, val bytes: ByteArray)

class StorageFullException : Exception("Storage is full of your own undelivered messages")
class LockedException : Exception("Unlock Veha first")

enum class Rejection { MALFORMED, UNREQUESTED, WRONG_DIGEST, BAD_SIGNATURE, EXPIRED, BAD_TIME, HOP_LIMIT, DUPLICATE, RATE_LIMITED, STORAGE_FULL, CANNOT_OPEN }

/** Observes a node. None of these carry message text. */
interface NodeListener {
    fun created(digest: Id16, messageId: Id16, isReceipt: Boolean) {}
    fun envelopeSent(digest: Id16, peer: String, bytes: Int) {}
    fun envelopeAccepted(digest: Id16, peer: String, hops: Int) {}
    fun rejected(reason: Rejection) {}
    /** Another phone confirmed it now holds a copy. */
    fun handedOver(messageId: Id16, mine: Boolean, peer: String) {}
    /** Something addressed to me arrived while locked. It may be a message or a receipt. */
    fun arrivedWhileLocked() {}
    fun messageDelivered(contactId: String, messageId: Id16, hops: Int) {}
    fun statusChanged(contactId: String, messageId: Id16, status: DeliveryStatus, hops: Int) {}
}

/** What becomes available after authentication. */
class Vault(val identity: Identity, val store: PrivateStore)

/**
 * One phone. It has no threads, timers or sockets: the caller feeds in connections, frames
 * and ticks, and transmits the returned frames. Calls must not overlap.
 */
class VehaNode(
    private val relay: RelayStore,
    private val crypto: Crypto,
    config: NodeConfig,
    private val clock: () -> Long,
    private val listener: NodeListener = object : NodeListener {},
    private val newId: () -> Id16 = { Id16(crypto.randomBytes(Id16.SIZE)) },
) {
    private class Grant(val copies: Int, val deadline: Long)
    private class Pending(val peer: String, val forMe: Boolean, val deadline: Long)
    private class Connection(var nextSummary: Long) {
        val known = HashSet<Id16>()
        val offered = LinkedHashMap<Id16, Boolean>()
        val grants = HashMap<Id16, Grant>()
        var invalid = 0
    }

    private var config = config
    private val sealer = Sealer(crypto)
    private val routing = config.routing
    private val connections = LinkedHashMap<String, Connection>()
    private val pending = LinkedHashMap<Id16, Pending>()
    private val senders = RateLimiter<Id16>(config.senderBurst, config.senderPerHour)
    private val neighbours = RateLimiter<String>(config.neighbourBurst, config.neighbourPerHour)
    private val refused = object : LinkedHashMap<Id16, Long>() {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<Id16, Long>) = size > 10_000
    }
    private var tagKeys = relay.tagKeys()
    private var vault: Vault? = null
    private var nextPurge = 0L
    private val out = mutableListOf<Outbound>()

    val isUnlocked get() = vault != null
    val peers: Set<String> get() = connections.keys.toSet()

    /** Applies to new messages and to the next time space is needed. */
    fun updateLimits(lifetimeMs: Long, storageCapBytes: Long) {
        config = config.copy(lifetimeMs = lifetimeMs, storageCapBytes = storageCapBytes)
    }

    // ---- lock state ----

    fun unlock(vault: Vault): List<Outbound> = run {
        this.vault = vault
        refreshContacts()
        relay.waitingForMe().forEach { openWaiting(it) }
        syncStatuses()
    }

    fun lock() { vault = null }

    /** Call after contacts change. */
    fun refreshContacts() {
        val v = vault ?: throw LockedException()
        relay.replaceTagKeys(v.store.contacts().map { TagKey(it.id, sealer.tagKey(v.identity, it.identity), it.identity) })
        tagKeys = relay.tagKeys()
    }

    // ---- my messages ----

    /** Returns the new message and the frames to transmit now. */
    fun send(contactId: String, text: String): Pair<StoredMessage, List<Outbound>> {
        val v = vault ?: throw LockedException()
        val now = clock()
        val contact = requireNotNull(v.store.contact(contactId)) { "unknown contact" }
        lateinit var message: StoredMessage
        val frames = run {
            val id = newId()
            val envelope = createMine(v, contact, Content.Text(now, text), id)
            message = StoredMessage(id, contactId, Direction.OUT, text, now, envelope.expiresAt, DeliveryStatus.QUEUED, 0)
            check(v.store.insertMessage(message)) { "message ID collision" }
        }
        return message to frames
    }

    private fun createMine(v: Vault, to: Contact, content: Content, id: Id16): Envelope {
        val now = clock()
        val envelope = sealer.seal(v.identity, to.identity, content, id, now, config.lifetimeMs, config.maxHops)
        val digest = envelope.digest(crypto)
        val item = Carried(digest, envelope, now, mine = true, forMe = false, routing.initialCopies, 0, envelope.encode().size)
        if (!store(item)) throw StorageFullException()
        relay.markSeen(digest, seenUntil(envelope))
        listener.created(digest, id, content is Content.Receipt)
        announce(item)
        return envelope
    }

    // ---- connections ----

    fun onConnected(peer: String): List<Outbound> = run {
        if (peer in connections) return@run
        val now = clock()
        val c = Connection(now + config.summaryIntervalMs)
        connections[peer] = c
        relay.encounterStarted(peer, now)
        summarise(peer, c)
    }

    fun onDisconnected(peer: String): List<Outbound> = run {
        if (connections.remove(peer) == null) return@run
        relay.encounterEnded(peer, clock())
        val lost = pending.filterValues { it.peer == peer }.keys.toList()
        lost.forEach { pending.remove(it) }
        requestElsewhere(lost)
    }

    fun onFrame(peer: String, bytes: ByteArray): List<Outbound> = run {
        val c = connections[peer] ?: return@run
        if (c.invalid >= config.maxInvalidPerConnection) return@run
        when (val frame = Wire.decode(bytes)) {
            null -> { c.invalid++; listener.rejected(Rejection.MALFORMED) }
            is Frame.Summary -> onSummary(peer, c, frame)
            is Frame.Request -> onRequest(peer, c, frame)
            is Frame.Transfer -> onTransfer(peer, c, frame)
            is Frame.Ack -> onAck(peer, c, frame)
        }
    }

    /** Call about once a second while connected, and rarely otherwise. */
    fun tick(): List<Outbound> = run {
        val now = clock()
        if (now >= nextPurge) {
            nextPurge = now + config.purgeIntervalMs
            relay.purgeExpired(now)
            refused.values.removeIf { it <= now }
            syncStatuses()
        }
        val late = pending.filterValues { it.deadline <= now }
        late.forEach { (digest, p) ->
            pending.remove(digest)
            connections[p.peer]?.offered?.remove(digest)
        }
        requestElsewhere(late.keys.toList())
        for ((peer, c) in connections) {
            c.grants.values.removeIf { it.deadline <= now }
            if (now >= c.nextSummary) {
                c.nextSummary = now + config.summaryIntervalMs
                summarise(peer, c)
            }
        }
    }

    // ---- protocol ----

    private fun summarise(peer: String, c: Connection) {
        val offers = relay.offerable(clock()).filter { it.envelope.ttl > 0 && it.digest !in c.known }.map(::offer)
        Wire.summaries(offers).forEach { emit(peer, it) }
    }

    private fun announce(item: Carried) {
        if (item.envelope.ttl <= 0) return
        for ((peer, c) in connections) {
            if (item.digest !in c.known) Wire.summaries(listOf(offer(item))).forEach { emit(peer, it) }
        }
    }

    private fun offer(c: Carried) =
        Frame.Offer(c.digest, c.envelope.id, c.envelope.recipientTag, routing.hasSpare(c.copies), c.envelope.hopCount)

    private fun onSummary(peer: String, c: Connection, frame: Frame.Summary) {
        val now = clock()
        val wanted = mutableListOf<Id16>()
        for (o in frame.offers) {
            if (c.known.size < MAX_TRACKED) c.known += o.digest
            shorten(o)
            if (relay.hasSeen(o.digest) || (refused[o.digest] ?: 0) > now) continue
            val forMe = match(o.id, o.tag) != null
            if (!forMe && !o.spare) continue
            if (c.offered.size >= MAX_TRACKED) break
            c.offered[o.digest] = forMe
            wanted += o.digest
        }
        request(peer, c, wanted)
    }

    /**
     * My copy may have wandered until it ran out of hops, and dedupe would then block a copy that
     * came a shorter way. If a neighbour's count is lower, take the count without the download.
     */
    private fun shorten(o: Frame.Offer) {
        val held = relay.get(o.digest) ?: return
        if (held.envelope.ttl > 0 || o.hops + 1 >= held.envelope.hopCount) return
        relay.replaceEnvelope(o.digest, held.envelope.withHopCount(o.hops + 1))
        announce(checkNotNull(relay.get(o.digest)))
    }

    private fun request(peer: String, c: Connection, digests: List<Id16>) {
        val now = clock()
        val wants = digests.filter { it !in pending && neighbours.tryTake(peer, now) }.map { d ->
            val forMe = c.offered.getValue(d)
            pending[d] = Pending(peer, forMe, now + config.requestTimeoutMs)
            Frame.Want(d, forMe)
        }
        Wire.requests(wants).forEach { emit(peer, it) }
    }

    /** The first choice failed, so ask another connected phone that offered the same thing. */
    private fun requestElsewhere(digests: List<Id16>) {
        digests.filter { !relay.hasSeen(it) }
            .mapNotNull { d -> connections.entries.firstOrNull { d in it.value.offered }?.let { it.key to d } }
            .groupBy({ it.first }, { it.second })
            .forEach { (peer, ds) -> request(peer, connections.getValue(peer), ds) }
    }

    private fun onRequest(peer: String, c: Connection, frame: Frame.Request) {
        val now = clock()
        val items = mutableListOf<Frame.Item>()
        for (want in frame.wants) {
            val held = relay.get(want.digest) ?: continue
            if (held.envelope.ttl <= 0 || held.envelope.expiresAt <= now) continue
            val given = if (want.forMe) 1 else {
                val reserved = connections.values.sumOf { it.grants[want.digest]?.copies ?: 0 }
                routing.grant(held.copies - reserved)
            }
            if (given == 0) continue
            val spent = if (want.forMe) 0 else routing.spent(given)
            c.grants[want.digest] = Grant(spent, now + 3 * config.requestTimeoutMs)
            items += Frame.Item(given, held.envelope)
            listener.envelopeSent(want.digest, peer, held.size)
        }
        Wire.transfers(items).forEach { emit(peer, it) }
    }

    private fun onTransfer(peer: String, c: Connection, frame: Frame.Transfer) {
        val accepted = mutableListOf<Id16>()
        val retry = mutableListOf<Id16>()
        for (item in frame.items) {
            val digest = item.envelope.digest(crypto)
            val asked = pending[digest]
            if (asked == null || asked.peer != peer) {
                if (relay.hasSeen(digest)) accepted += digest else c.invalid++
                listener.rejected(if (relay.hasSeen(digest)) Rejection.DUPLICATE else Rejection.UNREQUESTED)
                continue
            }
            pending.remove(digest)
            c.offered.remove(digest)
            val problem = accept(peer, digest, item)
            if (problem == null) { accepted += digest; continue }
            listener.rejected(problem)
            when (problem) {
                Rejection.BAD_SIGNATURE -> { c.invalid++; retry += digest }
                Rejection.HOP_LIMIT -> retry += digest
                else -> refused[digest] = clock() + config.refusalMs
            }
        }
        Wire.acks(accepted).forEach { emit(peer, it) }
        requestElsewhere(retry)
    }

    private fun accept(peer: String, digest: Id16, item: Frame.Item): Rejection? {
        val now = clock()
        val e = item.envelope
        if (relay.hasSeen(digest)) return Rejection.DUPLICATE
        if (e.expiresAt <= now) return Rejection.EXPIRED
        if (e.createdAt > now + config.clockSkewMs || e.expiresAt <= e.createdAt ||
            e.expiresAt - e.createdAt > config.maxAcceptedLifetimeMs) return Rejection.BAD_TIME
        val hops = e.hopCount + 1
        if (hops > e.maxHops) return Rejection.HOP_LIMIT
        if (!e.signatureValid(crypto)) return Rejection.BAD_SIGNATURE
        val forMe = match(e.id, e.recipientTag) != null
        if (!forMe && !senders.tryTake(Id16(crypto.hash(16, e.relayPk)), now)) return Rejection.RATE_LIMITED

        val received = e.withHopCount(hops)
        val carried = Carried(digest, received, now, mine = false, forMe, item.copies, 0, received.encode().size)
        if (!store(carried)) return Rejection.STORAGE_FULL
        relay.markSeen(digest, seenUntil(e))
        listener.envelopeAccepted(digest, peer, hops)
        announce(carried)
        if (forMe) if (vault != null) openWaiting(carried) else listener.arrivedWhileLocked()
        return null
    }

    private fun onAck(peer: String, c: Connection, frame: Frame.Ack) {
        var mine = false
        for (digest in frame.digests) {
            val grant = c.grants.remove(digest) ?: continue
            c.known += digest
            relay.recordHandoff(digest, grant.copies)
            val held = relay.get(digest) ?: continue
            listener.handedOver(held.envelope.id, held.mine, peer)
            mine = mine || held.mine
        }
        if (mine) syncStatuses()
    }

    // ---- reading what is for me ----

    private fun match(id: Id16, tag: Id16): TagKey? = tagKeys.firstOrNull { sealer.tag(it.key, it.sender, id) == tag }

    private fun openWaiting(item: Carried) {
        val v = vault ?: return
        val e = item.envelope
        val contact = match(e.id, e.recipientTag)?.let { v.store.contact(it.contactId) }
        val content = contact?.let { sealer.open(v.identity, it.identity, e) }
        if (contact == null || content == null) {
            listener.rejected(Rejection.CANNOT_OPEN)
            relay.markOpened(item.digest)
            return
        }
        when (content) {
            is Content.Text -> {
                val new = v.store.insertMessage(
                    StoredMessage(e.id, contact.id, Direction.IN, content.text, content.sentAt, e.expiresAt, DeliveryStatus.DELIVERED, e.hopCount),
                )
                if (new) listener.messageDelivered(contact.id, e.id, e.hopCount)
                if (!v.store.hasReceipt(contact.id, e.id, Direction.OUT)) {
                    try {
                        createMine(v, contact, Content.Receipt(clock(), e.id, e.hopCount), newId())
                    } catch (_: StorageFullException) {
                        return // Still waiting, so the receipt is retried at the next unlock.
                    }
                    v.store.recordReceipt(contact.id, e.id, Direction.OUT, e.hopCount, clock())
                }
            }
            is Content.Receipt -> onReceipt(v, contact, content)
        }
        relay.markOpened(item.digest)
    }

    private fun onReceipt(v: Vault, contact: Contact, receipt: Content.Receipt) {
        val message = v.store.message(contact.id, receipt.messageId) ?: return
        if (message.direction != Direction.OUT) return
        val hops = receipt.hops.coerceIn(1, Envelope.HOP_CEILING)
        if (!v.store.recordReceipt(contact.id, receipt.messageId, Direction.IN, hops, clock())) return
        v.store.updateStatus(contact.id, receipt.messageId, DeliveryStatus.DELIVERED, hops)
        relay.deleteMine(receipt.messageId)
        listener.statusChanged(contact.id, receipt.messageId, DeliveryStatus.DELIVERED, hops)
    }

    private fun syncStatuses() {
        val v = vault ?: return
        val now = clock()
        for (m in v.store.undelivered()) {
            val status = when {
                m.expiresAt <= now -> DeliveryStatus.EXPIRED
                m.status == DeliveryStatus.QUEUED && relay.handoffs(m.id) > 0 -> DeliveryStatus.RELAYED
                else -> continue
            }
            // The sender only knows about its own handoff, so this is never more than one hop.
            val hops = if (status == DeliveryStatus.RELAYED) 1 else m.hops
            v.store.updateStatus(m.contactId, m.id, status, hops)
            listener.statusChanged(m.contactId, m.id, status, hops)
        }
    }

    // ---- storage ----

    /** Inserts, then evicts other people's envelopes until under the cap. False if it did not fit. */
    private fun store(item: Carried): Boolean {
        if (item.size > config.storageCapBytes) return false
        relay.insert(item)
        if (relay.totalBytes() > config.storageCapBytes) relay.purgeExpired(clock())
        while (relay.totalBytes() > config.storageCapBytes) {
            val victim = relay.evictionCandidate() ?: item.digest
            relay.delete(victim)
            if (victim == item.digest) return false
        }
        return true
    }

    private fun seenUntil(e: Envelope) = e.expiresAt + config.clockSkewMs

    private fun emit(peer: String, bytes: ByteArray) { out += Outbound(peer, bytes) }

    private inline fun run(block: () -> Unit): List<Outbound> {
        out.clear()
        block()
        return out.toList()
    }

    private companion object { const val MAX_TRACKED = 20_000 }
}
