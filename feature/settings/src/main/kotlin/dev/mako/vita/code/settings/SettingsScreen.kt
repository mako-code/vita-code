package dev.mako.vita.code.settings

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.connect.ConnectSettings
import dev.mako.vita.code.connect.NotificationSettings
import dev.mako.vita.code.connect.NoticeRow
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.pref
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.IconButton
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Page
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.dock.pagePadding
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.motion.LocalOnTop

/** The names settings pages go by in routes and links. */
object SettingsPages {
    const val Computers = "environments"

    /** With the id of a computer behind it. */
    const val Computer = "environments/"
    const val Connect = "connect"
    const val Access = "access"
    const val Agents = "agents"
    const val Providers = "providers"
    const val Tasks = "scheduled-tasks"
    const val Tools = "tools"
    const val Chat = "chat"
    const val Voice = "voice"
    const val ReadAloud = "read-aloud"
    const val Help = "writing-help"
    const val HelpEach = "writing-help-each"
    const val ThreadList = "thread-list"
    const val Archive = "archive"
    const val Code = "source-control"

    /** With the key of a project behind it, that project. */
    const val Projects = "projects"
    const val Hosts = "code-hosts"
    const val Worktrees = "worktree-storage"
    const val Trackers = "issue-trackers"
    const val Notifications = "notifications"

    /** With an address behind it, which then stands in its field. */
    const val Relay = dev.mako.vita.protocol.RelayPage
    const val Appearance = "appearance"
    const val Wave = "wave"
    const val Play = "play"
    const val Achievements = "play/achievements"
    const val Finds = "play/finds"
    const val Outfits = "play/outfits"
    const val About = "about"
    const val Updates = "updates"
    const val Labs = "labs"
    const val Storage = "client-storage"
    const val Diagnostics = "diagnostics"

    /** With the name of a part behind it, its license. */
    const val Licenses = "open-source-licenses"
    const val Usage = "usage"
    const val Year = "wrapped"
    const val UsageAccount = "usage-account"
    const val UsageMore = "usage-numbers"

    /** The official app's link paths, after `settings/`, and pages that have become part of another one. */
    private val aliases = mapOf(
        "general" to ThreadList, "organization" to ThreadList, "thread-rows" to ThreadList, "voice/advanced" to ReadAloud, "provider-accounts" to Providers,
        "sharing" to Access, "access/clients" to Access, "access/permissions" to Access,
        "project" to Projects, "legal" to About, "auth" to Connect, "waitlist" to Connect, "environment-new" to Computers, UsageAccount to Usage,
    )

    /** Links that mean one row. */
    private val rows
        get() = mapOf(
            "threads" to Spot.Permissions, "thread-preferences" to Spot.Permissions, "new-threads" to Spot.Permissions, "agent-behavior" to Spot.Permissions, "worktrees" to Spot.Workspace,
            "maintenance" to Spot.Scope, "project-grouping" to Spot.Grouping, "navigation-tabs" to Spot.PullsTab, "language" to Spot.Chosen,
            "follow-ups" to Spot.FollowUp, "keyboard" to Spot.ReturnKey, "microphone" to Spot.Microphones,
        )

    /** A restored page can be composed at a different position. Allocate the key at navigation
     * time, independently of Compose and of any text supplied by an incoming link. */
    fun route(page: String?, environmentId: String? = null): Route.Settings {
        val path = page.orEmpty().substringBefore('#')
        val newTask = path == "$Tasks/new" || path.startsWith("$Tasks/new/")
        return Route.Settings(page, environmentId, if (newTask) java.util.UUID.randomUUID().toString() else null)
    }

    /** The page [link] leads to. A row knows its page, whatever page an older link names. */
    fun named(link: String): String {
        val page = link.substringBefore('#')
        val spot = spot(link)
        return if (spot != null && spot.page != Computer) spot.page else aliases[page] ?: page
    }

    /** The row [link] leads to, if it names one. */
    internal fun spot(link: String): Spot? = Spot.of(link) ?: rows[link]
}

/** Opens a settings page: beside the list on a wide screen, over it otherwise. */
val LocalOpenSettings = staticCompositionLocalOf<((String, String?) -> Unit)?> { null }

/** Opens a page, growing out of the row at `from` when there is one. */
@Composable
fun openSettings(): (page: String, environmentId: String?, from: Rect?) -> Unit {
    val beside = LocalOpenSettings.current
    val navigator = LocalNavigator.current
    val corner = with(LocalDensity.current) { 16.dp.toPx() }
    return remember(navigator, beside, corner) { { page, environmentId, from -> if (beside != null) beside(page, environmentId) else navigator.open(SettingsPages.route(page, environmentId), from, corner) } }
}

internal val LastPage = pref("settingsLastPage", SettingsPages.Computers)

@Composable
fun SettingsScreen(route: Route.Settings) {
    val navigator = LocalNavigator.current
    val page = route.page
    // The archive is a screen of its own. A link that asks for it here goes on there.
    if (page == SettingsPages.Archive) return LaunchedEffect(Unit) { navigator.replace(Route.Archive(route.environmentId)) }
    if (page != null) {
        SettingsPage(page, route.environmentId, navigator::back, route.taskDraftId)
        return
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        if (maxWidth < 840.dp) SettingsList(null, navigator::back) else WideSettings(navigator::back)
    }
}

@Composable
private fun WideSettings(onBack: () -> Unit) {
    val prefs = LocalGraph.current.prefs
    var open by rememberSaveable { mutableStateOf(SettingsPages.named(prefs[LastPage])) }
    var environmentId by rememberSaveable { mutableStateOf<String?>(null) }
    val leaving = remember { Leaving() }
    val show = remember {
        { page: String, environment: String? ->
            leaving.pass {
                open = page
                environmentId = environment
                // The page of one thing means nothing once that thing is gone.
                if ('/' !in page && environment == null) prefs[LastPage] = page.substringBefore('#')
            }
        }
    }
    // The last handler wins. The search and the page beside it come later, so they are asked first.
    BackHandler(LocalOnTop.current) { leaving.pass(onBack) }
    CompositionLocalProvider(LocalOpenSettings provides show, LocalLeaving provides leaving) {
        Row(Modifier.fillMaxSize()) {
            Box(Modifier.width(380.dp).fillMaxHeight()) { SettingsList(open, { leaving.pass(onBack) }) }
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopCenter) {
                Box(Modifier.width(680.dp)) { key(open, environmentId) { SettingsPage(open, environmentId, null) } }
            }
        }
    }
}

@Composable
private fun SettingsPage(link: String, environmentId: String?, onBack: (() -> Unit)?, taskDraftId: String? = null) {
    val aim = remember(link) { SettingsPages.spot(link)?.let(::Aim) }
    CompositionLocalProvider(LocalAim provides aim) { NamedPage(SettingsPages.named(link), environmentId, taskDraftId, onBack) }
}

@Composable
internal fun NamedPage(page: String, environmentId: String?, taskDraftId: String? = null, onBack: (() -> Unit)?) {
    when (page) {
        SettingsPages.Computers -> ComputersPage(onBack)
        SettingsPages.Connect -> ConnectSettings(onBack)
        SettingsPages.Access -> AccessPage(environmentId, onBack)
        SettingsPages.Agents -> AgentsPage(onBack)
        SettingsPages.Providers -> ProvidersPage(onBack)
        SettingsPages.Tasks -> ScheduledTasksPage(environmentId, onBack)
        SettingsPages.Tools -> ToolsPage(onBack)
        SettingsPages.Chat -> ChatPage(onBack)
        SettingsPages.Voice -> VoicePage(onBack)
        SettingsPages.ReadAloud -> ReadAloudPage(onBack)
        SettingsPages.Help -> WritingHelpPage(onBack)
        SettingsPages.HelpEach -> HelpEachPage(onBack)
        SettingsPages.ThreadList -> ThreadListPage(onBack)
        SettingsPages.Code -> CodePage(onBack)
        SettingsPages.Projects -> ProjectsPage(onBack)
        SettingsPages.Hosts -> HostsPage(onBack)
        SettingsPages.Worktrees -> WorktreesPage(onBack)
        SettingsPages.Trackers -> TrackersPage(onBack)
        SettingsPages.Notifications -> NoticesPage(onBack)
        SettingsPages.Relay -> RelayPage(null, onBack)
        SettingsPages.Appearance -> AppearancePage(onBack)
        SettingsPages.Wave -> WavePage(onBack)
        SettingsPages.Play -> PlayPage(onBack)
        SettingsPages.Achievements -> Achievements(onBack)
        SettingsPages.Finds -> FindsPage(onBack)
        SettingsPages.Outfits -> Outfits(onBack)
        SettingsPages.About -> AboutPage(onBack)
        SettingsPages.Updates -> UpdatesPage(onBack)
        SettingsPages.Labs -> LabsPage(onBack)
        SettingsPages.Storage -> StoragePage(onBack)
        SettingsPages.Diagnostics -> DiagnosticsPage(onBack)
        SettingsPages.Licenses -> LicensesPage(null, onBack)
        // An old link may ask for the spending instead of the limits.
        SettingsPages.Year -> YearPage(onBack)
        SettingsPages.UsageMore -> UsageMorePage(onBack)
        SettingsPages.Usage, "usage?tab=usage" -> UsagePage(if (page == SettingsPages.Usage) UsageView.Limits else UsageView.Cost, onBack)
        else -> {
            // What follows the page names one thing on it.
            val one = page.substringAfter('/', "")
            when (page.substringBefore('/').takeIf { one.isNotEmpty() }) {
                SettingsPages.Computers -> EnvironmentScreen(Route.Environment(one), onBack)
                SettingsPages.Relay -> RelayPage(one, onBack)
                SettingsPages.Tasks -> TaskEditorPage(one, environmentId, taskDraftId, onBack)
                SettingsPages.Tools -> ToolFormPage(one, environmentId, onBack)
                SettingsPages.Projects -> ProjectPage(one, onBack)
                SettingsPages.Licenses -> LicensesPage(one, onBack)
                SettingsPages.UsageAccount -> UsageAccountPage(one, onBack)
                else -> Page(stringResource(R.string.settings_title), onBack) {
                    item { Empty(stringResource(R.string.settings_unknown_page_title), stringResource(R.string.settings_unknown_page)) }
                }
            }
        }
    }
}

@Composable
private fun UsagePage(view: UsageView, onBack: (() -> Unit)?) = Column(Modifier.fillMaxSize().statusBarsPadding()) {
    if (onBack != null) IconButton(Icons.Back, stringResource(R.string.settings_back), Modifier.padding(start = 6.dp, top = 4.dp), onClick = onBack)
    UsageContent(pagePadding(extra = 0.dp), view)
}

/** The page is drawn beside the connection it is about. This gives the search a way to its rows. */
@Composable
private fun NoticesPage(onBack: (() -> Unit)?) {
    val open = openSettings()
    val prefs = LocalGraph.current.prefs
    val help by prefs.state(DevicePrefs.writingHelp)
    val list = rememberLazyListState()
    NotificationSettings(onBack, { row -> Modifier.spot(row.spot) }, list = list, aimed = { rows ->
        aimed(list, above = 1) {
            item(key = "delivery") { DeliverySummary() }
            rows()
        }
    }, relay = { RelayRow { open(SettingsPages.Relay, null, it) } }) {
        Rows(Modifier.padding(top = 12.dp)) {
            OpenRow(stringResource(R.string.settings_help_summary), onOff(help.allows(SmartFeature.Summary)), note = stringResource(R.string.settings_help_summary_detail)) { open(Spot.HelpSummary.link, null, it) }
        }
    }
}

private val NoticeRow.spot: Spot
    get() = when (this) {
        NoticeRow.Alerts -> Spot.Alerts
        NoticeRow.Needed -> Spot.WhenNeeded
        NoticeRow.Done -> Spot.WhenDone
        NoticeRow.Main -> Spot.MainSession
        NoticeRow.Picture -> Spot.AlertPicture
        NoticeRow.Live -> Spot.LiveUpdate
        NoticeRow.Quiet -> Spot.QuietHours
        NoticeRow.Sounds -> Spot.AlertSounds
        NoticeRow.Stay -> Spot.StayConnected
    }
