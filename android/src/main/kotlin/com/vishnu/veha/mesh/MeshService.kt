package com.vishnu.veha.mesh

import android.Manifest
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.PowerManager
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.vishnu.veha.R
import com.vishnu.veha.VehaApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import veha.core.DutyCycle

object MeshPermissions {
    /** What Nearby Connections needs on this version of Android. */
    val required: List<String> = when {
        Build.VERSION.SDK_INT >= 33 -> listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.NEARBY_WIFI_DEVICES)
        Build.VERSION.SDK_INT >= 31 -> listOf(Manifest.permission.BLUETOOTH_SCAN, Manifest.permission.BLUETOOTH_ADVERTISE,
            Manifest.permission.BLUETOOTH_CONNECT, Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
        else -> listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    }
    val optional: List<String> = if (Build.VERSION.SDK_INT >= 33) listOf(Manifest.permission.POST_NOTIFICATIONS) else emptyList()

    fun granted(context: Context) = required.all { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }
}

/** Keeps relaying while the app is closed. Works with the app locked. Starts on an emulator; UNTESTED on real phones. */
class MeshService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var mesh: NearbyMesh? = null
    private var wifi: WifiMesh? = null
    private val wake by lazy { getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "veha:search").apply { setReferenceCounted(false) } }

    override fun onBind(intent: Intent?) = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (mesh != null) return START_STICKY
        if (!MeshPermissions.granted(this)) { stopSelf(); return START_NOT_STICKY }
        val app = application as VehaApp
        val notification = NotificationCompat.Builder(this, VehaApp.RELAY).setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("Veha is carrying messages").setContentText("Searching for phones nearby from time to time")
            .setContentIntent(app.openApp()).setOngoing(true).build()
        ServiceCompat.startForeground(this, 1, notification, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        val overWifi = WifiMesh(this, app.engine) { app.inForeground }.also { wifi = it }
        mesh = NearbyMesh(this, app.engine) { app.inForeground }.also { it.start(); scope.launch { run(app, it, overWifi) } }
        return START_STICKY
    }

    private suspend fun run(app: VehaApp, mesh: NearbyMesh, wifi: WifiMesh) {
        while (scope.isActive) {
            val plan = DutyCycle.plan(app.engine.settings.prefs.value.power, app.inForeground, app.engine.hasCargo(),
                mesh.lastNeighbourAt?.let { SystemClock.elapsedRealtime() - it })
            val now = System.currentTimeMillis()
            val active = plan.isActive(now)
            mesh.search(active)
            wifi.update(active)
            if (active || mesh.busy || wifi.busy) {
                wake.acquire(5_000) // Renewed each second; ends by itself if this loop stops.
                mesh.tick()
                app.engine.tick()
                delay(1_000)
            } else {
                mesh.tick()
                delay(plan.msUntilChange(now).coerceAtMost(if (app.inForeground) 1_000 else 60_000))
            }
        }
    }

    override fun onDestroy() {
        scope.cancel()
        wifi?.stop()
        mesh?.stop()
        if (wake.isHeld) wake.release()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            if (MeshPermissions.granted(context)) ContextCompat.startForegroundService(context, Intent(context, MeshService::class.java))
        }
    }
}

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action == Intent.ACTION_BOOT_COMPLETED) MeshService.start(context)
    }
}
