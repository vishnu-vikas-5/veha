package veha.lan

import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.*
import org.junit.jupiter.api.Test
import java.net.DatagramPacket
import java.net.DatagramSocket
import java.net.InetAddress
import java.util.Collections
import kotlin.random.Random

/** Real sockets on this computer. Each test uses its own port, so a running Veha is not disturbed. */
class LanMeshTest {
    private class Side(port: Int) : LanListener {
        val linked = Collections.synchronizedSet(LinkedHashSet<String>())
        val frames = Collections.synchronizedList(ArrayList<ByteArray>())
        var opened = 0
        @Volatile var nearby = emptySet<String>()
        @Volatile var problem: String? = null
        override fun connected(peer: String) { opened++; linked += peer }
        override fun gone(peer: String) { linked -= peer }
        override fun received(peer: String, frame: ByteArray) { frames += frame }
        override fun changed(nearby: Set<String>, problem: String?) { this.nearby = nearby; this.problem = problem }
        val mesh = LanMesh(this, port)
    }
    private val port = Random.nextInt(50_000, 60_000)
    private val sides = ArrayList<Side>()
    private fun side() = Side(port).also { sides += it; it.mesh.start() }
    private fun until(what: String, ms: Long = 15_000, check: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!check()) { if (System.currentTimeMillis() > end) fail<Unit>(what); Thread.sleep(20) }
    }
    @AfterEach fun close() = sides.forEach { it.mesh.close() }

    @Test fun `two devices find each other, link once, and frames arrive whole and in order`() {
        val a = side(); val b = side()
        until("linked") { b.mesh.alias in a.linked && a.mesh.alias in b.linked }
        val sent = List(300) { Random.nextBytes(Random.nextInt(1, LanMesh.MAX_FRAME)) }
        sent.forEach { a.mesh.send(b.mesh.alias, it) }
        until("all frames") { b.frames.size == sent.size }
        sent.zip(b.frames.toList()).forEach { (x, y) -> assertArrayEquals(x, y) }
        Thread.sleep(8_000)
        assertEquals(1, a.opened); assertEquals(1, b.opened)
        assertNull(a.problem)
    }

    @Test fun `closing one side is noticed by the other`() {
        val a = side(); val b = side()
        until("linked") { a.linked.isNotEmpty() && b.linked.isNotEmpty() }
        b.mesh.close()
        until("gone") { a.linked.isEmpty() }
        until("forgotten", 25_000) { a.nearby.isEmpty() }
    }

    @Test fun `junk on the port and strangers with other protocols do no harm`() {
        val a = side()
        val loop = InetAddress.getLoopbackAddress()
        DatagramSocket().use { s -> repeat(200) { val junk = Random.nextBytes(Random.nextInt(0, 64)); s.send(DatagramPacket(junk, junk.size, loop, port)) } }
        val b = side()
        until("still links") { b.mesh.alias in a.linked }
        assertEquals(setOf(b.mesh.alias), a.nearby)
    }
}
