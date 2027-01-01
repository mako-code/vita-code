package dev.mako.vita.code.data

import android.content.Context
import dev.mako.vita.code.ui.chats.chatChoices
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.grow.GrowthStore
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.Tiles
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.ConnectWords
import dev.mako.vita.protocol.HomeWords
import dev.mako.vita.protocol.LiveWords
import dev.mako.vita.protocol.RequestWords
import dev.mako.vita.protocol.ThreadWords
import dev.mako.vita.protocol.Twice
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.review.ReviewWords
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject

/** The app's long-lived parts, made once per process. */
class Graph private constructor(context: Context, val scope: CoroutineScope, connectConfig: ConnectConfig, example: ExampleWorld?, look: JsonObject, backgroundStart: Boolean = false) {
    /** Only for looking around: the one computer is an [ExampleWorld]. */
    val examples: Boolean = example != null

    constructor(context: Context, scope: CoroutineScope, connectConfig: ConnectConfig = ConnectConfig(), backgroundStart: Boolean = false) :
        this(context.applicationContext, scope, connectConfig, null, JsonObject(emptyMap()), backgroundStart)

    val context: Context = context.applicationContext.also {
        // Before everything that is built below, or a crash in it would not be known at the next start.
        if (example == null) {
            CrashLog.install(it)
            Twice.heard = { what -> CrashLog.note(it, "One of the $what", CrashLog.DoubledKey(what)) }
        }
    }
    private val kept = ConcurrentHashMap<Class<*>, Any>()
    val vault = Vault(File(context.filesDir, "vault"), scope)
    val prefs = Prefs(File(context.filesDir, "prefs.json"), scope, look)

    init {
        // Before anything that may have something to say.
        if (example == null) speak()
    }

    private fun speak() {
        Language.start(context, prefs)
        ConnectWords.current = ConnectWordsResources { Language.resources }
        ReviewWords.current = ReviewWordsResources { Language.resources }
        ThreadWords.current = ThreadWordsResources { Language.resources }
        LiveWords.current = LiveWordsResources { Language.resources }
        RequestWords.current = RequestWordsResources { Language.resources }
        HomeWords.current = HomeWordsResources { Language.resources }
        ComposerWords.current = ComposerWordsResources { Language.resources }
    }

    val marks = MarkExcerpts(prefs, File(context.filesDir, "bookmarks"), scope, ::paired)
    val environments = Environments(context, vault, scope, connectConfig, example, marks::forgetThread)

    /** How the pets have grown with what the user does. */
    val growth = GrowthStore(this.context, prefs, environments, scope)

    /** Who works and who waits for the user, for the chats and the wave. Nothing runs before somebody looks. */
    val chatChoices by lazy { environments.chatChoices().stateIn(scope, SharingStarted.WhileSubscribed(5_000), emptyList()) }
    val liveChats by lazy {
        chatChoices.map { rows -> rows.filter { it.live } }.stateIn(scope, SharingStarted.WhileSubscribed(), emptyList())
    }
    val connect get() = environments.connect
    val drafts = Drafts(
        vault, AttachmentFiles(File(context.filesDir, "attachments")), scope,
        environments.connections.map { all -> all?.mapTo(HashSet()) { it.id } }.stateIn(scope, SharingStarted.Eagerly, null),
        editor = kotlinx.coroutines.Dispatchers.Main.immediate,
    )
    val uploads = Uploads(environments, drafts.files, scope)
    val outbox = Outbox(vault, environments, scope, drafts, uploads, growth, backgroundStart)
    val moves = PendingMoves(vault, environments, outbox, scope)
    val assets = Assets(environments)
    val tiles = Tiles(prefs, scope) { environments.connections.value.orEmpty().flatMapTo(HashSet()) { machine -> machine.shell.value.projects.values.map { it.title } } }
    val asked = AskedCards(prefs)
    private fun paired(key: String): Boolean = environments.connections.value.orEmpty().any { it.saved.pairing == key }
    val previewReturns = PreviewReturns()
    val reviewSources = ReviewSources(this)
    val issueDrafts = IssueDrafts(vault, scope, ::paired)
    val scheduledDrafts = ScheduledDrafts(vault, scope, ::paired)
    val workflowDrafts = WorkflowDrafts(vault, scope, ::paired)
    val places = ReadPlaces(File(context.filesDir, "places.json"), scope)
    val limits = LimitReadings(File(context.filesDir, "limits.json"))
    val voice = VoiceChoice(vault, prefs)
    val smart: Smart = example?.smart?.invoke(prefs[DevicePrefs.writingHelp]) ?: SmartEngine(context, environments, prefs, vault, scope)

    init {
        if (example == null) {
            ThreadPages(ThreadCache.of(this.context)).start(environments.connections, scope)
        }
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { voice.load() }
        scope.launch { followAgentRowLayouts(environments, prefs) }
        scope.launch {
            var there = emptySet<String>()
            environments.connections.filterNotNull().collect { all ->
                val now = all.mapTo(HashSet()) { it.id }
                (there - now).forEach { asked.forget(it); places.forget(it); marks.forget(it) }
                there = now
            }
        }
        scope.launch {
            // Also what the app had no time to clear away before it ended, and what an earlier pairing with the same computer left.
            combine(environments.connections, environments.whole) { all, whole -> all?.takeIf { whole }?.mapTo(HashSet()) { it.saved.pairing } }
                .filterNotNull().distinctUntilChanged().collect { paired ->
                    marks.retain(paired)
                    reviewSources.retain(paired)
                    launch { issueDrafts.retain(paired) }
                    launch { scheduledDrafts.retain(paired) }
                    launch { workflowDrafts.retain(paired) }
                }
        }
        limits.follow(environments, scope)
    }

    /** Check for existing state without starting the feature or its observers. */
    fun <T : Any> keptIfPresent(kind: Class<T>): T? = kind.cast(kept[kind])

    /** What a feature keeps for as long as this lives, made when it is first asked for. */
    fun <T : Any> kept(kind: Class<T>, make: () -> T): T = kind.cast(kept[kind] ?: synchronized(kept) { kept.getOrPut(kind, make) })!!

    companion object {
        /** The app's parts with [example] as the only computer, looking as the user has set it. Nothing of it reaches the real ones, and [ExampleWorld.clear] takes away what it wrote. */
        fun examples(real: Graph, scope: CoroutineScope, example: ExampleWorld): Graph {
            return Graph(ExampleWorld.shut(real.context), scope, ConnectConfig(), example, real.prefs.samplePreferences())
        }
    }
}

/** The sample gets a snapshot of how this phone looks and behaves. No paired IDs, custom voices, model names or usage. */
internal fun Prefs.samplePreferences(): JsonObject {
    val look = only(
        DevicePrefs.language, AppearancePrefs.mode, AppearancePrefs.lightTint, AppearancePrefs.darkTint,
        AppearancePrefs.saturation, AppearancePrefs.textSize, AppearancePrefs.textFont, AppearancePrefs.codeFont,
        AppearancePrefs.codeSize, AppearancePrefs.terminalSize, AppearancePrefs.codeWordBreak, WavePrefs.waves,
        PlayPrefs.pet, PlayPrefs.celebrations, PlayPrefs.othersWait, PlayPrefs.snow,
        TilePrefs.show, TilePrefs.pictures, DevicePrefs.hiddenTabs, DevicePrefs.workingSection, DevicePrefs.groupByProject,
        DevicePrefs.projectGrouping, DevicePrefs.groupTint, DevicePrefs.swipeActions, DevicePrefs.threadRowLayout,
        DevicePrefs.chatBubbles, DevicePrefs.bubbleColors, DevicePrefs.closeReplies, DevicePrefs.largeReplies,
        DevicePrefs.streamingHaptics, DevicePrefs.renderMath, DevicePrefs.toolCalls, DevicePrefs.foldTurns,
        DevicePrefs.openAtLastMessage, DevicePrefs.pastAgents, DevicePrefs.compactAgents, DevicePrefs.modelUsageRing,
        DevicePrefs.showUsageConsumed, DevicePrefs.followUp, DevicePrefs.returnKey, DevicePrefs.resizeImages,
        DevicePrefs.dictation, DevicePrefs.rawAudio,
    )
    val key = DevicePrefs.writingHelp
    val help = this[key]
    val sample = WritingHelp(
        on = help.on, effort = help.effort, progressEvery = help.progressEvery,
        features = SmartFeature.entries.associate { it.key to FeatureHelp(on = help.chosen(it), effort = help.effort(it)) },
    )
    return JsonObject(look + (key.name to WireJson.encodeToJsonElement(key.serializer, sample)))
}
