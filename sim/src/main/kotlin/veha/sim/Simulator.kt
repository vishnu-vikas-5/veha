package veha.sim

import veha.core.*
import veha.jvm.JvmCrypto
import veha.jvm.SqlitePrivateStore
import java.util.PriorityQueue
import kotlin.random.Random

/** Assumed radio behaviour. These are inputs, not measurements of real phones. */
data class Radio(val latencyMs: LongRange = 40L..120L, val bytesPerSecond: Long = 100_000)

class MessageResult(val index: Int, val from: Int, val to: Int, val sentAt: Long) {
    var deliveredAt: Long? = null
    var hops = 0
    var confirmedAt: Long? = null
    var copiesSent = 0
    var receiptCopiesSent = 0
    var timesShown = 0
}

class Hop(val start: Long, val end: Long, val from: Int, val to: Int, val message: Int, val receipt: Boolean, val hops: Int)
class LinkSpan(val a: Int, val b: Int, val start: Long, var end: Long)

class RunResult(
    val scenario: Scenario, val method: String, val seed: Long, val messages: List<MessageResult>,
    val hops: List<Hop>, val links: List<LinkSpan>, val frames: Long, val controlFrames: Long, val bytes: Long,
    val busiestPhoneSends: Int, val mostArrivalsPerEnvelope: Int,
) {
    val delivered get() = messages.count { it.deliveredAt != null }
    val ratio get() = delivered.toDouble() / messages.size
    val confirmedRatio get() = messages.count { it.confirmedAt != null }.toDouble() / messages.size
    val latencies get() = messages.mapNotNull { m -> m.deliveredAt?.let { it - m.sentAt } }
    val avgLatency get() = latencies.takeIf { it.isNotEmpty() }?.average()
    val worstLatency get() = latencies.maxOrNull()
    val copiesPerMessage get() = messages.sumOf { it.copiesSent }.toDouble() / messages.size
    val receiptCopiesPerMessage get() = messages.sumOf { it.receiptCopiesSent }.toDouble() / messages.size
    val duplicates get() = messages.sumOf { maxOf(0, it.timesShown - 1) }
}

/** Runs real core nodes on a virtual clock. The same scenario, routing and seed give the same result. */
class Simulator(
    private val scenario: Scenario, private val routing: Routing, private val method: String,
    private val seed: Long, private val radio: Radio = Radio(),
) {
    private sealed class Event(val at: Long, val order: Long)
    private class Tick(at: Long, order: Long) : Event(at, order)
    private class Compose(at: Long, order: Long, val index: Int) : Event(at, order)
    private class Arrival(at: Long, order: Long, val sentAt: Long, val from: Int, val to: Int, val link: LinkSpan, val bytes: ByteArray) : Event(at, order)

    private class Tag(val message: Int, val receipt: Boolean)

    private inner class SimPhone(val index: Int) : NodeListener {
        val identity = Identity.create(crypto)
        val store = SqlitePrivateStore()
        val node = VehaNode(MemoryRelayStore(), crypto, NodeConfig(routing = routing), { EPOCH + now }, this)
        var sends = 0

        override fun created(digest: Id16, messageId: Id16, isReceipt: Boolean) {
            if (isReceipt) tags[digest] = Tag(checkNotNull(opening), true) else {
                tags[digest] = Tag(composing, false)
                byId[messageId] = composing
            }
        }
        override fun envelopeSent(digest: Id16, peer: String, bytes: Int) {
            sends++
            val tag = tags.getValue(digest)
            if (tag.receipt) results[tag.message].receiptCopiesSent++ else results[tag.message].copiesSent++
        }
        override fun envelopeAccepted(digest: Id16, peer: String, hops: Int) {
            val tag = tags.getValue(digest)
            arrivals.merge(digest to index, 1, Int::plus)
            trace += Hop(frameSentAt, now, peer.toInt(), index, tag.message, tag.receipt, hops)
        }
        override fun messageDelivered(contactId: String, messageId: Id16, hops: Int) {
            val m = byId.getValue(messageId)
            opening = m
            if (results[m].deliveredAt == null) { results[m].deliveredAt = now; results[m].hops = hops }
        }
        override fun statusChanged(contactId: String, messageId: Id16, status: DeliveryStatus, hops: Int) {
            if (status == DeliveryStatus.DELIVERED) results[byId.getValue(messageId)].confirmedAt = now
        }
    }

    private val crypto = JvmCrypto.crypto
    private val random = Random(seed * 31 + 7)
    private var now = 0L
    private var order = 0L
    private var frameSentAt = 0L
    private var composing = 0
    private var opening: Int? = null
    private val queue = PriorityQueue<Event>(compareBy<Event> { it.at }.thenBy { it.order })
    private val results = scenario.messages.mapIndexed { i, m -> MessageResult(i, m.from, m.to, m.at) }
    private val tags = HashMap<Id16, Tag>()
    private val byId = HashMap<Id16, Int>()
    private val arrivals = HashMap<Pair<Id16, Int>, Int>()
    private val trace = mutableListOf<Hop>()
    private val linkHistory = mutableListOf<LinkSpan>()
    private val links = LinkedHashMap<Pair<Int, Int>, LinkSpan>()
    private val lastArrival = HashMap<Pair<Int, Int>, Long>()
    private val pairOrder = buildList {
        for (a in scenario.phones.indices) for (b in a + 1 until scenario.phones.size) add(a to b)
    }.shuffled(Random(seed))
    private var frames = 0L
    private var control = 0L
    private var bytes = 0L
    private val phones = scenario.phones.indices.map { SimPhone(it) }

    fun run(): RunResult {
        for (p in phones) p.node.unlock(Vault(p.identity, p.store))
        for ((a, b) in scenario.messages.map { minOf(it.from, it.to) to maxOf(it.from, it.to) }.distinct()) {
            know(a, b); know(b, a)
        }
        scenario.messages.forEachIndexed { i, m -> queue += Compose(m.at, order++, i) }
        queue += Tick(0, order++)
        while (queue.isNotEmpty()) {
            val e = queue.remove()
            if (e.at > scenario.durationMs) break
            now = e.at
            when (e) {
                is Tick -> {
                    updateLinks()
                    phones.forEach { if (scenario.phones[it.index].isOn(now)) transmit(it.index, it.node.tick()) }
                    queue += Tick(now + SECOND, order++)
                }
                is Compose -> {
                    // The user types while the phone is off-line too; the message simply waits.
                    composing = e.index
                    val m = scenario.messages[e.index]
                    transmit(m.from, phones[m.from].node.send(m.to.toString(), label(e.index)).second)
                }
                is Arrival -> if (links[key(e.from, e.to)] === e.link && scenario.phones[e.to].isOn(now)) {
                    frameSentAt = e.sentAt
                    transmit(e.to, phones[e.to].node.onFrame(e.from.toString(), e.bytes))
                }
            }
        }
        links.values.forEach { it.end = scenario.durationMs }
        // Counted from what the recipient's database would show, not from the node's own events.
        for (r in results) r.timesShown = phones[r.to].store.contacts()
            .sumOf { c -> phones[r.to].store.messages(c.id).count { it.direction == Direction.IN && it.text == label(r.index) } }
        phones.forEach { it.store.close() }
        return RunResult(scenario, method, seed, results, trace, linkHistory, frames, control, bytes,
            phones.maxOf { it.sends }, arrivals.values.maxOrNull() ?: 0)
    }

    private fun label(i: Int) = "message ${i + 1}"
    private fun key(a: Int, b: Int) = minOf(a, b) to maxOf(a, b)

    private fun know(a: Int, b: Int) {
        phones[a].store.upsertContact(Contact(b.toString(), scenario.phones[b].name, phones[b].identity.public, ContactState.VERIFIED, 0))
        phones[a].node.refreshContacts()
    }

    private fun updateLinks() {
        for ((pair, link) in links.toList()) if (!scenario.inRange(pair.first, pair.second, now)) {
            links.remove(pair)
            link.end = now
            transmit(pair.first, phones[pair.first].node.onDisconnected(pair.second.toString()))
            transmit(pair.second, phones[pair.second].node.onDisconnected(pair.first.toString()))
        }
        val degree = IntArray(phones.size)
        links.keys.forEach { (a, b) -> degree[a]++; degree[b]++ }
        for ((a, b) in pairOrder) {
            if (a to b in links || degree[a] >= scenario.maxLinks || degree[b] >= scenario.maxLinks || !scenario.inRange(a, b, now)) continue
            val link = LinkSpan(a, b, now, now)
            links[a to b] = link
            linkHistory += link
            degree[a]++; degree[b]++
            transmit(a, phones[a].node.onConnected(b.toString()))
            transmit(b, phones[b].node.onConnected(a.toString()))
        }
    }

    private fun transmit(from: Int, out: List<Outbound>) {
        if (!scenario.phones[from].isOn(now)) return
        for (o in out) {
            val to = o.peer.toInt()
            val link = links[key(from, to)] ?: continue
            frames++
            if (o.bytes[0] != TRANSFER) control++
            bytes += o.bytes.size
            if (random.nextDouble() < scenario.loss) continue
            val delay = random.nextLong(radio.latencyMs.first, radio.latencyMs.last + 1) + o.bytes.size * 1000L / radio.bytesPerSecond
            val at = maxOf(now + delay, lastArrival[from to to] ?: 0) // Frames on one link stay in order.
            lastArrival[from to to] = at
            queue += Arrival(at, order++, now, from, to, link, o.bytes)
        }
    }

    private companion object {
        const val EPOCH = 1_800_000_000_000L
        const val TRANSFER: Byte = 3
    }
}
