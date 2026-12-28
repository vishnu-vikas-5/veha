package veha.lan

import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.IOException
import java.net.DatagramPacket
import java.net.InetAddress
import java.net.InetSocketAddress
import java.net.MulticastSocket
import java.net.NetworkInterface
import java.net.ServerSocket
import java.net.Socket
import java.nio.ByteBuffer
import java.security.SecureRandom
import java.util.concurrent.ArrayBlockingQueue
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/** All calls arrive on background threads. */
interface LanListener {
    fun connected(peer: String)
    fun gone(peer: String)
    fun received(peer: String, frame: ByteArray)
    fun changed(nearby: Set<String>, problem: String?)
}

/**
 * Carries frames between Veha devices on the same Wi-Fi or hotspot. No internet is used:
 * announcements are limited to the local network and links go straight from device to device.
 *
 * Anyone on the network may connect, because relaying for strangers is the point. Nothing here
 * is encrypted by this class; envelopes protect themselves.
 */
class LanMesh(private val listener: LanListener, private val port: Int = PORT) : AutoCloseable {
    /** Random, unrelated to the identity, and new each time the app starts. */
    val alias: String = ByteArray(ALIAS).also(SecureRandom()::nextBytes).hex()

    private class Seen(val address: InetSocketAddress, val since: Long, @Volatile var at: Long, @Volatile var retryAt: Long = 0)
    private class Link(val socket: Socket, val out: ArrayBlockingQueue<ByteArray> = ArrayBlockingQueue(QUEUE))

    private val server = ServerSocket(0, 50)
    private val seen = ConcurrentHashMap<String, Seen>()
    private val links = ConcurrentHashMap<String, Link>()
    private val connecting = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var open = false
    @Volatile private var udp: MulticastSocket? = null
    @Volatile private var shown: Pair<Set<String>, String?>? = null

    fun start() {
        open = true
        run("accept") { while (open) { val s = server.accept(); if (links.size < MAX_LINKS) run("inbound") { talk(s, null) } else s.close() } }
        run("listen") { listen() }
        run("announce") { announce() }
    }

    fun send(peer: String, frame: ByteArray) {
        val link = links[peer] ?: return
        // A peer that stops reading is dropped, so it cannot fill our memory.
        if (!link.out.offer(frame)) link.socket.close()
    }

    override fun close() {
        open = false
        server.close()
        udp?.close()
        links.values.forEach { it.socket.close() }
    }

    // ---- finding each other ----

    private fun listen() {
        while (open) try {
            MulticastSocket(null).use { s ->
                s.reuseAddress = true
                s.bind(InetSocketAddress(port))
                udp = s
                networks().forEach { try { s.joinGroup(InetSocketAddress(GROUP, port), it) } catch (_: IOException) {} }
                val buffer = ByteArray(64)
                while (open) {
                    val p = DatagramPacket(buffer, buffer.size)
                    s.receive(p)
                    heard(p)
                }
            }
        } catch (_: IOException) { pause(5_000) }
    }

    private fun heard(p: DatagramPacket) {
        if (p.length != BEACON) return
        val b = ByteBuffer.wrap(p.data, 0, p.length)
        if (ByteArray(MAGIC.size).also(b::get).contentEquals(MAGIC).not()) return
        val peer = ByteArray(ALIAS).also(b::get).hex()
        val tcp = b.getShort().toInt() and 0xffff
        if (peer == alias || tcp == 0) return
        val now = now()
        val known = seen[peer]
        if (known != null) known.at = now else if (seen.size < MAX_SEEN) seen[peer] = Seen(InetSocketAddress(p.address, tcp), now, now)
        publish()
    }

    private fun announce() {
        val beacon = ByteBuffer.allocate(BEACON).put(MAGIC).put(alias.unhex()).putShort(server.localPort.toShort()).array()
        while (open) {
            var sent = false
            for (network in networks()) {
                // Some routers drop multicast between Wi-Fi devices, so broadcast as well.
                val targets = listOf(GROUP) + network.interfaceAddresses.mapNotNull { it.broadcast }
                for (to in targets) try {
                    MulticastSocket().use { s -> s.networkInterface = network; s.timeToLive = 1; s.broadcast = true; s.send(DatagramPacket(beacon, beacon.size, to, port)) }
                    sent = true
                } catch (_: IOException) {}
            }
            val now = now()
            seen.entries.removeIf { now - it.value.at > FORGET && !links.containsKey(it.key) }
            for ((peer, s) in seen) if (worthCalling(peer, s, now)) {
                connecting += peer
                s.retryAt = now + RETRY
                run("outbound") { try { talk(Socket().apply { connect(s.address, 4_000) }, peer) } finally { connecting -= peer } }
            }
            publish(if (sent) null else "Could not search. Join a Wi-Fi network or turn on a hotspot.")
            pause(INTERVAL)
        }
    }

    /** Both sides see each other. The lower alias calls, and the other waits a while before trying too. */
    private fun worthCalling(peer: String, s: Seen, now: Long) =
        !links.containsKey(peer) && peer !in connecting && links.size < MAX_LINKS && now >= s.retryAt && (alias < peer || now - s.since > HIGHER_WAITS)

    // ---- talking ----

    private fun talk(socket: Socket, expected: String?) = socket.use {
        socket.tcpNoDelay = true
        socket.soTimeout = 5_000
        val input = DataInputStream(socket.getInputStream().buffered())
        val output = DataOutputStream(socket.getOutputStream().buffered())
        output.write(MAGIC); output.write(alias.unhex()); output.flush()
        if (!ByteArray(MAGIC.size).also(input::readFully).contentEquals(MAGIC)) return@use
        val peer = ByteArray(ALIAS).also(input::readFully).hex()
        if (peer == alias || (expected != null && peer != expected)) return@use
        val link = Link(socket)
        if (links.putIfAbsent(peer, link) != null) return@use
        try {
            listener.connected(peer)
            publish()
            run("write") {
                try {
                    while (!socket.isClosed) {
                        val frame = link.out.poll(KEEP_ALIVE, TimeUnit.MILLISECONDS)
                        output.writeInt(frame?.size ?: 0)
                        frame?.let(output::write)
                        if (link.out.isEmpty()) output.flush()
                    }
                } finally { socket.close() }
            }
            socket.soTimeout = SILENCE
            while (true) {
                val size = input.readInt()
                if (size !in 0..MAX_FRAME) break
                if (size > 0) listener.received(peer, ByteArray(size).also(input::readFully))
            }
        } finally {
            links.remove(peer, link)
            seen[peer]?.retryAt = now() + RETRY
            listener.gone(peer)
            publish()
        }
    }

    private fun publish(problem: String? = shown?.second) {
        val next = (seen.keys + links.keys).toSet() to problem
        if (next != shown) { shown = next; listener.changed(next.first, next.second) }
    }

    private fun networks() = try {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && it.supportsMulticast() && !it.isPointToPoint && it.inetAddresses.toList().any { a -> a is java.net.Inet4Address } }
    } catch (_: IOException) { emptyList() }

    private fun run(what: String, block: () -> Unit) = thread(isDaemon = true, name = "veha-lan-$what") {
        try { block() } catch (_: IOException) {} catch (_: InterruptedException) {}
    }
    private fun pause(ms: Long) = Thread.sleep(ms)
    private fun now() = System.nanoTime() / 1_000_000

    companion object {
        const val PORT = 48_625
        const val MAX_FRAME = 32_000
        private val GROUP: InetAddress = InetAddress.getByName("239.86.69.72")
        private val MAGIC = "VEHA1".toByteArray()
        private const val ALIAS = 6
        private val BEACON = MAGIC.size + ALIAS + 2
        private const val INTERVAL = 3_000L
        private const val HIGHER_WAITS = 7_000L
        private const val RETRY = 5_000L
        private const val FORGET = 15_000L
        private const val KEEP_ALIVE = 10_000L
        private const val SILENCE = 30_000
        private const val QUEUE = 1_000
        private const val MAX_LINKS = 16
        private const val MAX_SEEN = 200
    }
}

private fun ByteArray.hex() = joinToString("") { "%02x".format(it) }
private fun String.unhex() = chunked(2).map { it.toInt(16).toByte() }.toByteArray()
