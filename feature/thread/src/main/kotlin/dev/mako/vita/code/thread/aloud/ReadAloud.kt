package dev.mako.vita.code.thread

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.referentialEqualityPolicy
import androidx.compose.runtime.setValue
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ReadAloudSettings
import dev.mako.vita.code.ui.MdMark
import dev.mako.vita.code.ui.MdMarkKind
import dev.mako.vita.protocol.AloudAction
import dev.mako.vita.protocol.AloudAway
import dev.mako.vita.protocol.AloudController
import dev.mako.vita.protocol.AloudSpeech
import dev.mako.vita.protocol.AloudState
import dev.mako.vita.protocol.AloudStatus
import dev.mako.vita.protocol.AloudVoice
import dev.mako.vita.protocol.HttpStatusException
import dev.mako.vita.protocol.MdBlock
import dev.mako.vita.protocol.MdOptions
import dev.mako.vita.protocol.action
import dev.mako.vita.protocol.aloudFormulas
import dev.mako.vita.protocol.aloudMathRequest
import dev.mako.vita.protocol.aloudProblem
import dev.mako.vita.protocol.aloudSpeech
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.parseMarkdown
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

val Graph.aloud: ReadAloud get() = ReadAloud.of(this)

/** Reads replies aloud, one at a time for the whole app. Everything here runs on the main thread. */
@Stable
class ReadAloud private constructor(private val graph: Graph) {
    private class Source(val environmentId: String, val threadId: String, val title: String)

    private val scope = CoroutineScope(graph.scope.coroutineContext + Dispatchers.Main.immediate)
    private val controller = AloudController(scope, ::explain)
    private val phone = PhoneVoices(graph.context)
    private val audio = AloudAudio(graph.context, ::soundLost, ::soundBack)
    private val hold = AloudService.Hold(graph.context)
    private val warmed = HashMap<Pair<String, String>, Long>()
    private var source: Source? = null

    /** The conversations on screen or under it, the one in front last. */
    private val hosts = ArrayList<ThreadHost>()
    private val host: ThreadHost? get() = hosts.lastOrNull()

    /** Paused only because something else needed the sound for a moment. */
    private var interrupted = false

    /** The reply as it was parsed for reading. */
    private var blocks: List<MdBlock> = emptyList()

    /** The message being read or made into speech, for marking. Changes rarely. */
    var messageId by mutableStateOf<String?>(null)
        private set

    /** The block being read. Changes once a block. */
    var block by mutableStateOf<MdBlock?>(null, referentialEqualityPolicy())
        private set

    /** Characters of [block]'s plain text. Changes with every word. */
    var word by mutableStateOf(IntRange.EMPTY)
        private set

    /** Where the word being read lies when the user scrolled away from it. */
    var away by mutableStateOf<AloudAway?>(null)
        internal set
    internal var jumpBack: () -> Unit = {}

    val state: StateFlow<AloudState> get() = controller.state

    /** How loud it is, from 0 to 1, several times a second. */
    val level: Flow<Float> get() = controller.level
    internal val title: String get() = source?.title.orEmpty()
    private val settings: ReadAloudSettings get() = graph.prefs[DevicePrefs.readAloud]

    init {
        scope.launch {
            controller.place.collect { place ->
                block = place?.let { blocks.getOrNull(it.block) }
                word = if (place == null) IntRange.EMPTY else place.start until place.end
            }
        }
        val observer = object : DefaultLifecycleObserver {
            override fun onStop(owner: LifecycleOwner) {
                if (!settings.backgroundPlayback) controller.pause()
            }
        }
        scope.launch {
            val lifecycle = ProcessLifecycleOwner.get().lifecycle
            lifecycle.addObserver(observer)
            try {
                controller.state.collect(::changed)
            } finally {
                lifecycle.removeObserver(observer)
                if (running === this@ReadAloud) running = null
                controller.stop()
                audio.give()
                hold.give()
                phone.close()
            }
        }
    }

    private fun changed(now: AloudState) {
        messageId = now.id.takeIf { now.active }
        when (now.status) {
            AloudStatus.Preparing, AloudStatus.Playing -> if (settings.backgroundPlayback) hold.take()
            AloudStatus.Paused -> if (!interrupted) audio.give()
            AloudStatus.Idle, AloudStatus.Failed -> {
                audio.give()
                hold.give()
                interrupted = false
                away = null
                now.error?.let { host?.navigator?.toast(say(R.string.thread_could_not_read_aloud, it)) }
            }
        }
    }

    private fun soundLost(forNow: Boolean) {
        if (controller.state.value.status == AloudStatus.Paused) {
            if (!forNow) interrupted = false
            return
        }
        interrupted = forNow
        controller.pause()
    }

    private fun soundBack() {
        if (!interrupted) return
        interrupted = false
        if (mayPlay()) controller.resume()
    }

    private fun mayPlay() = settings.backgroundPlayback || ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)

    /** A conversation opened. Reading ends when the one it belongs to closes. */
    internal fun attach(host: ThreadHost) {
        hosts += host
    }

    internal fun detach(host: ThreadHost) {
        hosts.removeAll { it === host }
        if (isFrom(host)) stop()
    }

    /** Whether what is read belongs to this conversation. */
    fun isFrom(host: ThreadHost): Boolean = source?.let { it.environmentId == host.environmentId && it.threadId == host.threadId } == true && state.value.active

    fun isReading(messageId: String): Boolean = this.messageId == messageId

    /** What the reply's button does: read, stop, go on, or give up on speech still being made. */
    fun toggle(host: ThreadHost, messageId: String, text: String) {
        when (state.value.action(messageId)) {
            AloudAction.Read -> begin(host, messageId, text) { 0 }
            AloudAction.Resume -> resume()
            AloudAction.Cancel, AloudAction.Stop -> stop()
        }
    }

    /**
     * Reads from a place in a reply, as "Read from here" asks for. [offset] counts in the plain text of [block].
     * When the reply is being read already, it moves there.
     */
    fun startAt(messageId: String, text: String, block: MdBlock, offset: Int) {
        val speech = controller.speech
        if (isReading(messageId) && speech != null) {
            indexOf(block)?.let { speech.wordFrom(it, offset) }?.let(::move)
        } else {
            begin(host ?: return, messageId, text) { made -> indexOf(block)?.let { made.wordFrom(it, offset) } }
        }
    }

    /** A tap on a word of the reply being read moves there. Where nothing on the line is read, it does nothing. */
    fun tapped(messageId: String, block: MdBlock, offset: Int) {
        if (!isReading(messageId)) return
        val speech = controller.speech ?: return
        indexOf(block)?.let { speech.tapped(it, offset, blocks[it].plainText) }?.let(::move)
    }

    private fun move(at: Int) {
        if (!takeSound()) return
        interrupted = false
        controller.seek(at)
    }

    /** The feed parses replies on its own, so a block is known by the lines it came from. */
    private fun indexOf(block: MdBlock): Int? = blocks.indexOfFirst { it.isSame(block) }.takeIf { it >= 0 }

    private fun MdBlock.isSame(other: MdBlock) = source == other.source && javaClass == other.javaClass

    /** What to mark in a block of message [messageId]. Safe to call for every block while composing. */
    fun marksFor(messageId: String, block: MdBlock): List<MdMark> {
        if (this.messageId != messageId) return emptyList()
        if (this.block?.isSame(block) != true) return emptyList()
        val length = block.plainText.length
        val reading = MdMark(0, length, MdMarkKind.Reading)
        val start = word.first.coerceIn(0, length)
        val end = (word.last + 1).coerceIn(start, length)
        return if (end > start) listOf(reading, MdMark(start, end, MdMarkKind.Word)) else listOf(reading)
    }

    fun pause() {
        interrupted = false
        controller.pause()
        audio.give()
    }

    fun resume() {
        interrupted = false
        if (mayPlay() && takeSound()) controller.resume()
    }

    fun stop() = controller.stop()

    /** Saves the speed and goes on at it. */
    fun setSpeed(speed: Float) {
        graph.prefs[DevicePrefs.readAloud] = settings.copy(speed = speed)
        controller.setSpeed(speed)
    }

    private fun takeSound(): Boolean = audio.take().also { if (!it) host?.navigator?.toast(say(R.string.thread_something_else_is_using_the_sound)) }

    private fun begin(host: ThreadHost, messageId: String, text: String, from: (AloudSpeech) -> Int?) {
        val chosen = settings
        if (chosen.provider == "off" || !takeSound()) return
        val voice = try {
            voice(chosen)
        } catch (error: IllegalStateException) {
            audio.give()
            host.navigator.toast(error.message.orEmpty())
            return
        }
        interrupted = false
        source = Source(host.environmentId, host.threadId, host.states.value.thread["title"].str().orEmpty())
        val drives = host.connection.descriptor.value?.capabilities?.get("windowsDrivePaths").bool()
        controller.start(messageId, voice, chosen.speed, from) { write(text, chosen, drives) }
    }

    private fun voice(chosen: ReadAloudSettings): AloudVoice {
        if (chosen.provider == "system") return phone.voice(chosen)
        val machine = connected(chosen.environmentId) ?: throw IllegalStateException(say(R.string.thread_connect_to_the_computer_chosen_for))
        return machineVoice(graph.context, machine, chosen)
    }

    private fun connected(id: String?): EnvironmentConnection? = id?.let(graph.environments::find)?.takeIf { it.link.value == Link.Online }

    private suspend fun write(text: String, chosen: ReadAloudSettings, drives: Boolean?): AloudSpeech {
        val math = graph.prefs[DevicePrefs.renderMath]
        val made = withContext(Dispatchers.Default) { parseMarkdown(text, MdOptions(math = math, windowsDrivePaths = drives)) }
        val words = if (math) formulaWords(made, chosen) else emptyMap()
        blocks = made
        return withContext(Dispatchers.Default) { aloudSpeech(made, chosen.skipCodeBlocks, words::get) }
    }

    /** Formulas as screen readers say them. Without a computer to ask, their TeX is read. */
    private suspend fun formulaWords(blocks: List<MdBlock>, chosen: ReadAloudSettings): Map<String, String> {
        val formulas = aloudFormulas(blocks).ifEmpty { return emptyMap() }.take(1_000)
        val machine = connected(chosen.environmentId) ?: return emptyMap()
        val language = graph.prefs[DevicePrefs.language].takeIf { it != "system" } ?: Locale.getDefault().language
        return try {
            val words = machine.post("/api/voice/synthesis/math", aloudMathRequest(formulas, language)).obj()?.get("words").arr().orEmpty()
            formulas.zip(words).mapNotNull { (formula, said) -> said.str()?.let { formula.tex to it } }.toMap()
        } catch (_: IOException) {
            emptyMap()
        }
    }

    private fun explain(error: Exception): String = when (error) {
        is HttpStatusException -> aloudProblem(error.body.obj()) ?: error.message.orEmpty()
        is IOException, is IllegalStateException -> error.message ?: say(R.string.thread_the_connection_was_lost)
        else -> say(R.string.thread_something_went_wrong_with_the_voice)
    }

    /** Has the computer load its own model while replies are on screen, so the first tap doesn't wait for that. */
    internal fun warm(chosen: ReadAloudSettings) {
        val machine = chosen.takeIf { it.provider == "local" }?.let { connected(it.environmentId) } ?: return
        val key = machine.id to chosen.model
        val now = System.currentTimeMillis()
        if (now - (warmed[key] ?: 0) < WarmMs) return
        warmed[key] = now
        scope.launch {
            try {
                machine.post("/api/voice/synthesis/local/prepare", buildJsonObject { put("model", chosen.model) })
            } catch (_: IOException) {
                warmed.remove(key)
            }
        }
    }

    companion object {
        private const val WarmMs = 4 * 60_000L

        @Volatile internal var running: ReadAloud? = null
            private set

        fun of(graph: Graph): ReadAloud = running?.takeIf { it.graph === graph } ?: ReadAloud(graph).also { running = it }
    }
}
