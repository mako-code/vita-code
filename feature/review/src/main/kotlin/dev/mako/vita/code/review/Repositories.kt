package dev.mako.vita.code.review

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Empty
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.SheetBody
import dev.mako.vita.code.ui.menu.Panel
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.press
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.review.folded
import dev.mako.vita.protocol.review.Repository
import dev.mako.vita.protocol.review.RepositoryChoice
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map

/** One owner with their repositories, as they stand in the list to choose from. */
internal data class Owned(val key: String, val name: String, val all: List<Repository>)

/** By owner. Whoever is signed in stands first, and a host is only named where there are several. */
internal fun byOwner(all: List<Repository>, signedIn: Set<String>): List<Owned> {
    val hosts = all.mapTo(HashSet()) { it.host }.size > 1
    return all.groupBy { it.ownerKey }.map { (key, own) -> Owned(key, own[0].owner.ifEmpty { own[0].host } + if (hosts && own[0].owner.isNotEmpty()) " · ${own[0].host}" else "", own) }
        .sortedBy { if (it.all[0].owner.lowercase() in signedIn) 0 else 1 }
}

/** What there is to choose from on a page, and what a choice does there. */
internal interface Repositories {
    val repositories: List<Repository>

    /** The names under which the user is signed in to the hosts, in small letters. */
    val signedIn: Set<String>

    fun lookAt(next: RepositoryChoice)
}

/** How many of [all] are looked at, or null while nothing is left out. */
internal fun RepositoryChoice.some(all: List<Repository>): String? = if (everything) null else say(R.string.review_repositories_some, grouped(all.count { shows(it.key) }), grouped(all.size))

/** The entry of a filter menu. With a single repository there is nothing to choose. */
internal fun Repositories.entry(choice: RepositoryChoice): Panel? =
    if (repositories.size < 2 && choice.everything) null else Panel(say(R.string.review_repositories), choice.some(repositories) ?: say(R.string.review_repositories_all), Icons.Branch) { RepositoryPicker(this) }

/** The projects of these computers, by their ids, whenever one of them joins, goes or changes. */
internal fun projectsOf(connections: List<EnvironmentConnection>): Flow<Map<String, Map<String, ProjectShell>>> =
    if (connections.isEmpty()) flowOf(emptyMap()) else combine(connections.map { machine -> machine.shell.map { it.projects }.distinctUntilChanged().map { machine.id to it } }) { it.toMap() }

/** Whether [project] belongs to a repository that is looked at, or to none. */
internal fun RepositoryChoice.shows(project: ProjectShell?): Boolean = project?.repositoryIdentity?.let { shows(it.canonicalKey.lowercase()) } != false

/** So many lines can be looked through at once. With more, whoever has several repositories stands there as one line that opens. */
private const val Lookable = 8

/** Ticks for every repository, and for all of an owner at once. What is chosen holds at once. */
@Composable
internal fun RepositoryPicker(page: Repositories) {
    val choice by LocalGraph.current.prefs.state(ReviewPrefs.repositories)
    var query by remember { mutableStateOf("") }
    val needle = folded(query.trim())
    val all = page.repositories
    val owners = byOwner(all, page.signedIn)
    val folds = all.size > Lookable
    var open by remember { mutableStateOf(emptySet<String>()) }
    val found = owners.mapNotNull { owned -> owned.copy(all = if (needle in folded(owned.name)) owned.all else owned.all.filter { needle in folded(it.name) }).takeIf { it.all.isNotEmpty() } }
    PickPanel(query, { query = it }, say(R.string.review_search_repositories), say(R.string.review_repositories_note), if (found.isEmpty()) say(R.string.review_nothing_matches) else null) {
        for (owned in found) {
            val whole = owners.first { it.key == owned.key }.all
            val several = whole.size > 1
            // What was searched for is never folded away.
            val unfolded = !folds || needle.isNotEmpty() || owned.key in open
            if (several) item(key = owned.key) {
                val shown = whole.count { choice.shows(it.key) }
                PickLine(
                    owned.name, shown == whole.size, several = true, detail = if (shown == 0 || shown == whole.size) if (folds) grouped(whole.size) else null else say(R.string.review_repositories_some, grouped(shown), grouped(whole.size)),
                    leading = if (folds && needle.isEmpty()) ({ Fold(unfolded, owned.name) { open = if (unfolded) open - owned.key else open + owned.key } }) else null,
                ) { page.lookAt(choice.toggledOwner(owned.key, all)) }
            }
            if (several && !unfolded) continue
            for (repository in owned.all) item(key = repository.key) {
                PickLine(
                    if (several || repository.owner.isEmpty()) repository.name else "${owned.name.substringBefore(" · ")}/${repository.name}", choice.shows(repository.key), several = true, detail = repository.copy?.let { say(R.string.review_repository_copy, it) },
                    leading = if (folds && needle.isEmpty()) ({ Spacer(Modifier.width(FoldWidth)) }) else if (several) ({ Spacer(Modifier.width(4.dp)) }) else null,
                ) { page.lookAt(choice.toggled(repository)) }
            }
        }
    }
}

private val FoldWidth = 24.dp

/** Opens the line of an owner, beside its tick. It is touched in a wider place than it takes. */
@Composable
private fun Fold(open: Boolean, name: String, onToggle: () -> Unit) {
    val turn by animateFloatAsState(if (open) 0f else -90f, Springs.quick(), label = "fold")
    val state = say(if (open) R.string.review_expanded else R.string.review_collapsed)
    Box(Modifier.width(FoldWidth), contentAlignment = Alignment.Center) {
        Box(Modifier.requiredSize(48.dp).press(label = say(if (open) R.string.review_fold else R.string.review_unfold), onClick = onToggle).semantics { contentDescription = name; stateDescription = state }, contentAlignment = Alignment.Center) {
            Icon(Icons.Chevron, Modifier.graphicsLayer { rotationZ = turn }, 18.dp, Vita.colors.muted)
        }
    }
}

internal fun chooseRepositories(navigator: Navigator, page: Repositories) = navigator.sheet { SheetBody(say(R.string.review_repositories)) { RepositoryPicker(page) } }

/** What a list says when no repository is chosen. */
@Composable
internal fun NoRepository(navigator: Navigator, page: Repositories) =
    Empty(say(R.string.review_repositories_none), say(R.string.review_repositories_none_about), action = say(R.string.review_repositories_choose)) { chooseRepositories(navigator, page) }

/** Where a list ends: how many repositories are left out of it, and the way to them. */
@Composable
internal fun LeftOut(many: Int, navigator: Navigator, page: Repositories) =
    QuietAction(sayCount(R.plurals.review_repositories_hidden, many), Modifier.padding(start = 12.dp, top = 8.dp), color = Vita.colors.muted) { chooseRepositories(navigator, page) }
