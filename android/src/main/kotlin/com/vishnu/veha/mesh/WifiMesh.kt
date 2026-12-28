package com.vishnu.veha.mesh

import android.content.Context
import android.net.wifi.WifiManager
import android.os.SystemClock
import com.vishnu.veha.Engine
import veha.lan.LanListener
import veha.lan.LanMesh
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * Links to laptops and phones on the same Wi-Fi or hotspot. It runs only during search windows
 * and while there is something to exchange. The link code is tested on computers; UNTESTED on phones.
 */
class WifiMesh(context: Context, private val engine: Engine, private val appOpen: () -> Boolean) {
    // Android ignores group announcements to save power unless an app holds this.
    private val lock = context.applicationContext.getSystemService(WifiManager::class.java).createMulticastLock("veha:wifi").apply { setReferenceCounted(false) }
    private var lan: LanMesh? = null
    private val linked = ConcurrentHashMap.newKeySet<String>()
    @Volatile private var usedAt = 0L

    val busy get() = linked.isNotEmpty()

    /** Called about once a second, like [NearbyMesh.search] and tick together. */
    fun update(search: Boolean) {
        val idle = SystemClock.elapsedRealtime() - usedAt > IDLE
        if (search && lan == null) open() else if (!search && !appOpen() && idle && lan != null) close(true)
    }

    fun stop() = close(false)

    private fun open() {
        usedAt = SystemClock.elapsedRealtime()
        val fresh = try { LanMesh(Listener()) } catch (_: IOException) { return }
        lock.acquire()
        lan = fresh
        engine.transmitWifi = { frames -> frames.forEach { if (it.peer in linked) { usedAt = SystemClock.elapsedRealtime(); fresh.send(it.peer, it.bytes) } } }
        fresh.start()
    }

    private fun close(running: Boolean) {
        engine.transmitWifi = {}
        lan?.close()
        lan = null
        if (lock.isHeld) lock.release()
        engine.wifiChanged(running, Engine.Radio())
    }

    private inner class Listener : LanListener {
        private var nearby = emptySet<String>()
        private var problem: String? = null
        override fun connected(peer: String) { usedAt = SystemClock.elapsedRealtime(); linked += peer; engine.peerConnected(peer); show() }
        override fun gone(peer: String) { linked -= peer; engine.peerGone(peer); show() }
        override fun received(peer: String, frame: ByteArray) { usedAt = SystemClock.elapsedRealtime(); engine.received(peer, frame) }
        override fun changed(nearby: Set<String>, problem: String?) { this.nearby = nearby; this.problem = problem; show() }
        private fun show() { if (lan != null) engine.wifiChanged(true, Engine.Radio(true, nearby.toList(), linked.toSet(), problem)) }
    }

    private companion object { const val IDLE = 20_000L }
}
