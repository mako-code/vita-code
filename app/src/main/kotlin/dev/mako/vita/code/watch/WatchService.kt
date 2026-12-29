package dev.mako.vita.code.watch

import android.app.ActivityManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import dev.mako.vita.code.vita
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/**
 * Holds the process and its connections while agents work. It has no work of its own and takes no
 * wake lock: a message from a machine wakes the phone, and nothing else does.
 */
class WatchService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var holding = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val watch = vita.watch
        val notices = Notices(this, vita.graph)
        if (!promote(watch, notices)) return START_NOT_STICKY
        if (watch.wanted) hold(watch, notices)
        else if (intent == null) {
            // Android ended the app and brings its service back. The computers are not even read yet, and once it has
            // stopped, nothing may start it again before the app is opened.
            scope.launch(Dispatchers.Main) { if (watch.wantedSoon()) hold(watch, notices) else if (!holding) stopSelf() }
        } else {
            running = true
            stopping = true
            // Not one that was asked for since, which would be stopped with it.
            stopSelf(startId)
            return START_NOT_STICKY
        }
        return START_STICKY
    }

    private fun promote(watch: Watch, notices: Notices): Boolean {
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        try {
            ServiceCompat.startForeground(this, Notices.OngoingId, notices.ongoing(watch.ongoing.value), type)
        } catch (_: IllegalStateException) {
            // A restart by the system can come when Android doesn't allow this. The app tries again when opened.
            stopSelf()
            return false
        }
        return true
    }

    private fun hold(watch: Watch, notices: Notices) {
        running = true
        stopping = false
        if (holding) return
        holding = true
        watch.serving.value = true
        // Android can demote us when background usage is restricted without destroying
        // the service. When the user returns with access restored, keep the same connection.
        scope.launch(Dispatchers.Main.immediate) {
            watch.onReturn {
                if (stopping) return@onReturn
                val held = if (Build.VERSION.SDK_INT >= 34) {
                    foregroundServiceType and ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE != 0
                } else notices.hasForegroundNotification()
                if (!held && watch.wanted && !getSystemService(ActivityManager::class.java).isBackgroundRestricted) {
                    promote(watch, notices)
                }
            }
        }
        scope.launch { watch.ongoing.collect { state -> synchronized(WatchService) { if (running) notices.showOngoing(state) } } }
    }

    override fun onDestroy() {
        // Android has taken the notification away by now, and what was just about to change it would leave it there for good.
        synchronized(WatchService) {
            running = false
            stopping = false
            Notices(this, vita.graph).clearOngoing()
        }
        vita.watch.serving.value = false
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        /** True from the moment the notification is up, and the app knows that it wants it. */
        @Volatile var running = false
            internal set

        /** True from the moment it is told to stop until it is gone. Whoever needs it by then has to ask for a new one. */
        @Volatile var stopping = false
            internal set
    }
}

/** Starting the process is all it takes: the app then decides by itself whether to stay connected. */
class StartReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Unit
}
