package dev.mako.vita.code.data

import dev.mako.vita.protocol.FoldTurns
import dev.mako.vita.protocol.threadKey
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class BubbleSource {
    @SerialName("neutral") Neutral,
    @SerialName("wave") Wave,
    @SerialName("custom") Custom,
}

/** The saved RGB stays put when switching between a custom color and the current wave. */
@Serializable
data class BubbleTint(val source: BubbleSource = BubbleSource.Neutral, val rgb: Int? = null)

@Serializable
data class BubbleColors(val sent: BubbleTint = BubbleTint(), val reply: BubbleTint = BubbleTint(BubbleSource.Wave))

/** How checkouts of one repository on several machines are put together. */
@Serializable
enum class ProjectGrouping {
    @SerialName("repository") Repository,
    @SerialName("repository_path") RepositoryPath,
    @SerialName("separate") Separate,
}

/** What a message does while the agent is still running. */
@Serializable
enum class FollowUp {
    @SerialName("steer") Steer,
    @SerialName("queue") Queue,
}

@Serializable
enum class ReturnKey {
    @SerialName("send") Send,
    @SerialName("newline") NewLine,
}

@Serializable
enum class ToolCalls {
    @SerialName("showAll") ShowAll,
    @SerialName("hideSuccessful") HideSuccessful,
    @SerialName("hideAll") HideAll,

    /** Only final answers. */
    @SerialName("zen") Zen,
}

/** A thread can be quieter than the phone's general alert settings. */
@Serializable
enum class ThreadAlerts {
    @SerialName("all") All,
    @SerialName("needed") Needed,
    @SerialName("none") None;

    fun allows(needsUser: Boolean) = this == All || this == Needed && needsUser
}

/** What was chosen for single threads and for whole projects, each by its computer and id. A thread's own choice counts before that of its project. */
data class AlertChoice(val threads: Map<String, ThreadAlerts> = emptyMap(), val projects: Map<String, ThreadAlerts> = emptyMap()) {
    fun of(environmentId: String, threadId: String, projectId: String?): ThreadAlerts =
        threads[threadKey(environmentId, threadId)] ?: ofProject(environmentId, projectId)

    fun ofProject(environmentId: String, projectId: String?): ThreadAlerts = projectId?.let { projects[threadKey(environmentId, it)] } ?: ThreadAlerts.All
}

val Prefs.alertChoice: AlertChoice get() = AlertChoice(this[DevicePrefs.threadAlerts], this[DevicePrefs.projectAlerts])

@Serializable
enum class SwipeAction {
    @SerialName("settle") Settle,
    @SerialName("pin") Pin,
    @SerialName("copy-thread") CopyThread,
    @SerialName("mark-read") MarkRead,
    @SerialName("mark-unread") MarkUnread,
    @SerialName("snooze") Snooze,
}

@Serializable
data class SwipeActions(val full: SwipeAction = SwipeAction.Settle, val secondary: SwipeAction = SwipeAction.Snooze) {
    /** The two slots never hold the same action, so choosing the other one's swaps them. */
    fun withFull(action: SwipeAction) = SwipeActions(action, if (action == secondary) full else secondary)

    fun withSecondary(action: SwipeAction) = if (action == full) this else copy(secondary = action)
}

/** A tab that can be hidden. Home always stays. */
@Serializable
enum class HomeTab {
    @SerialName("threads") Threads,
    @SerialName("pullRequests") PullRequests,
    @SerialName("issues") Issues,
    @SerialName("usage") Usage,
    @SerialName("gallery") Gallery,
}

@Serializable
enum class MicrophoneKind {
    @SerialName("wired") Wired,
    @SerialName("bluetooth") Bluetooth,
    @SerialName("builtIn") BuiltIn,
}

/** One place in the microphone order: a named device, or every other device of [kind]. */
@Serializable
data class MicrophoneEntry(val kind: MicrophoneKind, val uid: String? = null, val name: String? = null) {
    val key: String get() = uid ?: "kind:$kind"
}

@Serializable
data class ReadAloudSettings(
    /** off, system, local, xai, openrouter or elevenlabs. */
    val provider: String = "off",
    val environmentId: String? = null,
    val model: String = "",
    val voice: String = "",
    val speed: Float = 1f,
    val language: String = "auto",
    val skipCodeBlocks: Boolean = true,
    val backgroundPlayback: Boolean = true,
)

/** Whether other computers may use this one's source control sign-in for pull requests. */
@Serializable
enum class PullRequestRouting {
    @SerialName("off") Off,
    @SerialName("read") Read,
    @SerialName("read-write") ReadAndAct,
}

/** A choice holds only for the addresses it was made for. */
@Serializable
data class RoutingChoice(val addresses: Set<String>, val routing: PullRequestRouting)

private val SavedEnvironment.ownAddresses: Set<String> get() = routes.filter { !it.learned }.map { it.address ?: it.id }.toSet()

fun Prefs.pullRequestRouting(environment: SavedEnvironment): PullRequestRouting =
    this[DevicePrefs.pullRequestRouting][environment.id]?.takeIf { it.addresses == environment.ownAddresses }?.routing ?: PullRequestRouting.Off

fun Prefs.setPullRequestRouting(environment: SavedEnvironment, routing: PullRequestRouting) {
    val others = this[DevicePrefs.pullRequestRouting] - environment.id
    this[DevicePrefs.pullRequestRouting] = if (routing == PullRequestRouting.Off) others else others + (environment.id to RoutingChoice(environment.ownAddresses, routing))
}

/** How long the model may think when it writes for the user. [wire] is its own name for that effort. */
@Serializable
enum class HelpEffort(val wire: String) {
    @SerialName("low") Snappy("low"),
    @SerialName("medium") Balanced("medium"),
    @SerialName("high") Thorough("high"),
}

/** What one feature does differently from the rest. Null follows [WritingHelp]. */
@Serializable
data class FeatureHelp(val on: Boolean? = null, val model: String? = null, val effort: HelpEffort? = null)

/** The page "Writing help". A model is "instanceId/slug"; a computer that does not offer it uses its automatic one. */
@Serializable
data class WritingHelp(
    val on: Boolean = true,
    val model: String? = null,
    val effort: HelpEffort = HelpEffort.Snappy,
    /** By [SmartFeature.key]. */
    val features: Map<String, FeatureHelp> = emptyMap(),
    /** Seconds between two lines of live progress, one of [ProgressPaces]. */
    val progressEvery: Int = 60,
    /** The computer that helps when a thread's own can't, because the user picked it. Null is nobody: a thread's text never travels by itself. */
    val environmentId: String? = null,
) {
    /** Early pickers wrote the catalog's colon separator. A provider ID contains neither a slash nor a colon. */
    internal fun restoredKeys(): WritingHelp {
        fun restore(key: String?): String? {
            if (key == null || ':' !in key.substringBefore('/')) return key
            return key.replaceFirst(':', '/')
        }
        return copy(model = restore(model), features = features.mapValues { (_, entry) -> entry.copy(model = restore(entry.model)) })
    }

    /** A drafted reply had no setting of its own before, and begins with that of "Catch me up". */
    private fun own(feature: SmartFeature) = features[feature.key] ?: if (feature == SmartFeature.Reply) features[SmartFeature.CatchUp.key] else null

    fun allows(feature: SmartFeature): Boolean = on && chosen(feature)

    /** The feature's own switch, whatever the main one says. Summaries replace the agent's words, so they start off. */
    fun chosen(feature: SmartFeature): Boolean = own(feature)?.on ?: (feature != SmartFeature.Summary)

    /** Null is automatic: the agent's small model for a quick feature, the computer's default for the others. */
    fun model(feature: SmartFeature): String? = own(feature)?.model ?: if (feature.quick) null else model

    /** What the app does by itself runs often, so it stays snappy unless it was given its own effort. */
    fun effort(feature: SmartFeature): HelpEffort = own(feature)?.effort ?: if (feature.quick || feature == SmartFeature.Recap) HelpEffort.Snappy else effort

    fun with(feature: SmartFeature, change: (FeatureHelp) -> FeatureHelp): WritingHelp {
        val next = change(own(feature) ?: FeatureHelp())
        // From the first change of either on, the two no longer follow each other.
        val apart = if (feature == SmartFeature.CatchUp) features + (SmartFeature.Reply.key to (own(SmartFeature.Reply) ?: FeatureHelp())) else features
        return copy(features = if (next == FeatureHelp() && feature != SmartFeature.Reply) apart - feature.key else apart + (feature.key to next))
    }

    companion object {
        val ProgressPaces = listOf(15, 30, 60)
    }
}

/** How often each feature wrote in the last days, by "day/feature". Kept on this phone, and only to show it to the user. */
@Serializable
data class HelpUses(
    val counts: Map<String, Int> = emptyMap(),
    val usage: Map<String, List<HelperUsage>> = emptyMap(),
) {
    private fun day(key: String) = key.substringBefore('/').toLongOrNull() ?: 0

    /** One more on [today], counted in days since 1970. Older days than the last [Days] are dropped. */
    fun plus(feature: SmartFeature, today: Long, use: HelperUsage? = null): HelpUses {
        val key = "$today/${feature.key}"
        val kept = usage.filterKeys { day(it) > today - Days }.toMutableMap()
        if (use != null) {
            val rows = kept[key].orEmpty().toMutableList()
            val index = rows.indexOfFirst { it.machine == use.machine && it.model == use.model && it.estimated == use.estimated }
            if (index < 0) rows += use else {
                val old = rows[index]
                rows[index] = use.copy(tokens = old.tokens + use.tokens, requests = old.requests + use.requests)
            }
            kept[key] = rows
        }
        return HelpUses(counts.filterKeys { day(it) > today - Days } + (key to (counts[key] ?: 0) + 1), kept)
    }

    fun details(today: Long, feature: SmartFeature): List<HelperUsage> =
        usage.filterKeys { day(it) in (today - Days + 1)..today && it.substringAfter('/') == feature.key }.values.flatten()

    /** The last [Days] days, what wrote most first. */
    fun recent(today: Long): List<Pair<SmartFeature, Int>> = SmartFeature.entries
        .map { feature -> feature to counts.entries.sumOf { (key, count) -> if (day(key) in (today - Days + 1)..today && key.substringAfter('/') == feature.key) count else 0 } }
        .filter { it.second > 0 }.sortedByDescending { it.second }

    companion object {
        private const val Days = 7
    }
}

/** Settings of this device that the settings screens change and other screens follow. */
object DevicePrefs {
    val writingHelp = pref("writingHelp", WritingHelp())
    val helpUses = pref("writingHelpUses", HelpUses())

    /** A language tag, or "system" for the one the phone speaks. */
    val language = pref("language", Language.System)
    val projectGrouping = pref("projectGroupingMode", ProjectGrouping.Repository)
    /** Threads stand by day, the newest first. Without it they stand in the order the user gave them. The name is from T3. */
    val workingSection = pref("workingShelfEnabled", true)
    val useLastProject = pref("useLastProjectForNewThreads", true)

    val toolCalls = pref("toolCallVisibility", ToolCalls.ShowAll)
    /** When a finished turn becomes one row in its chat. */
    val foldTurns = pref("foldTurnsAfter", FoldTurns.Hour)
    val modelUsageRing = pref("modelUsageRing", false)
    val pastAgents = pref("pastAgents", true)
    val compactAgents = pref("compactAgents", false)
    val bubbleColors = pref("bubbleColors", BubbleColors())
    val closeReplies = pref("closeReplies", false)
    val largeReplies = pref("largeReplies", false)
    val agentFilter = pref("agentFilter", "All")
    val chatBubbles = pref("chatBubbles", true)
    val renderMath = pref("mathRenderingEnabled", true)
    val showUsageConsumed = pref("usageLimitsShowUsed", false)

    val followUp = pref("followUpBehavior", FollowUp.Steer)
    /** Whether the user was told where a thread's connected device and browser are. */
    val nowIntroduced = pref("nowIntroduced", false)
    /** Whether Settle and Snooze were used from a menu, which explains them until then. */
    val menuSettled = pref("menuSettled", false)
    val menuSnoozed = pref("menuSnoozed", false)
    val openAtLastMessage = pref("openThreadsAtLastUserMessage", false)
    val resizeImages = pref("resizeImageAttachments", true)
    val streamingHaptics = pref("streamingHapticsEnabled", true)
    val returnKey = pref("composerEnterBehavior", ReturnKey.Send)

    val hiddenTabs = pref("hiddenNavigationTabs", emptySet<HomeTab>())

    /** Stored form of [ThreadRowLayout]. Empty is the default layout. */
    val threadRowLayout = pref("threadRowLayout", emptyMap<String, List<String>>())
    val threadRowLayoutSetAt = pref("threadRowLayoutSetAt", "")
    /** Only where it differs from the project of the thread. */
    val threadAlerts = pref("threadAlerts", emptyMap<String, ThreadAlerts>())
    val projectAlerts = pref("projectAlerts", emptyMap<String, ThreadAlerts>())
    val swipeActions = pref("threadSwipes", SwipeActions())

    val dictation = pref("dictationEnabled", true)
    val rawAudio = pref("rawAudioEnabled", false)
    val microphones = pref("microphones", emptyList<MicrophoneEntry>())
    val readAloud = pref("readAloud", ReadAloudSettings())

    /** By computer. Read it with [Prefs.pullRequestRouting], which checks that the choice still holds. */
    val pullRequestRouting = pref("pullRequestRouting", emptyMap<String, RoutingChoice>())

    val groupByProject = pref("boringSidebarEnabled", false)
    val groupTint = pref("sidebarThreadGroupTint", false)
    val dismissedDatabaseNotices = pref("dismissedDatabaseStorageNotices", emptySet<String>())

    /** Computers whose old permissions the user has been told about. */
    val permissionNoticesSeen = pref("permissionNoticesSeen", emptySet<String>())
}
