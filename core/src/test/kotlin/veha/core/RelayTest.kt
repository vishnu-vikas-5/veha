package veha.core

import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test

class RelayTest {
    private val hour = NodeConfig.HOUR

    private fun line(n: Int, config: NodeConfig = NodeConfig()): Pair<Net, List<Phone>> {
        val net = Net(config)
        val phones = (0 until n).map { net.phone("p$it") }
        net.introduce(phones.first(), phones.last())
        return net to phones
    }
    private fun Net.chain(p: List<Phone>) = p.zipWithNext().forEach { (a, b) -> link(a, b) }

    @Test fun `delivers through a relay that cannot read it, and the receipt returns`() {
        val (net, p) = line(3)
        net.chain(p)
        val id = p[0].say(p[2], "hello")
        assertEquals(listOf("hello"), p[2].inbox(p[0]))
        assertEquals(DeliveryStatus.DELIVERED, p[0].status(p[2], id).status)
        assertEquals(2, p[0].status(p[2], id).hops)
        assertTrue(p[1].private.contacts().isEmpty() && p[1].relay.waitingForMe().isEmpty())
        assertEquals(0, p[0].relay.handoffs(id), "a delivered message leaves my queue")
    }

    @Test fun `store and forward works when the phones are never connected together`() {
        val (net, p) = line(3)
        val id = p[0].say(p[2], "later")
        assertEquals(DeliveryStatus.QUEUED, p[0].status(p[2], id).status)
        net.meet(p[0], p[1])
        assertEquals(DeliveryStatus.RELAYED, p[0].status(p[2], id).status)
        assertEquals(1, p[0].status(p[2], id).hops)
        net.pass(3 * hour)
        net.meet(p[1], p[2])
        assertEquals(listOf("later"), p[2].inbox(p[0]))
        net.meet(p[1], p[0])
        assertEquals(DeliveryStatus.DELIVERED, p[0].status(p[2], id).status)
    }

    @Test fun `a loop of phones delivers once and goes quiet`() {
        val (net, p) = line(4)
        for (i in p.indices) for (j in i + 1 until p.size) net.link(p[i], p[j])
        p[0].say(p[3], "once")
        net.pass(31_000)
        val before = net.frames
        repeat(20) { net.pass(31_000) }
        assertEquals(before, net.frames, "nothing left to say")
        assertEquals(1, p[3].seen.delivered.size)
        assertTrue(p.all { it.seen.accepted <= 2 }, "each phone takes the message and the receipt at most once")
    }

    @Test fun `the hop limit stops a message`() {
        val config = NodeConfig(maxHops = 3)
        val (reachNet, reach) = line(4, config)
        reachNet.chain(reach)
        reach[0].say(reach[3], "three hops")
        assertEquals(1, reach[3].inbox(reach[0]).size)

        val (net, p) = line(5, config)
        net.chain(p)
        p[0].say(p[4], "four hops")
        assertEquals(0, p[4].inbox(p[0]).size)
        assertEquals(1, p[3].seen.accepted)
        assertTrue(p[4].seen.rejections.isEmpty(), "the last relay must not even offer it")
    }

    @Test fun `a relay that ignores the hop limit is refused`() {
        val net = Net()
        val a = net.phone("a"); val b = net.phone("b")
        net.link(a, b)
        val spent = Sealer(crypto).seal(a.identity, b.identity.public, Content.Text(net.now, "x"), Id16(crypto.randomBytes(16)), net.now, hour, 3)
            .withHopCount(3)
        val digest = spent.digest(crypto)
        b.node.onFrame("a", Wire.summaries(listOf(Frame.Offer(digest, spent.id, spent.recipientTag, true, 2))).single())
        b.node.onFrame("a", Wire.transfers(listOf(Frame.Item(1, spent))).single())
        assertEquals(listOf(Rejection.HOP_LIMIT), b.seen.rejections)
        assertEquals(0L, b.relay.totalBytes())
    }

    @Test fun `a worn-out copy recovers when a shorter route appears`() {
        val (net, p) = line(5, NodeConfig(maxHops = 3))
        net.chain(p)
        p[0].say(p[4], "round the long way")
        assertEquals(0, p[4].inbox(p[0]).size)
        val before = p[3].seen.accepted
        net.link(p[0], p[3])
        assertEquals(1, p[4].inbox(p[0]).size)
        assertEquals(before, p[3].seen.accepted - 1, "only the receipt was transferred to it, not the message again")
    }

    @Test fun `expired messages are dropped and the sender is told`() {
        val (net, p) = line(3)
        val id = p[0].say(p[2], "old")
        net.meet(p[0], p[1])
        net.pass(48 * hour + 1)
        net.meet(p[1], p[2])
        assertEquals(0, p[2].inbox(p[0]).size)
        assertEquals(DeliveryStatus.EXPIRED, p[0].status(p[2], id).status)
        assertEquals(0L, p[1].relay.totalBytes())
    }

    @Test fun `a tampering relay is rejected and an honest one still delivers`() {
        val net = Net()
        val a = net.phone("a"); val bad = net.phone("bad"); val good = net.phone("good"); val b = net.phone("b")
        net.introduce(a, b)
        a.say(b, "intact")
        net.meet(a, bad); net.meet(a, good)
        net.tap = { from, to, bytes ->
            if (from == "bad" && to == "b" && bytes[0] == 3.toByte())
                bytes.copyOf().also { it[it.size - 1] = (it.last().toInt() xor 1).toByte() } else bytes
        }
        net.link(bad, b)
        assertTrue(b.inbox(a).isEmpty())
        assertTrue(b.seen.rejections.isNotEmpty())
        net.link(good, b)
        net.pass(11_000)
        assertEquals(listOf("intact"), b.inbox(a))
    }

    @Test fun `a phone that alters the signature is caught before storing`() {
        val net = Net()
        val a = net.phone("a"); val b = net.phone("b"); net.introduce(a, b)
        val sigStart = 1 + 6 + Envelope.HEADER + 1
        net.tap = { _, _, x -> if (x[0] == 3.toByte()) x.copyOf().also { it[sigStart] = (it[sigStart].toInt() xor 1).toByte() } else x }
        a.say(b, "x"); net.link(a, b)
        assertEquals(listOf(Rejection.BAD_SIGNATURE), b.seen.rejections)
        assertEquals(0L, b.relay.totalBytes())
    }

    @Test fun `replayed frames never show a message twice`() {
        val net = Net()
        val a = net.phone("a"); val b = net.phone("b"); net.introduce(a, b)
        val captured = mutableListOf<ByteArray>()
        net.tap = { from, _, x -> if (from == "a" && x[0] == 3.toByte()) captured += x; x }
        net.link(a, b)
        a.say(b, "one")
        repeat(3) { captured.toList().forEach { b.node.onFrame("a", it) } }
        assertEquals(1, b.inbox(a).size)
        assertEquals(1, b.seen.delivered.size)
        assertTrue(Rejection.DUPLICATE in b.seen.rejections)
        net.pass(49 * hour)
        captured.forEach { b.node.onFrame("a", it) }
        assertEquals(1, b.inbox(a).size)
    }

    @Test fun `envelopes nobody asked for are refused`() {
        val net = Net()
        val a = net.phone("a"); val b = net.phone("b")
        net.link(a, b)
        val e = Sealer(crypto).seal(a.identity, b.identity.public, Content.Text(net.now, "spam"), Id16(crypto.randomBytes(16)), net.now, hour, 7)
        b.node.onFrame("a", Wire.transfers(listOf(Frame.Item(1, e))).single())
        assertEquals(listOf(Rejection.UNREQUESTED), b.seen.rejections)
        assertEquals(0L, b.relay.totalBytes())
    }

    @Test fun `a flooding sender is limited, but others still get through`() {
        val config = NodeConfig(senderBurst = 5, senderPerHour = 5)
        val net = Net(config)
        val spammer = net.phone("spammer"); val other = net.phone("other"); val relay = net.phone("relay"); val to = net.phone("to")
        net.introduce(spammer, to); net.introduce(other, to)
        repeat(30) { spammer.say(to, "spam $it") }
        other.say(to, "real")
        net.meet(spammer, relay)
        assertEquals(5, relay.seen.accepted)
        assertTrue(Rejection.RATE_LIMITED in relay.seen.rejections)
        net.meet(other, relay)
        assertEquals(6, relay.seen.accepted)
    }

    @Test fun `one neighbour cannot exceed its allowance`() {
        val net = Net(NodeConfig(neighbourBurst = 10, neighbourPerHour = 1))
        val a = net.phone("a"); val relay = net.phone("relay"); val to = net.phone("to"); net.introduce(a, to)
        repeat(30) { a.say(to, "m$it") }
        net.meet(a, relay)
        assertEquals(10, relay.seen.accepted)
    }

    @Test fun `eviction removes the heaviest sender's oldest and never mine`() {
        val size = 256 + 48 + Envelope.HEADER + 1 + 64
        val config = NodeConfig(storageCapBytes = size * 6L)
        val net = Net()
        val heavy = net.phone("heavy"); val light = net.phone("light"); val to = net.phone("to")
        val relay = net.phone("relay", config)
        net.introduce(heavy, to); net.introduce(light, to); net.introduce(relay, to)
        val mine = relay.say(to, "mine, and the oldest of all")
        net.pass(1000)
        light.say(to, "light"); net.meet(light, relay)
        val sent = (0 until 6).map { net.pass(1000); val id = heavy.say(to, "h$it"); net.meet(heavy, relay); id }
        val held = relay.relay.offerable(net.now).map { it.envelope.id }
        assertTrue(relay.relay.totalBytes() <= config.storageCapBytes)
        assertTrue(mine in held)
        assertEquals(sent.takeLast(4), held.filter { it in sent })
        assertEquals(6, held.size)
    }

    @Test fun `when my own messages fill the cap, sending fails clearly and nothing is lost`() {
        val size = 256 + 48 + Envelope.HEADER + 1 + 64
        val net = Net(NodeConfig(storageCapBytes = size * 2L))
        val a = net.phone("a"); val b = net.phone("b"); net.introduce(a, b)
        a.say(b, "1"); a.say(b, "2")
        assertThrows(StorageFullException::class.java) { a.node.send("b", "3") }
        assertEquals(2, a.relay.offerable(net.now).size)
        assertEquals(2, a.private.messages("b").size)
    }

    @Test fun `a locked phone still relays, and opens its own mail after unlocking`() {
        val (net, p) = line(3)
        p[1].node.lock(); p[2].node.lock()
        net.chain(p)
        val id = p[0].say(p[2], "sealed")
        assertEquals(1, p[2].relay.waitingForMe().size)
        assertTrue(p[2].seen.delivered.isEmpty())
        assertEquals(DeliveryStatus.RELAYED, p[0].status(p[2], id).status)
        net.pump("p2", p[2].node.unlock(p[2].vault))
        assertEquals(listOf("sealed"), p[2].inbox(p[0]))
        assertEquals(DeliveryStatus.DELIVERED, p[0].status(p[2], id).status)
    }

    @Test fun `strangers cannot put a message in my inbox`() {
        val net = Net()
        val stranger = net.phone("stranger"); val me = net.phone("me")
        stranger.knows(me)
        stranger.say(me, "buy now")
        net.link(stranger, me)
        assertTrue(me.seen.delivered.isEmpty())
    }

    @Test fun `lost frames recover on the next summary`() {
        val net = Net()
        val a = net.phone("a"); val b = net.phone("b"); net.introduce(a, b)
        val r = java.util.Random(3)
        net.link(a, b)
        net.tap = { _, _, x -> if (r.nextInt(100) < 40) null else x }
        repeat(10) { a.say(b, "m$it") }
        repeat(200) { net.pass(5_000) }
        assertEquals(10, b.inbox(a).size)
        assertEquals(10, b.seen.delivered.size)
    }

    @Test fun `when the chosen neighbour leaves, another that has it is asked`() {
        val net = Net()
        val a = net.phone("a"); val r1 = net.phone("r1"); val r2 = net.phone("r2"); val b = net.phone("b")
        net.introduce(a, b)
        a.say(b, "x")
        net.meet(a, r1); net.meet(a, r2)
        net.tap = { from, _, x -> if (from == "r1" && x[0] == 3.toByte()) null else x }
        net.link(r1, b); net.link(r2, b)
        assertTrue(b.inbox(a).isEmpty())
        net.unlink(r1, b)
        assertEquals(listOf("x"), b.inbox(a))
    }
}

class SprayTest {
    private val config = NodeConfig(routing = Routing.SprayAndWait(8))

    @Test fun `copies halve at each handoff and never exceed the budget`() {
        val net = Net(config)
        val a = net.phone("a"); val b = net.phone("b"); val others = (0 until 12).map { net.phone("r$it") }
        net.introduce(a, b)
        a.say(b, "x")
        others.forEach { net.meet(a, it) }
        val holders = others.filter { it.seen.accepted == 1 }
        assertEquals(listOf(4, 2, 1), holders.map { it.relay.offerable(net.now).single().copies })
        assertEquals(1, a.relay.offerable(net.now).single().copies)
    }

    @Test fun `a single copy waits for the recipient`() {
        val net = Net(NodeConfig(routing = Routing.SprayAndWait(2)))
        val a = net.phone("a"); val r = net.phone("r"); val x = net.phone("x"); val b = net.phone("b")
        net.introduce(a, b)
        val id = a.say(b, "wait")
        net.meet(a, r); net.meet(r, x)
        assertEquals(0, x.seen.accepted)
        net.meet(r, b)
        assertEquals(listOf("wait"), b.inbox(a))
        net.meet(b, a)
        assertEquals(DeliveryStatus.DELIVERED, a.status(b, id).status)
    }

    @Test fun `an unacknowledged handoff does not lose copies`() {
        val net = Net(config)
        val a = net.phone("a"); val r = net.phone("r"); val b = net.phone("b"); net.introduce(a, b)
        a.say(b, "x")
        net.tap = { _, _, bytes -> if (bytes[0] == 3.toByte()) null else bytes }
        net.meet(a, r)
        assertEquals(8, a.relay.offerable(net.now).single().copies)
    }
}
