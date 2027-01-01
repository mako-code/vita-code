package dev.mako.vita.code.data

import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.core.R
import dev.mako.vita.protocol.CatalogModel
import dev.mako.vita.protocol.HelperModels
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.TextModel
import dev.mako.vita.protocol.ThreadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** What the app can write for the user. [quick] ones run often, so they use an agent's small model. */
enum class SmartFeature(val key: String, val quick: Boolean = false) {
    Polish("polish"),
    Reply("reply"),
    CatchUp("catchup"),
    Recap("recap"),
    Progress("progress", quick = true),
    Summary("summary", quick = true),
}

/** A thread, by the computer it is on. */
data class ThreadKey(val environmentId: String, val threadId: String)

typealias ProgressLine = dev.mako.vita.protocol.ProgressLine

/**
 * One piece of writing. It belongs to the app and not to a screen, so it goes on when the user leaves
 * and is still there when they return.
 */
@Stable
class SmartTask(val key: String) {
    /** What was written so far. It keeps the last result until the next one has its first words. */
    var text by mutableStateOf("")
        internal set
    var running by mutableStateOf(false)
        internal set
    /** Why it did not work, as a sentence for the user. */
    var error by mutableStateOf<String?>(null)
        internal set
    /** Whether [error] is about the computer that steps in, which the user picks under Settings, Writing help. */
    var inSettings by mutableStateOf(false)
        internal set
    /** The last finished result. */
    internal var result = ""

    /** What stood in brackets in all that [text] was written from. Where the text quotes it, nothing is left to the user. */
    var known: Set<String> = emptySet()
        internal set

    /** Counts finished results, so that a screen can take each of them once. */
    var finished by mutableStateOf(0)
        internal set
}

/**
 * The app's writing help. Every answer is written on the user's own computer, by a model and account they already use
 * there, see [HelpWay]. The phone never talks to an AI service itself.
 */
interface Smart {
    /** Whether help is switched on and a computer can give it now. */
    val ready: StateFlow<Boolean>

    /** The task under [key], made when it is first asked for. */
    fun task(key: String): SmartTask

    fun cancel(key: String)

    /** Rewrites a new task the user wrote or dictated, in the light of their recent prompts in that project. In their language, or in [english]. */
    fun polishTask(key: String, raw: String, environmentId: String?, projectId: String?, english: Boolean = false, style: dev.mako.vita.protocol.PolishStyle = dev.mako.vita.protocol.PolishStyle.Better): SmartTask

    /** Rewrites a reply so that it answers what the agent last said in [thread]. In the user's language, or in [english]. */
    fun polishReply(key: String, raw: String, thread: ThreadKey, english: Boolean = false, style: dev.mako.vita.protocol.PolishStyle = dev.mako.vita.protocol.PolishStyle.Better): SmartTask

    /** Writes the user's next message, from where the agent stopped. */
    fun draftReply(key: String, thread: ThreadKey): SmartTask

    /** Where a long thread stands: where it is, what changed, what is next. Markdown. */
    fun catchUp(key: String, thread: ThreadKey): SmartTask

    /** The recap of the newest finished turn, or null while there is none. Never writes one. A Compose state read. */
    fun recap(thread: ThreadKey): String?

    /**
     * The agent's last reply, for a thread whose row in the list ends with something else, as after its context was
     * compacted. Read when [wantRecap] is called, also while recaps are off. A Compose state read.
     */
    fun reply(thread: ThreadKey): String?

    /** Asks for the recap of the newest finished turn of [thread], unless it is there, on its way, or has failed. */
    fun wantRecap(thread: ThreadKey)

    /** The recap of the turn [runId], or null. Never writes one. A Compose state read. */
    fun recap(thread: ThreadKey, runId: String): String?

    /** Asks for the recap of the turn [runId], which [state] holds. */
    fun wantRecap(thread: ThreadKey, runId: String, state: ThreadState)

    /** The line for the turn that is running in [thread]. A Compose state read. */
    fun progress(thread: ThreadKey, runId: String? = null): ProgressLine?

    /** Last update while a Home row waits to start following again. Never starts a helper. */
    fun cachedProgress(thread: ThreadKey, runId: String): ProgressLine? = null

    /** Recent distinct updates for this run, newest first. Available only while followed. */
    fun earlierProgress(thread: ThreadKey, runId: String): List<String> = emptyList()

    /**
     * Follows a working thread for as long as it is on screen. Call the result to stop. A notification follows in
     * the [background], where lines come much more rarely. A screen that reads the thread itself passes its [state].
     */
    fun follow(thread: ThreadKey, background: Boolean = false, state: StateFlow<ThreadState>? = null): () -> Unit

    /** One sentence for the notification that an agent finished, or null when the reply should stay. */
    suspend fun summary(environmentId: String, reply: String): String?
}

/** Stands in until a computer can help. It offers nothing and writes nothing. */
object NoSmart : Smart {
    override val ready: StateFlow<Boolean> = MutableStateFlow(false)
    override fun task(key: String) = SmartTask(key)
    override fun cancel(key: String) = Unit
    override fun polishTask(key: String, raw: String, environmentId: String?, projectId: String?, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = task(key)
    override fun polishReply(key: String, raw: String, thread: ThreadKey, english: Boolean, style: dev.mako.vita.protocol.PolishStyle) = task(key)
    override fun draftReply(key: String, thread: ThreadKey) = task(key)
    override fun catchUp(key: String, thread: ThreadKey) = task(key)
    override fun recap(thread: ThreadKey): String? = null
    override fun reply(thread: ThreadKey): String? = null
    override fun wantRecap(thread: ThreadKey) = Unit
    override fun recap(thread: ThreadKey, runId: String): String? = null
    override fun wantRecap(thread: ThreadKey, runId: String, state: ThreadState) = Unit
    override fun progress(thread: ThreadKey, runId: String?): ProgressLine? = null
    override fun follow(thread: ThreadKey, background: Boolean, state: StateFlow<ThreadState>?): () -> Unit = {}
    override suspend fun summary(environmentId: String, reply: String): String? = null
}

/** Whether this computer is connected and lets this phone start work. */
internal fun EnvironmentConnection.mayStartWork(): Boolean = link.value == Link.Online && scopes.value.let { it == null || Scope.OrchestrationOperate.wire in it }

/** A dedicated text generator also works on a computer that has no interactive agent. */
fun EnvironmentConnection.canHelp(): Boolean = mayStartWork() && (hasWriter || textModel() != null)

/** Why none of [computers] can write now, as a sentence that says what to do. Null when one can. */
fun helpProblem(computers: List<EnvironmentConnection>): String? {
    if (computers.any { it.canHelp() }) return null
    val open = computers.firstOrNull { it.mayStartWork() } ?: return sentence(R.string.core_smart_no_computer)
    val any = ModelCatalog.of(open.config.value, null, null).usable.isNotEmpty()
    return sentence(if (any) R.string.core_smart_no_agent else R.string.core_smart_no_model, open.saved.label)
}

/** The model that would really run for [feature], or for all of them when null. [key] is what the user picked. */
fun helpModel(catalog: ModelCatalog, config: ServerConfig?, feature: SmartFeature?, key: String?): CatalogModel? =
    HelperModels.choose(HelperModels.offered(catalog), HelperModels.defaultKey(config), key, quick = feature?.quick == true)

/** Where a text for the user is written. */
enum class HelpWay {
    /** By the computer's own text model, without any thread. The answer comes whole. */
    TextModel,

    /** By an agent in a side chat of a thread of our own, which T3 lists nowhere. */
    SideChat,

    /** By an agent in a thread of its own, on a T3 that knows neither. T3 shows it until it is deleted. */
    Thread,
}

/** The model with which this computer writes short texts without a thread. Null when it can't, or this app must not use it. */
fun EnvironmentConnection.textModel(): TextModel? =
    // The two came to T3 on the same day, and only this one is announced.
    if (descriptor.value?.has("freshContext") == true) HelperModels.textModel(config.value) else null

/**
 * T3's cleanup endpoint takes the computer's model only. Use it for automatic and matching selections,
 * including Codex where it uses ephemeral execution. Only a different, available choice needs the agent.
 * Background recaps and progress stay off on computers without either way of keeping them out of T3's list.
 */
fun EnvironmentConnection.helpWay(feature: SmartFeature, help: WritingHelp): HelpWay? {
    val own = textModel()
    if (own != null) {
        val picked = help.model(feature)?.takeIf { it in config.value?.writers.orEmpty() }
        if (picked == null || picked == own.key) return HelpWay.TextModel
    }
    return if (descriptor.value?.has("sideChats") == true) HelpWay.SideChat else if (feature == SmartFeature.Recap || feature == SmartFeature.Progress) null else HelpWay.Thread
}
