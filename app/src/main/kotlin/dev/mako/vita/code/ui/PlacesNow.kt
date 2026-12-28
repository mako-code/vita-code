package dev.mako.vita.code.ui

import android.content.res.Resources
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.ui.platform.LocalResources
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.R
import dev.mako.vita.code.data.Environments
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.home.HomeNow
import dev.mako.vita.code.home.homeNow
import dev.mako.vita.code.review.issuesNow
import dev.mako.vita.code.review.pullsNow
import dev.mako.vita.code.settings.usageNow
import dev.mako.vita.code.ui.dock.NowTone
import dev.mako.vita.code.ui.dock.PlaceNow
import dev.mako.vita.code.ui.dock.PlacesNow
import dev.mako.vita.code.ui.dock.Trouble
import java.text.NumberFormat
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf

/** The trouble the user has already read, and the computers that were in it then. */
data class ReadTrouble(val words: String, val computers: Set<String>) {
    companion object {
        /** For the time the app is away. */
        val Saver = listSaver<ReadTrouble?, String>({ read -> read?.let { listOf(it.words) + it.computers }.orEmpty() }, { if (it.isEmpty()) null else ReadTrouble(it[0], it.drop(1).toSet()) })
    }
}

/** Over and back again is news. A computer that is only out of reach for a moment has not said that its trouble is over. */
@Composable
fun ForgetsTrouble(workspace: Workspace) {
    val strains by rememberStrains()
    val over = workspace.read?.computers?.let { it.isNotEmpty() && it.all { one -> strains[one] == false } } == true
    LaunchedEffect(over) { if (over) workspace.read = null }
}

/** The computers that say now how they are, and whether they are in trouble. */
@Composable
internal fun rememberStrains(): State<Map<String, Boolean>> {
    val environments = LocalGraph.current.environments
    return remember(environments) { environments.strains() }.collectAsStateWithLifecycle(emptyMap())
}

@OptIn(ExperimentalCoroutinesApi::class)
private fun Environments.strains(): Flow<Map<String, Boolean>> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) flowOf(emptyMap()) else combine(all.map { one ->
        combine(one.link, one.pressure) { link, pressure -> if (link == Link.Online && pressure != null) one.id to pressure.warnings.isNotEmpty() else null }
    }) { it.filterNotNull().toMap() }
}.distinctUntilChanged()

/**
 * What is at each of [places] now, from what the app knows already. Nothing is asked for here, and what is not known
 * is left out. [seen] is the trouble the user has already read.
 */
@Composable
fun placesNow(places: List<Place>, here: Place, seen: String?): PlacesNow {
    val graph = LocalGraph.current
    val text = LocalResources.current
    val home = homeNow()
    val away by remember(graph) { graph.environments.away() }.collectAsStateWithLifecycle(emptyList())
    // All of the bar is composed anew when a page opens or closes, and a count is long to write.
    val atHome = remember(home, text) { home?.let { agents(it, text) } }
    val waiting = remember(home, text) { agentsWait(home, text) }
    val offline = remember(away, text) { unreachable(away, text) }
    val values = places.map { place ->
        key(place) {
            when (place) {
                Place.Home -> atHome
                Place.PullRequests -> pullsNow()?.let { PlaceNow(it) }
                Place.Issues -> issuesNow()?.let { PlaceNow(it) }
                Place.Gallery -> null
                Place.Usage -> usageNow()?.let { PlaceNow(it) }
                Place.Settings -> offline
            }
        }
    }
    return PlacesNow(values, waiting.takeIf { here != Place.Home }, home?.trouble?.let { Trouble(it, it != seen) })
}

/** Who waits for the user goes before who works. */
internal fun agents(now: HomeNow, text: Resources): PlaceNow? =
    agentsWait(now, text)?.let { PlaceNow(it, NowTone.Waits) } ?: if (now.working > 0) PlaceNow(text.counted(R.plurals.app_now_working, now.working)) else null

private fun agentsWait(now: HomeNow?, text: Resources): String? = now?.needsYou?.takeIf { it > 0 }?.let { text.counted(R.plurals.app_now_waiting, it) }

private fun unreachable(names: List<String>, text: Resources): PlaceNow? = when (names.size) {
    0 -> null
    1 -> text.getString(R.string.app_now_offline, names[0])
    else -> text.counted(R.plurals.app_now_offline_many, names.size)
}?.let { PlaceNow(it, NowTone.Wrong) }

private fun Resources.counted(id: Int, count: Int) = getQuantityString(id, count, NumberFormat.getIntegerInstance().format(count))

/** The computers that should be there and are not. While the phone itself is offline that says nothing about them. */
@OptIn(ExperimentalCoroutinesApi::class)
private fun Environments.away(): Flow<List<String>> = connections.filterNotNull().flatMapLatest { all ->
    if (all.isEmpty()) flowOf(emptyList())
    else combine(online, combine(all.map { it.link }) { links -> all.filterIndexed { index, _ -> links[index] is Link.Retrying || links[index] is Link.Blocked }.map { it.saved.label } }) { online, names -> if (online) names else emptyList() }
}.distinctUntilChanged()
