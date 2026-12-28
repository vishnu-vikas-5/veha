package com.vishnu.veha.mesh

import android.annotation.SuppressLint
import android.content.Context
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import com.google.android.gms.common.ConnectionResult
import com.google.android.gms.common.GoogleApiAvailability
import com.google.android.gms.nearby.Nearby
import com.google.android.gms.nearby.connection.AdvertisingOptions
import com.google.android.gms.nearby.connection.ConnectionInfo
import com.google.android.gms.nearby.connection.ConnectionLifecycleCallback
import com.google.android.gms.nearby.connection.ConnectionResolution
import com.google.android.gms.nearby.connection.DiscoveredEndpointInfo
import com.google.android.gms.nearby.connection.DiscoveryOptions
import com.google.android.gms.nearby.connection.EndpointDiscoveryCallback
import com.google.android.gms.nearby.connection.Payload
import com.google.android.gms.nearby.connection.PayloadCallback
import com.google.android.gms.nearby.connection.PayloadTransferUpdate
import com.google.android.gms.nearby.connection.Strategy
import com.vishnu.veha.Engine
import veha.core.Outbound
import veha.core.toHex
import java.security.SecureRandom

/**
 * Carries frames between phones with Nearby Connections. Links are accepted from anyone,
 * because relaying for strangers is the point; every envelope protects itself.
 *
 * All state is touched on the main thread. UNTESTED on real phones.
 */
@SuppressLint("MissingPermission") // MeshService checks permissions before starting this.
class NearbyMesh(private val context: Context, private val engine: Engine, private val appOpen: () -> Boolean) {
    private val client = Nearby.getConnectionsClient(context)
    private val main = Handler(Looper.getMainLooper())

    /** Random, unrelated to the identity, and replaced whenever the service restarts. */
    private val myAlias = ByteArray(6).also(SecureRandom()::nextBytes).toHex()

    private class Seen(val alias: String, var at: Long, var tries: Int = 0)
    private class Synced(val at: Long, val cargo: Long)
    private val seen = HashMap<String, Seen>()
    private val linked = HashMap<String, Long>()
    private val connecting = HashSet<String>()
    private val synced = HashMap<String, Synced>()
    private var searching = false
    private var problem: String? = null
    private var retryAt = 0L

    var lastNeighbourAt: Long? = null; private set
    val busy get() = linked.isNotEmpty() || connecting.isNotEmpty()

    fun start() { engine.transmit = { frames -> main.post { transmit(frames) } } }

    fun stop() {
        engine.transmit = {}
        search(false)
        client.stopAllEndpoints()
        linked.keys.toList().forEach(::closed)
        connecting.clear()
        seen.clear()
        publish(false)
    }

    fun search(on: Boolean) {
        if (on == searching || (on && SystemClock.elapsedRealtime() < retryAt)) return
        searching = on
        if (on) {
            client.startAdvertising(myAlias, SERVICE, connections, AdvertisingOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).setLowPower(false).build())
                .addOnFailureListener { failed() }
            client.startDiscovery(SERVICE, discovery, DiscoveryOptions.Builder().setStrategy(Strategy.P2P_CLUSTER).build())
                .addOnSuccessListener { problem = null; publish(true) }
                .addOnFailureListener { failed() }
        } else {
            client.stopAdvertising()
            client.stopDiscovery()
        }
        publish(true)
    }

    /** Says why instead of pretending to search, and tries again in half a minute. */
    private fun failed() {
        if (!searching) return
        client.stopAdvertising()
        client.stopDiscovery()
        searching = false
        retryAt = SystemClock.elapsedRealtime() + RETRY_SEARCH
        val services = GoogleApiAvailability.getInstance().isGooglePlayServicesAvailable(context) == ConnectionResult.SUCCESS
        problem = if (services) "Could not search. Check that Bluetooth and Wi-Fi are on." else "This phone needs Google Play Services to find others."
        publish(true)
    }

    /** Called about once a second while searching or linked. */
    fun tick() {
        val now = SystemClock.elapsedRealtime()
        seen.values.removeIf { now - it.at > FORGET && it.alias !in linkedAliases() }
        val idle = if (appOpen()) IDLE_OPEN else IDLE
        linked.filterValues { now - it > idle }.keys.toList().forEach { client.disconnectFromEndpoint(it); closed(it) }
        if (searching) seen.forEach { (id, s) -> if (worthConnecting(id, s, now)) connect(id, s) }
        publish(true)
    }

    private fun worthConnecting(id: String, s: Seen, now: Long): Boolean {
        if (id in linked || id in connecting || linked.size + connecting.size >= MAX_LINKS || s.tries >= MAX_TRIES) return false
        // Both phones see each other. The lower alias calls first; the other waits, then tries anyway.
        val patience = (if (myAlias < s.alias) 0 else HIGHER_WAITS) + s.tries * RETRY
        if (now - s.at < patience) return false
        val last = synced[s.alias] ?: return true
        return last.cargo != engine.cargo || now - last.at > RESYNC
    }

    private fun connect(id: String, s: Seen) {
        connecting += id
        s.tries++
        client.requestConnection(myAlias, id, connections).addOnFailureListener { connecting -= id }
    }

    private fun transmit(frames: List<Outbound>) {
        for ((alias, group) in frames.groupBy { it.peer }) {
            val id = seen.entries.firstOrNull { it.value.alias == alias && it.key in linked }?.key ?: continue
            linked[id] = SystemClock.elapsedRealtime()
            group.forEach { client.sendPayload(id, Payload.fromBytes(it.bytes)) }
        }
    }

    private val discovery = object : EndpointDiscoveryCallback() {
        override fun onEndpointFound(id: String, info: DiscoveredEndpointInfo) {
            if (info.serviceId != SERVICE || !ALIAS.matches(info.endpointName)) return
            seen[id] = Seen(info.endpointName, SystemClock.elapsedRealtime())
            noticed()
        }
        override fun onEndpointLost(id: String) { if (id !in linked) seen -= id; publish(true) }
    }

    private val connections = object : ConnectionLifecycleCallback() {
        override fun onConnectionInitiated(id: String, info: ConnectionInfo) {
            if (!ALIAS.matches(info.endpointName) || linked.size >= MAX_LINKS) { client.rejectConnection(id); return }
            connecting += id
            seen.getOrPut(id) { Seen(info.endpointName, SystemClock.elapsedRealtime()) }
            client.acceptConnection(id, payloads)
        }
        override fun onConnectionResult(id: String, result: ConnectionResolution) {
            connecting -= id
            val s = seen[id] ?: return
            if (!result.status.isSuccess) return
            linked[id] = SystemClock.elapsedRealtime()
            s.tries = 0
            noticed()
            engine.peerConnected(s.alias)
        }
        override fun onDisconnected(id: String) = closed(id)
    }

    private val payloads = object : PayloadCallback() {
        override fun onPayloadReceived(id: String, payload: Payload) {
            val alias = seen[id]?.alias ?: return
            val bytes = payload.asBytes() ?: return
            linked[id] = SystemClock.elapsedRealtime()
            engine.received(alias, bytes)
        }
        override fun onPayloadTransferUpdate(id: String, update: PayloadTransferUpdate) = Unit
    }

    private fun closed(id: String) {
        if (linked.remove(id) == null) return
        val alias = seen[id]?.alias ?: return
        synced[alias] = Synced(SystemClock.elapsedRealtime(), engine.cargo)
        engine.peerGone(alias)
        publish(true)
    }

    private fun noticed() { lastNeighbourAt = SystemClock.elapsedRealtime(); publish(true) }
    private fun linkedAliases() = linked.keys.mapNotNull { seen[it]?.alias }.toSet()
    private fun publish(running: Boolean) = engine.meshChanged(running, Engine.Radio(searching, seen.values.map { it.alias }.distinct(), linkedAliases(), problem.takeIf { running }))

    private companion object {
        const val SERVICE = "com.vishnu.veha.mesh.v1"
        val ALIAS = Regex("[0-9a-f]{12}")
        const val MAX_LINKS = 4
        const val MAX_TRIES = 4
        const val HIGHER_WAITS = 6_000L
        const val RETRY = 5_000L
        const val RETRY_SEARCH = 30_000L
        const val IDLE = 20_000L
        const val IDLE_OPEN = 120_000L
        const val RESYNC = 10 * 60_000L
        const val FORGET = 3 * 60_000L
    }
}
