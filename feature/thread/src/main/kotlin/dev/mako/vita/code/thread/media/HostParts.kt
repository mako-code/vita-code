package dev.mako.vita.code.thread

import android.os.Handler
import android.os.Looper
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.ThreadState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.plus

/**
 * What the pictures, sounds and pages of one open conversation share: the player, the live web
 * views, and what is shown over the whole screen. It ends with the conversation.
 */
@Stable
internal class HostParts(val host: ThreadHost) {
    /** Everything here belongs to the main thread, whatever the conversation's own scope runs on. */
    val scope = host.scope + Dispatchers.Main.immediate
    val shelf = PageShelf()
    val sent = SentCopies(host)
    private var player: Playback? = null
    val playback: Playback get() = player ?: Playback(host).also { player = it }

    /** Sizes learned while showing something, so it takes the right space when it is scrolled back in. */
    val sizes = mutableStateMapOf<String, MediaSize>()

    /** Under which name [Posters] keeps the first picture of each film. */
    val posters = HashMap<String, String>()

    /** Under which state of the workspace each file was last asked for. */
    val askedUnder = HashMap<AssetRef, String?>()

    /** Changes whenever the agent may have changed a file. */
    val workspace: StateFlow<String?> = host.paced.map(::workspaceMutation).distinctUntilChanged().flowOn(Dispatchers.Default)
        .stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), workspaceMutation(host.states.value))

    /** The pictures the agent made, showed or looked at. */
    val seen: StateFlow<List<SeenPicture>> = host.seenHere().stateIn(host.scope, SharingStarted.WhileSubscribed(5_000), emptyList())

    var gallery by mutableStateOf<GalleryCall?>(null)
    var film by mutableStateOf<Clip?>(null)
    var page by mutableStateOf<PageSession?>(null)

    /** What covers the screen now, the front one last. Sheets of the screen below would open behind it. */
    val covers = mutableStateListOf<Navigator>()
    val navigator: Navigator get() = covers.lastOrNull() ?: host.navigator

    /** False while another screen covers the conversation. */
    var onTop = true

    /** Asks Android for permissions. Set while the conversation is on screen. */
    var permissions: ((List<String>, CompletableDeferred<Boolean>) -> Unit)? = null

    private fun close() {
        shelf.close()
        player?.release()
        player = null
        gallery = null
        film = null
        page = null
    }

    companion object {
        private val open = HashMap<ThreadHost, HostParts>()

        fun of(host: ThreadHost): HostParts = open[host] ?: HostParts(host).also { parts ->
            open[host] = parts
            host.scope.coroutineContext[Job]?.invokeOnCompletion {
                Handler(Looper.getMainLooper()).post {
                    open.remove(host)
                    parts.close()
                }
            }
        }
    }
}

/** Main thread only. */
internal val ThreadHost.mediaParts: HostParts get() = HostParts.of(this)

private val ChangingTypes = setOf("command_execution", "file_change", "dynamic_tool", "subagent")
private val Unsettled = setOf("pending", "running", "waiting")

/** Names the last step that may have changed files. A file asked for under another name is asked for again. */
internal fun workspaceMutation(state: ThreadState): String? {
    var last: String? = null
    var stillRunning = 0
    for (row in state.rows.asReversed()) {
        val item = row.item
        if (item.type !in ChangingTypes) continue
        if (item.status in Unsettled) {
            if (last != null) stillRunning++
        } else if (last == null) {
            last = item.id
        }
    }
    val saved = state.checkpoints.lastOrNull()?.capturedAt
    return if (last == null && saved == null) null else "$last $saved $stillRunning"
}
