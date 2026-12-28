package com.vishnu.veha

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.os.SystemClock
import androidx.core.app.NotificationCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.vishnu.veha.data.Settings
import com.vishnu.veha.mesh.RetentionWorker
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

class VehaApp : Application() {
    lateinit var engine: Engine; private set
    @Volatile var inForeground = false; private set
    /** True while Android's file picker is open for a backup, which is not leaving the app. */
    @Volatile var choosingFile = false

    override fun onCreate() {
        super.onCreate()
        engine = Engine(this, Settings(this))
        val notifications = getSystemService(NotificationManager::class.java)
        notifications.createNotificationChannel(NotificationChannel(RELAY, "Relaying", NotificationManager.IMPORTANCE_LOW))
        notifications.createNotificationChannel(NotificationChannel(ARRIVALS, "New messages", NotificationManager.IMPORTANCE_DEFAULT))
        engine.onArrival = { if (!inForeground) notifyArrival() }
        ProcessLifecycleOwner.get().lifecycle.addObserver(AutoLock())
        RetentionWorker.schedule(this)
    }

    /** Says nothing about who wrote or what, because it can show on the lock screen. */
    private fun notifyArrival() {
        val manager = getSystemService(NotificationManager::class.java)
        if (!manager.areNotificationsEnabled()) return
        manager.notify(
            2,
            NotificationCompat.Builder(this, ARRIVALS).setSmallIcon(R.drawable.ic_notification).setContentTitle("Something arrived")
                .setContentText("Open Veha to read it").setContentIntent(openApp()).setAutoCancel(true).build(),
        )
    }

    fun openApp(): PendingIntent = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)

    private inner class AutoLock : DefaultLifecycleObserver {
        private var leftAt = 0L
        private var pending: Job? = null

        override fun onStop(owner: LifecycleOwner) {
            inForeground = false
            leftAt = SystemClock.elapsedRealtime()
            pending = engine.scope.launch { delay(limit()); engine.lock() }
        }
        override fun onStart(owner: LifecycleOwner) {
            inForeground = true
            pending?.cancel()
            // The timer can be late if the phone slept, so check the clock as well.
            if (leftAt > 0 && SystemClock.elapsedRealtime() - leftAt >= limit()) engine.scope.launch { engine.lock() }
        }
        private fun limit() = (engine.settings.prefs.value.autoLockSeconds * 1000L).let { if (choosingFile) maxOf(it, 120_000L) else it }
    }

    companion object {
        const val RELAY = "relay"
        const val ARRIVALS = "arrivals"
    }
}
