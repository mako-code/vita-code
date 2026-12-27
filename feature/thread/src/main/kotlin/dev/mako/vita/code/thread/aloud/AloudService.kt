package dev.mako.vita.code.thread

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Looper
import androidx.annotation.OptIn
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.SimpleBasePlayer
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaController
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dev.mako.vita.protocol.AloudStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Keeps reading while the app is away, with controls on the lock screen and in the notification shade. */
@OptIn(UnstableApi::class)
class AloudService : MediaSessionService() {
    private var session: MediaSession? = null

    override fun onCreate() {
        super.onCreate()
        _running.value = true
        // Android can bring the service back without the app. Then there is nothing to go on with.
        val aloud = ReadAloud.running ?: return stopSelf()
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_read_aloud) })
        val open = packageManager.getLaunchIntentForPackage(packageName)
            ?.let { PendingIntent.getActivity(this, 0, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        session = MediaSession.Builder(this, AloudPlayer(aloud)).setId("read-aloud").apply { if (open != null) setSessionActivity(open) }.build()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** The app was swiped away, and its reply with it. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        ReadAloud.running?.stop()
        stopSelf()
    }

    override fun onDestroy() {
        session?.run {
            player.release()
            release()
        }
        session = null
        _running.value = false
        super.onDestroy()
    }

    companion object {
        private val _running = MutableStateFlow(false)

        /** Whether something is read while the app may be out of sight. */
        val running: StateFlow<Boolean> = _running.asStateFlow()
    }

    /** Holds the service for as long as something is read. */
    internal class Hold(private val context: Context) {
        private var controller: ListenableFuture<MediaController>? = null

        fun take() {
            if (controller != null) return
            controller = MediaController.Builder(context, SessionToken(context, ComponentName(context, AloudService::class.java))).buildAsync()
        }

        fun give() {
            val held = controller ?: return
            controller = null
            MediaController.releaseFuture(held)
            context.stopService(Intent(context, AloudService::class.java))
        }
    }
}

/** Shows Android the reading as a player, whichever voice speaks. */
@OptIn(UnstableApi::class)
private class AloudPlayer(private val aloud: ReadAloud) : SimpleBasePlayer(Looper.getMainLooper()) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    init {
        scope.launch { aloud.state.collect { invalidateState() } }
    }

    override fun getState(): State {
        val status = aloud.state.value.status
        val item = MediaItemData.Builder("reply").setMediaMetadata(
            // Android shows this on the lock screen, where the name of a thread is nobody else's business.
            MediaMetadata.Builder().setTitle("Vita Code").setArtist(say(R.string.thread_reading_aloud)).build(),
        ).build()
        return State.Builder()
            .setAvailableCommands(
                Player.Commands.Builder().addAll(
                    Player.COMMAND_PLAY_PAUSE, Player.COMMAND_STOP, Player.COMMAND_RELEASE,
                    Player.COMMAND_GET_CURRENT_MEDIA_ITEM, Player.COMMAND_GET_METADATA, Player.COMMAND_GET_TIMELINE,
                ).build(),
            )
            .setPlaylist(listOf(item))
            .setPlayWhenReady(status == AloudStatus.Playing || status == AloudStatus.Preparing, Player.PLAY_WHEN_READY_CHANGE_REASON_USER_REQUEST)
            .setPlaybackState(
                when (status) {
                    AloudStatus.Preparing -> Player.STATE_BUFFERING
                    AloudStatus.Playing, AloudStatus.Paused -> Player.STATE_READY
                    AloudStatus.Idle, AloudStatus.Failed -> Player.STATE_IDLE
                },
            ).build()
    }

    override fun handleSetPlayWhenReady(playWhenReady: Boolean): ListenableFuture<*> {
        if (playWhenReady) aloud.resume() else aloud.pause()
        return Futures.immediateVoidFuture()
    }

    override fun handleStop(): ListenableFuture<*> {
        aloud.stop()
        return Futures.immediateVoidFuture()
    }

    override fun handleRelease(): ListenableFuture<*> {
        scope.cancel()
        return Futures.immediateVoidFuture()
    }
}
