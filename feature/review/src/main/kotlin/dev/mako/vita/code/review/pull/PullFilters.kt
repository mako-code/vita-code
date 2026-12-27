package dev.mako.vita.code.review.pull

import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.contextmenu.builder.item
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.Avatar
import dev.mako.vita.code.review.PickLine
import dev.mako.vita.code.review.PickPanel
import dev.mako.vita.code.review.R
import dev.mako.vita.code.review.Repositories
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.Views
import dev.mako.vita.code.review.ask
import dev.mako.vita.code.review.choices
import dev.mako.vita.code.review.entry
import dev.mako.vita.code.review.labelColor
import dev.mako.vita.code.review.pickOne
import dev.mako.vita.code.review.review
import dev.mako.vita.code.review.say
import dev.mako.vita.code.review.sayList
import dev.mako.vita.code.review.shows
import dev.mako.vita.code.ui.Dot
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Menu
import dev.mako.vita.code.ui.menu.MenuHead
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.label
import dev.mako.vita.protocol.review.Actor
import dev.mako.vita.protocol.review.FilterOptions
import dev.mako.vita.protocol.review.ForgeLabel
import dev.mako.vita.protocol.review.PullFilters
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.Repository
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.review.SavedPullView
import dev.mako.vita.protocol.review.changeFilters
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.parsePullQuery
import dev.mako.vita.protocol.review.shownWith
import dev.mako.vita.protocol.review.toggledLabels
import dev.mako.vita.protocol.take
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.catch
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private val sorts get() = listOf("updated" to say(R.string.review_recently_updated), "created" to say(R.string.review_newest_created), "oldest" to say(R.string.review_oldest_updated))
private val drafts get() = listOf(null to say(R.string.review_all_drafts), "only" to say(R.string.review_drafts_only), "hide" to say(R.string.review_hide_drafts))
private val reviews get() = listOf(null to say(R.string.review_all_reviews), "approved" to say(R.string.review_approved), "changes-requested" to say(R.string.review_changes_requested), "review-required" to say(R.string.review_review_required), "none" to say(R.string.review_no_reviews))
private val checks get() = listOf(null to say(R.string.review_all_checks), "passing" to say(R.string.review_passing), "failing" to say(R.string.review_failing))

/** What the list is narrowed by, and how to change it. A typed qualifier and a choice here never contradict each other. */
class PullRefine(
    val environments: List<EnvironmentConnection>,
    val environmentId: String?,
    val controls: PullListControls,
    val query: String,
    val model: PullListModel,
    val change: (PullListControls, String) -> Unit,
    val choose: (String?) -> Unit,
    /** Which repositories the page looks at. It is no filter: it stays when they are reset, and holds for every view. */
    val choice: RepositoryChoice = RepositoryChoice(),
    private val look: (RepositoryChoice) -> Unit = {},
) : Repositories {
    override val repositories: List<Repository> get() = model.repositories
    override val signedIn: Set<String> get() = model.signedIn

    override fun lookAt(next: RepositoryChoice) {
        look(next)
        // A project that is not looked at any more can't be the only one that is listed.
        if (!next.shows(environments.find { it.id == controls.projectEnvironmentId }?.shell?.value?.projects?.get(controls.projectId))) change(controls.copy(projectId = null, projectEnvironmentId = null), query)
    }

    val shown: PullFilters get() = controls.filters.shownWith(parsePullQuery(query))
    /** Whether the menu holds something back or sorts otherwise. Whose they are is in sight beside it. */
    val narrowed: Boolean get() = shown != PullFilters() || controls.state != "open" || controls.projectId != null || controls.sort != "updated" || environmentId != null
    val changed: Boolean get() = controls != PullListControls() || environmentId != null || parsePullQuery(query).filters != PullFilters()

    fun filters(next: PullFilters) {
        val (text, filters) = changeFilters(query, controls.filters, next)
        change(controls.copy(filters = filters), text)
    }

    /** What the list shows, in a few words. */
    fun words(view: String?): String = listOfNotNull(
        view, pullStates.first { it.first == controls.state }.second, environments.find { it.id == environmentId }?.saved?.label,
        projects().find { it.first == controls.projectEnvironmentId && it.second == controls.projectId }?.third.takeIf { controls.projectId != null },
        shown.labels?.flatten()?.let(::sayList), shown.author?.let { if (it == "me") say(R.string.review_me) else it },
        reviews.first { it.first == shown.review }.second.takeIf { shown.review != null }, checks.first { it.first == shown.checks }.second.takeIf { shown.checks != null }, drafts.first { it.first == shown.draft }.second.takeIf { shown.draft != null },
    ).joinToString("  ·  ")

    internal fun menu(navigator: Navigator, views: Views): Menu = Menu(
        MenuHead(say(R.string.review_filters)),
        groups = listOf(
            listOfNotNull(
                views.page(navigator),
                entry(choice),
                if (environments.size > 1) pickOne(say(R.string.review_computer), listOf(null to say(R.string.review_all_computers)) + environments.map { it.id to it.saved.label }, environmentId, Icons.Machine) { choose(it) } else null,
                pickOne(say(R.string.review_project), projects().map { (machine, project, name) -> (machine to project) to name }, controls.projectEnvironmentId to controls.projectId, Icons.Project) { (machine, project) -> change(controls.copy(projectId = project, projectEnvironmentId = machine), query) },
            ),
            listOf(
                choices(say(R.string.review_state), pullStates, controls.state, Icons.PullRequest) { change(controls.copy(state = it), query) },
                Panel(say(R.string.review_labels), shown.labels?.flatten()?.let(::sayList) ?: say(R.string.review_all_labels), Icons.Tag) { LabelFilter(this@PullRefine) },
                Panel(say(R.string.review_author), when (shown.author) { null -> say(R.string.review_everyone); "me" -> say(R.string.review_me); else -> shown.author }, Icons.Person) { close -> AuthorFilter(this@PullRefine, close) },
                choices(say(R.string.review_reviews), reviews, shown.review, Icons.RequestReview) { filters(controls.filters.copy(review = it)) },
                choices(say(R.string.review_checks), checks, shown.checks, Icons.Check) { filters(controls.filters.copy(checks = it)) },
                choices(say(R.string.review_drafts), drafts, shown.draft, Icons.Draft) { filters(controls.filters.copy(draft = it)) },
                choices(say(R.string.review_order), sorts, controls.sort, Icons.Order) { change(controls.copy(sort = it), query) },
            ),
            if (!changed) emptyList() else listOf(Act(say(R.string.review_reset_filters), icon = Icons.Reset) {
                val (text, _) = changeFilters(query, controls.filters, PullFilters(), reset = true)
                choose(null)
                change(PullListControls(), text)
            }),
        ),
    )

    fun projects(): List<Triple<String?, String?, String>> {
        val all = environments.filter { environmentId == null || it.id == environmentId }.flatMap { machine ->
            machine.shell.value.projects.values.filter { project -> project.archivedAt == null && choice.shows(project) }.distinctBy { it.repositoryIdentity?.canonicalKey?.lowercase() ?: it.id }.map { machine to it }
        }
        val twice = all.groupBy { it.second.title }.filterValues { it.size > 1 }.keys
        return listOf<Triple<String?, String?, String>>(Triple(null, null, say(R.string.review_all_projects))) +
            all.map { (machine, project) -> Triple(machine.id, project.id, if (project.title in twice) "${project.title} · ${machine.saved.label}" else project.title) }.sortedBy { it.third.lowercase() }
    }
}

/** Asks every listed machine's hosts for names, a moment after the last key. */
@Composable
private fun hosted(refine: PullRefine, kind: String, query: String): Triple<List<ForgeLabel>, List<Actor>, String?> {
    var found by remember { mutableStateOf(Triple(emptyList<ForgeLabel>(), emptyList<Actor>(), null as String?)) }
    LaunchedEffect(query) {
        delay(250)
        val machines = refine.environments.filter { (refine.environmentId == null || it.id == refine.environmentId) && it.link.value == dev.mako.vita.code.data.Link.Online }
        val answers = coroutineScope {
            machines.map { machine ->
                async {
                    try {
                        machine.ask("pullRequests.filterOptions", buildJsonObject {
                            put("kind", kind)
                            refine.controls.projectId?.takeIf { refine.controls.projectEnvironmentId == machine.id }?.let { put("projectId", it) }
                            if (refine.controls.projectId == null) refine.model.asked(machine.id)?.let { put("projectIds", JsonArray(it.map(::JsonPrimitive))) }
                            query.trim().take(100).takeIf { it.isNotEmpty() }?.let { put("query", it) }
                        }, FilterOptions.serializer())
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        null
                    }
                }
            }.awaitAll()
        }
        found = Triple(
            answers.flatMap { it?.labels.orEmpty() }, answers.flatMap { it?.authors.orEmpty() },
            if (answers.isNotEmpty() && answers.all { it == null }) say(R.string.review_host_not_searched) else null,
        )
    }
    return found
}

@Composable
private fun LabelFilter(refine: PullRefine) {
    var query by remember { mutableStateOf("") }
    var picked by remember { mutableStateOf(refine.shown.labels.orEmpty().flatten()) }
    val (labels, _, problem) = hosted(refine, "labels", query)
    val known = refine.model.labels
    val needle = folded(query.trim())
    val rows = (picked.map { name -> (known + labels).find { it.name.equals(name, true) } ?: ForgeLabel(name) } + known.filter { needle in folded(it.name) } + labels).distinctBy { it.name.lowercase() }.take(100)
    fun commit(next: List<String>) {
        picked = next
        refine.filters(refine.controls.filters.copy(labels = next.map(::listOf).ifEmpty { null }))
    }
    PickPanel(query, { query = it }, say(R.string.review_search_labels), problem, if (rows.isNotEmpty()) null else if (query.isBlank()) say(R.string.review_no_labels) else say(R.string.review_no_label_named)) {
        if (query.isBlank()) item(key = "all:") { PickLine(say(R.string.review_every_label), picked.isEmpty()) { commit(emptyList()) } }
        items(rows, key = { "label:${it.name.lowercase()}" }) { label ->
            PickLine(label.name, picked.any { it.equals(label.name, true) }, several = true, leading = { Dot(labelColor(label.color) ?: Vita.colors.faint) }) { commit(toggledLabels(picked, label.name)) }
        }
    }
}

@Composable
private fun AuthorFilter(refine: PullRefine, close: () -> Unit) {
    var query by remember { mutableStateOf("") }
    val picked = refine.shown.author
    val (_, authors, problem) = hosted(refine, "authors", query)
    val needle = folded(query.trim())
    val rows = (listOfNotNull(picked?.takeIf { it != "me" }) + refine.model.authors.filter { needle in folded(it) } + authors.map { it.login }).distinctBy { it.lowercase() }.take(100)
    fun commit(next: String?) {
        close()
        refine.filters(refine.controls.filters.copy(author = next))
    }
    PickPanel(query, { query = it }, say(R.string.review_search_people), problem, if (rows.isEmpty() && query.isNotBlank()) say(R.string.review_nobody_named) else null) {
        if (query.isBlank()) {
            item(key = "all:") { PickLine(say(R.string.review_everyone), picked == null) { commit(null) } }
            item(key = "me:") { PickLine(say(R.string.review_me), picked == "me") { commit("me") } }
        }
        items(rows, key = { "author:${it.lowercase()}" }) { login ->
            PickLine(login, login.equals(picked, true), detail = authors.find { it.login == login }?.name, leading = { Avatar(authors.find { it.login == login } ?: Actor(login), 26.dp) }) { commit(login) }
        }
    }
}

@Composable
internal fun rememberPullViews(refine: PullRefine): Views {
    val prefs = LocalGraph.current.prefs
    val views by prefs.state(ReviewPrefs.pullViews)
    var chosen by rememberSaveable { mutableStateOf<String?>(null) }
    val current = views.find { it.id == chosen } ?: views.find { it.shows(refine.environmentId, refine.controls, refine.query) }
    return Views(
        views.map { it.id to it.name }, current?.id, current != null && !current.shows(refine.environmentId, refine.controls, refine.query), refine.changed || current != null,
        if (refine.controls.involvement == "reviewing") say(R.string.review_view_reviewing) else "",
        onPick = { id ->
            val view = views.first { it.id == id }
            chosen = id
            refine.choose(view.environmentId)
            prefs[ReviewPrefs.pullControls] = prefs[ReviewPrefs.pullControls] + (view.environmentId.orEmpty() to view.controls)
            refine.change(view.controls, view.query)
        },
        onSave = { name -> SavedPullView(UUID.randomUUID().toString(), name, refine.environmentId, refine.controls, refine.query).let { prefs[ReviewPrefs.pullViews] = views + it; chosen = it.id } },
        onUpdate = { id -> prefs[ReviewPrefs.pullViews] = views.map { if (it.id == id) it.copy(environmentId = refine.environmentId, controls = refine.controls, query = refine.query) else it } },
        onRename = { id, name -> prefs[ReviewPrefs.pullViews] = views.map { if (it.id == id) it.copy(name = name) else it } },
        onDelete = { id -> prefs[ReviewPrefs.pullViews] = views.filter { it.id != id } },
    )
}
