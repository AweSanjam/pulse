package app.vitals.pulse.sync

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import app.vitals.pulse.MainActivity
import app.vitals.pulse.PulseRepo
import com.google.android.gms.wearable.MessageEvent
import com.google.android.gms.wearable.WearableListenerService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PulseApp : Application() {
    override fun onCreate() {
        super.onCreate()
        PulseRepo.init(this)
        // Run the keep-alive service exactly while a tablet is paired.
        CoroutineScope(SupervisorJob() + Dispatchers.Main).launch { PulseRepo.link.peers.collect { SyncService.update(this@PulseApp) } }
    }
}

/**
 * Keeps the process (and so the tablet link) alive while a tablet is paired, and re-reads the
 * sources every 30 minutes so the watch and tablet stay current. Silent, minimised notification.
 */
class SyncService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var loop: Job? = null

    companion object {
        private const val CHANNEL = "sync"
        private const val NOTIF = 31

        fun update(ctx: Context) {
            val i = Intent(ctx, SyncService::class.java)
            runCatching { if (PulseRepo.link.peers.value.isNotEmpty()) ctx.startForegroundService(i) else ctx.stopService(i) }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null)
            nm.createNotificationChannel(NotificationChannel(CHANNEL, "Watch & tablet sync", NotificationManager.IMPORTANCE_MIN).apply { setShowBadge(false) })
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.stat_notify_sync_noanim)
            .setContentTitle("Pulse sync")
            .setContentText("Serving " + PulseRepo.link.peers.value.joinToString { it.name })
            .setContentIntent(open).setOngoing(true).build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NOTIF, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
            else startForeground(NOTIF, n)
        }.onFailure { stopSelf(); return START_NOT_STICKY }
        if (loop?.isActive != true) loop = scope.launch {
            while (isActive) {
                delay(30 * 60_000L)
                runCatching { PulseRepo.refresh() }
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        scope.coroutineContext[Job]?.cancel()
        super.onDestroy()
    }
}

/** The watch app asks for fresh data when it opens. */
class WatchListener : WearableListenerService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onMessageReceived(e: MessageEvent) {
        if (e.path != WearPaths.REFRESH) return
        PulseRepo.init(this)
        scope.launch { runCatching { PulseRepo.refresh() } }
    }
}
