package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withTimeoutOrNull

/** What Home counts, whatever it is narrowed to. */
data class HomeNow(val working: Int, val needsYou: Int, /** Which computer is short of something, in one sentence. */ val trouble: String? = null)

/** Puts Home together once, with the pictures of its first rows, before anybody looks at it. */
suspend fun warmHome(graph: Graph) {
    val store = HomeStore.of(graph)
    withTimeoutOrNull(3_000) {
        val state = store.state.first { it.stands }
        val first = state.live.mapNotNull { state.cards[it.key]?.row } + state.items.mapNotNull { (it as? HomeItem.Row)?.row }
        graph.tiles.warm(graph, first.take(FirstRows).mapNotNull { it.mark.project })
    }
    store.warm = true
}

/** More than any screen has at once. */
private const val FirstRows = 24

/** Null until a computer has told its threads. */
@Composable
fun homeNow(): HomeNow? {
    val graph = LocalGraph.current
    val now by remember(graph) {
        HomeStore.of(graph).state.map { state -> if (state.loaded) HomeNow(state.working, state.needsYou, state.pressure.takeIf { it.isNotEmpty() }?.let(::summary)) else null }.distinctUntilChanged()
    }.collectAsStateWithLifecycle(null)
    return now
}

/** Opens what is known about the computers in trouble: what each is short of, and which agents take the most of it. */
@Composable
fun rememberTroublePage(frame: HomeFrame): () -> Unit {
    val store = HomeStore.of(LocalGraph.current)
    val navigator = LocalNavigator.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()
    return remember(store, navigator, frame, view) { { navigator.showPressure(store, HomeActions(store, HomeUi(), navigator, frame, view, scope)) } }
}
