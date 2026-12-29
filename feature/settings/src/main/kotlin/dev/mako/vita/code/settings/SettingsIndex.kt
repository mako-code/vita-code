package dev.mako.vita.code.settings

import android.content.res.Resources
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.protocol.ProjectGroup
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.foldText
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.providerName

/** Pages whose settings live on computers, each with all of them at once. */
private val EachComputer = setOf(Entry.Access, Entry.Accounts, Entry.Tasks, Entry.Tools, Entry.Projects, Entry.Hosts, Entry.Trackers, Entry.Labs)

/** The computers something on this page changes, or null when it stays on this phone. */
internal fun Entry.reach(state: ScopeState): ScopeState? = when (this) {
    Entry.Agents, Entry.Code, Entry.Worktrees -> state
    in EachComputer -> state.everywhere()
    else -> null
}?.takeIf { it.available.isNotEmpty() }

private val DefaultSpots = setOf(Spot.DefaultModel, Spot.FallbackModel, Spot.TextModel, Spot.TitleInstructions, Spot.BaseFolder, Spot.SettleKeepPulls) + WritingSpots

/** The same for a single setting. One on the page of a computer already stands below its name. */
internal fun Spot.reach(state: ScopeState): ScopeState? = when {
    kind is Kind.ServerToggle || kind is Kind.ServerOneOf -> state
    this in DefaultSpots -> state
    this == Spot.Approvals || this == Spot.Reports || this == Spot.SettleMerged || this == Spot.SettleInactive -> state
    page == SettingsPages.Providers || page == SettingsPages.Tasks || page == SettingsPages.Tools || page == SettingsPages.Labs || this == Spot.HelpCleanup -> state.everywhere()
    page == SettingsPages.Worktrees -> state
    else -> null
}?.takeIf { it.available.isNotEmpty() }

/** Matching stays local. Neither typing nor showing results should contact a computer. */
internal class SettingsIndex(
    private val state: ScopeState,
    local: Resources,
    english: Resources,
    help: WritingHelp,
    aloud: Boolean,
    updates: Boolean,
) {
    private val languages = if (local === english || local.configuration.locales[0]?.language == "en") {
        listOf(local)
    } else listOf(local, english)
    private val updatesTerms = if (updates) folded(languages.flatMap { text ->
        listOf(R.string.vita_updates, R.string.vita_check, R.string.vita_last_checked, R.string.vita_installed,
            R.string.vita_notify, R.string.vita_wifi, R.string.vita_releases, R.string.vita_install).map(text::getString)
    } + "Vita Code") else null
    private val machines = state.machines.map { it to folded(listOf(it.label)) }
    private val projects = state.offered.map { it to folded(listOf(it.label)) }
    private val spots = Spot.entries.filter { it.isThere(state, help, aloud) }.associateWith { spot ->
        folded(languages.flatMap { spot.words(it, state) })
    }
    private val pages = Entry.entries.associateWith { entry ->
        folded(languages.flatMap(entry::words) + when (entry) {
            Entry.Accounts -> state.available.flatMap { machine ->
                val models = machine.modelProviders()
                val names = (machine.accountsHere() + models).distinctBy { it.instanceId }.flatMap { listOfNotNull(it.displayName, providerName(it.driver)) }
                val activity = ProviderActivitySettings(machine.settings)
                val labels = buildList {
                    if (models.isNotEmpty()) {
                        add(R.string.settings_models)
                        add(R.string.settings_models_add)
                    }
                    for (group in ServiceGroup.entries) if (machine.offers(group)) add(group.title)
                    if (machine.usageAccounts().any { it.allowed != null }) add(R.string.settings_usage_access_heading)
                    if (machine.may(Scope.ProvidersManage) && activity.offered) {
                        add(R.string.settings_activity_title)
                        if (activity.interval != null) add(R.string.settings_activity_checks)
                        if (activity.updates != null) add(R.string.settings_activity_updates)
                        if (activity.compaction != null) add(R.string.settings_activity_compact)
                        if (activity.pauseOnBattery != null) add(R.string.settings_activity_pause)
                    }
                }
                val services = ServiceGroup.entries.filter(machine::offers).flatMap { group ->
                    machine.settings.services(group).map { it.name }
                }
                names + services + languages.flatMap { language -> labels.map { language.getString(it) } }
            }
            Entry.Tools -> state.available.flatMap { machine ->
                if (!machine.may(Scope.ProvidersManage)) emptyList()
                else machine.settings["mcpServers"].obj()?.keys.orEmpty() +
                    machine.config?.providers.orEmpty().filter { it.enabled }.flatMap { it.toolFailures.map { failure -> failure.name } }
            }
            else -> emptyList()
        })
    }

    fun search(query: String): SettingsResults {
        val wanted = SettingsQuery(query)
        val rows = spots.filterValues(wanted::matches).keys.flatMap { spot ->
            if (spot.page == SettingsPages.Computer) state.machines.filter(spot::isOn).map { Found(spot, it) }
            else listOf(Found(spot, null))
        }
        // When an individual row matches, take the user straight there. The one row of Usage opens its filter, so the page is
        // offered as well. Without its tab there is no other way to it from here.
        val entries = pages.filter { (entry, terms) -> (entry == Entry.Usage || rows.none { it.spot.page == entry.page }) && wanted.matches(terms) }.keys.toMutableList()
        val destinations = projects.asSequence().filter { wanted.matches(it.second) }.map { it.first }.take(7).toList()
        if (destinations.size > 6 && Entry.Projects !in entries) entries += Entry.Projects
        return SettingsResults(
            updatesTerms?.let(wanted::matches) == true, machines.mapNotNull { (machine, terms) -> machine.takeIf { wanted.matches(terms) } },
            entries, rows, destinations.take(6),
        )
    }
}

internal data class SettingsResults(
    val updates: Boolean = false,
    val machines: List<Machine> = emptyList(),
    val pages: List<Entry> = emptyList(),
    val spots: List<Found> = emptyList(),
    val projects: List<ProjectGroup> = emptyList(),
)

private fun folded(terms: Collection<String>) = terms.map { foldText(it.trim()) }.distinct()

/** Every word starts a word of a term, or the letters appear close together in order. */
private class SettingsQuery(query: String) {
    private val words = foldText(query.trim()).split(' ').filter(String::isNotEmpty)
    private val letters = words.joinToString("")
    private val starts = words.map { " $it" }

    fun matches(terms: List<String>): Boolean {
        if (words.indices.all { i -> terms.any { term -> term.startsWith(words[i]) || starts[i] in term } }) return true
        if (letters.length < 3) return false
        return terms.any { term ->
            val start = term.indexOf(letters[0])
            if (start < 0) return@any false
            var at = 0
            // A run can finish beyond the gap limit as long as it keeps matching.
            for (i in start until term.length) {
                if (term[i] == letters[at]) {
                    at++
                    if (at == letters.length) return@any true
                } else if (i - start > letters.length * 2) break
            }
            false
        }
    }
}

internal fun matches(query: String, terms: List<String>): Boolean = SettingsQuery(query).matches(folded(terms))
