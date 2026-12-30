package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import android.content.res.Configuration
import android.content.res.Resources
import android.os.LocaleList
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.core.R as CoreR
import dev.mako.vita.code.data.AccountState
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.ui.BackToTop
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.FollowsHero
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalHomeFrame
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.LocalTabShown
import dev.mako.vita.code.ui.Measure
import dev.mako.vita.code.ui.OnScreenKey
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.ScreenKey
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.aboveDock
import dev.mako.vita.code.ui.chats.WaveRoom
import dev.mako.vita.code.ui.dock.dockPadding
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.SearchField
import dev.mako.vita.code.ui.motion.LocalOnTop
import dev.mako.vita.code.ui.motion.placeHeadline
import dev.mako.vita.code.ui.motion.prepareFirstRows
import dev.mako.vita.code.ui.strand.PullRefresh
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.foldText
import java.util.Locale
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** A page, with the [terms] people look for it by. Those of the first level say in a [note] what is in them. */
internal enum class Entry(val page: String, val title: Int, val terms: Int, val note: Int = 0, vararg val old: Int) {
    Computers(SettingsPages.Computers, R.string.settings_group_machines, R.string.settings_terms_maintenance, old = intArrayOf(R.string.settings_page_maintenance, R.string.settings_updates)),
    Agents(SettingsPages.Agents, R.string.settings_group_agents, R.string.settings_terms_threads, R.string.settings_about_agents, R.string.settings_threads_new),
    Help(SettingsPages.Help, R.string.settings_page_help, R.string.settings_terms_help, R.string.settings_about_help),
    Chat(SettingsPages.Chat, R.string.settings_page_chat, R.string.settings_terms_chat, R.string.settings_about_chat),
    Threads(SettingsPages.ThreadList, R.string.settings_page_threads, R.string.settings_terms_thread_rows, R.string.settings_about_threads, R.string.settings_page_thread_rows),
    Code(SettingsPages.Code, R.string.settings_page_code, R.string.settings_terms_source_control, R.string.settings_about_code, R.string.settings_page_source_control),
    Notifications(SettingsPages.Notifications, R.string.settings_page_notifications, R.string.settings_terms_notifications, R.string.settings_about_notifications),
    Appearance(SettingsPages.Appearance, R.string.settings_page_look, R.string.settings_terms_appearance, R.string.settings_about_look, R.string.settings_page_appearance),
    About(SettingsPages.About, R.string.settings_page_about, R.string.settings_terms_about, R.string.settings_about_about),

    Connect(SettingsPages.Connect, R.string.settings_page_connect, R.string.settings_terms_machines),
    Access(SettingsPages.Access, R.string.settings_sharing_title, R.string.settings_sharing_terms),
    Accounts(SettingsPages.Providers, R.string.settings_accounts, R.string.settings_terms_providers, old = intArrayOf(R.string.settings_page_providers)),
    Tasks(SettingsPages.Tasks, R.string.settings_page_tasks, R.string.settings_terms_tasks),
    Tools(SettingsPages.Tools, R.string.settings_page_tools, R.string.settings_terms_tools),
    Dictation(SettingsPages.Voice, R.string.settings_dictation, R.string.settings_terms_voice),
    ReadAloud(SettingsPages.ReadAloud, R.string.settings_read_aloud, R.string.settings_terms_aloud),
    Usage(SettingsPages.Usage, R.string.settings_tab_usage, R.string.settings_terms_limits, old = intArrayOf(R.string.settings_limits, R.string.usage_by_tokens, R.string.usage_by_worth)),
    Archive(SettingsPages.Archive, R.string.settings_page_archive, R.string.settings_terms_archive),
    Projects(SettingsPages.Projects, R.string.settings_page_projects, R.string.settings_terms_projects),
    Hosts(SettingsPages.Hosts, R.string.settings_hosts, R.string.settings_terms_hosts),
    Worktrees(SettingsPages.Worktrees, R.string.worktrees_page, R.string.worktrees_terms),
    Trackers(SettingsPages.Trackers, R.string.settings_trackers, R.string.settings_terms_trackers),
    Wave(SettingsPages.Wave, R.string.settings_page_wave, R.string.settings_terms_wave),
    Play(SettingsPages.Play, R.string.settings_page_play, R.string.settings_terms_play, old = intArrayOf(CoreR.string.room_achievements, CoreR.string.growth_family_finds, R.string.room_wishes, R.string.room_outfits, R.string.room_name)),
    Labs(SettingsPages.Labs, R.string.settings_page_experiments, R.string.settings_terms_labs, old = intArrayOf(R.string.settings_page_labs)),
    ;

    fun words(text: Resources): List<String> = listOf(text.getString(title)) + old.map(text::getString) + text.getString(terms).split(',')

    companion object {
        val groups = listOf(
            R.string.settings_helpers_conversations to listOf(Chat, Threads, Help, Notifications),
            R.string.settings_helpers_workspace to listOf(Computers, Agents, Code),
            R.string.settings_helpers_personal to listOf(Appearance),
            R.string.settings_helpers_app to listOf(About),
        )
    }
}

/** The words of the app in English, which people know settings by from elsewhere. */
@Composable
internal fun rememberEnglish(): Resources {
    val context = LocalContext.current
    return remember(context) { context.createConfigurationContext(Configuration().apply { setLocales(LocaleList(Locale.ENGLISH)) }).resources }
}

/** One setting the search found, on [machine] when each computer has its own. */
internal class Found(val spot: Spot, val machine: Machine?) {
    val link: String get() = if (machine == null) spot.link else "${SettingsPages.Computer}${machine.id}#${spot.name}"
}

private val noResults = SettingsResults()

/** Settings as a place of the app, among the lists. */
@Composable
fun SettingsPane() = SettingsList(null, null, dockPadding(4.dp))

/**
 * The questions somebody comes with, each with what is behind it. A search shows single settings with their
 * values, and opens the page at that row. With [place] it is one of the places of the app, below the wave.
 */
@Composable
fun SettingsList(open: String?, onBack: (() -> Unit)?, place: PaddingValues? = null) {
    val scope = rememberSettingsScope()
    val state by scope.observe()
    val navigator = LocalNavigator.current
    val openPage = openSettings()
    val resources = LocalResources.current
    val english = rememberEnglish()
    val graph = LocalGraph.current
    val corner = with(LocalDensity.current) { 16.dp.toPx() }
    var query by rememberSaveable { mutableStateOf("") }
    val searches = query.isNotBlank()
    val account by graph.connect.account.collectAsStateWithLifecycle()
    val help by graph.prefs.state(DevicePrefs.writingHelp)
    val aloud by graph.prefs.state(DevicePrefs.readAloud)
    val (updateMatch, machines, pages, spots, projects) = if (searches) {
        val updates = LocalUpdates.current != null
        val index = remember(state, resources.configuration.locales, help, aloud.provider, updates) {
            SettingsIndex(state, resources, english, help, aloud.provider != "off", updates)
        }
        remember(index, query) { index.search(query) }
    } else noResults

    val work = rememberCoroutineScope()
    var refreshing by remember { mutableStateOf(false) }
    fun refresh() {
        if (refreshing) return
        refreshing = true
        work.launch {
            // Machines that are waiting for their next try get it now.
            state.machines.forEach { it.connection.wake() }
            if (account is AccountState.SignedIn) attempt { graph.connect.refresh() }
            refreshing = false
        }
    }

    val current = open?.let(SettingsPages::named)?.substringBefore('/')
    @Composable fun PageRow(entry: Entry, note: String?, value: String?) = OpenRow(stringResource(entry.title), value, chosen = current == entry.page, note = note) { from ->
        if (entry == Entry.Archive) navigator.open(Route.Archive(null), from, corner) else openPage(entry.page, null, from)
    }

    val field = remember { FocusRequester() }
    val hint = stringResource(R.string.settings_search)
    val title = stringResource(R.string.settings_title)
    fun LazyListScope.found() {
        item(key = "search", contentType = "search") { SearchField(query, hint, { query = it }, Modifier.focusRequester(field).padding(start = 12.dp, end = 12.dp, bottom = 12.dp)) }
        if (searches) {
            if (machines.isNotEmpty() || pages.isNotEmpty() || updateMatch) section("found") {
                if (updateMatch) UpdatesRow(current == SettingsPages.Updates)
                machines.forEach { machine -> OpenRow(machine.label, machine.statusText(resources)) { openPage(SettingsPages.Computer + machine.id, null, it) } }
                pages.forEach { entry -> PageRow(entry, entry.reach(state)?.let { stringResource(R.string.setup_applies_to, it.where()) }, null) }
            }
            if (projects.isNotEmpty()) section("found:projects", resources.getString(R.string.settings_page_projects)) {
                projects.forEach { project -> ProjectDestination(project, state) }
            }
            spots.groupBy { it.spot.page to it.machine?.id }.forEach { (where, found) ->
                val page = where.first
                val machine = found.first().machine
                section("found:$page:${machine?.id}", machine?.label ?: resources.getString(Entry.entries.find { it.page == page }?.title ?: R.string.settings_tab_usage)) {
                    found.forEach { one ->
                        val reach = if (machine == null) one.spot.reach(state)?.let { stringResource(R.string.setup_applies_to, it.where()) } else null
                        OpenRow(stringResource(one.spot.title), if (machine == null) one.spot.value(state) else null, note = reach) { openPage(one.link, null, it) }
                    }
                }
            }
            if (!updateMatch && machines.isEmpty() && pages.isEmpty() && spots.isEmpty() && projects.isEmpty()) item(key = "nothing") { Empty(stringResource(R.string.settings_no_results), stringResource(R.string.settings_no_results_for, query.trim())) }
            return
        }
        // Said once here. On its page, each locked setting names who locked it.
        val organizations = state.available.mapNotNull { machine -> machine.policy?.takeIf { it.locked.isNotEmpty() }?.organization }.distinct()
        val notice = if (organizations.isEmpty()) null else resources.getQuantityString(R.plurals.settings_managed_notice, organizations.size, listed(organizations))
        Entry.groups.forEachIndexed { index, (heading, entries) ->
            item(key = "pages:$heading", contentType = "navigation") {
                Column(Modifier.animateItem().padding(bottom = 8.dp)) {
                    Rows(title = stringResource(heading), compact = true) {
                        entries.forEach { entry ->
                            PageRow(entry, if (entry == Entry.Computers) state.computersNow(resources) else stringResource(entry.note), entry.value(state))
                            if (entry == Entry.Appearance) PetRow(chosen = current == SettingsPages.Play)
                            if (entry == Entry.About) UpdatesRow(current == SettingsPages.Updates)
                        }
                    }
                    if (index == 0 && notice != null) Note(notice)
                }
            }
        }
    }
    val front = LocalTabShown.current
    // Back belongs to the page that was opened from here for as long as there is one.
    val covered = if (place == null) !LocalOnTop.current else LocalHomeFrame.current.covered
    BackHandler(front && !covered && query.isNotEmpty()) { query = "" }
    val clock = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    PullRefresh(refreshing, stringResource(R.string.settings_refresh), { refresh() }, Modifier.fillMaxSize(), top = if (place != null) 0.dp else clock, wave = place != null) {
        if (place == null) return@PullRefresh SettingPage(title, onBack) { found() }
        val list = rememberLazyListState()
        val frame = LocalHomeFrame.current
        FollowsHero(list, Measure())
        BackToTop(frame, front, list)
        OnScreenKey(ScreenKey.Find, enabled = front && !covered) {
            work.launch {
                // The field can be above what is in sight, and then it is not there.
                if (list.firstVisibleItemIndex > 1) list.scrollToItem(1)
                snapshotFlow { list.layoutInfo.visibleItemsInfo.any { it.key == "search" } }.first { it }
                field.requestFocus()
            }
        }
        LazyColumn(
            Modifier.fillMaxSize().wrapContentWidth().widthIn(max = 640.dp).fillMaxSize()
                .aboveDock(list, place).prepareFirstRows(),
            state = list,
            contentPadding = PaddingValues(bottom = 12.dp),
        ) {
            item(key = "head", contentType = "head") {
                Column {
                    WaveRoom()
                    Text(title, Vita.type.headline, Modifier.semantics { heading() }.padding(start = 24.dp, end = 24.dp, bottom = 16.dp).placeHeadline())
                }
            }
            found()
        }
    }
}

/** The names of the computers, or what is wrong with one of them, so that nobody has to look for it. */
private fun ScopeState.computersNow(text: Resources): String {
    val lost = machines.filter { it.link is Link.Retrying || it.link is Link.Blocked }
    return when {
        machines.isEmpty() -> text.getString(R.string.settings_about_computers)
        lost.isEmpty() -> listed(machines.map { it.label })
        lost.size == 1 -> text.getString(R.string.settings_help_on_computer, lost[0].label, lost[0].statusText(text))
        else -> text.getQuantityString(R.plurals.settings_not_reached, lost.size, lost.size)
    }
}

@Composable
private fun Entry.value(state: ScopeState): String? {
    val prefs = LocalGraph.current.prefs
    return when (this) {
        Entry.Computers -> state.machines.count { it.link == Link.Online }.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.settings_connected, it, it) }
        Entry.Code -> state.offered.size.takeIf { it > 0 }?.let { number(it.toDouble()) }
        Entry.Help -> Spot.Help.value(state)
        Entry.Notifications -> Spot.Alerts.value(state)
        Entry.Appearance -> Spot.Mode.value(state)
        Entry.About -> Spot.Version.value(state)
        else -> null
    }
}

/** Whether one of [texts] has what was typed in it. */
internal fun has(query: String, vararg texts: String?): Boolean = foldText(query.trim()).let { words -> words.isEmpty() || texts.any { it != null && words in foldText(it) } }
