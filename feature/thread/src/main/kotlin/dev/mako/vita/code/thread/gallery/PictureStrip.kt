package dev.mako.vita.code.thread

import androidx.compose.foundation.layout.Column
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.theme.Vita
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.kit.ValueRow
import dev.mako.vita.code.ui.menu.Act
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.protocol.PicturePile
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import dev.mako.vita.protocol.ThreadState
import dev.mako.vita.protocol.WallShapes
import dev.mako.vita.protocol.pictureMoments
import dev.mako.vita.protocol.seenPictures
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChangedBy
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** The pictures of the loaded conversation. Looked for again only when a step or an answer is finished, not with every word. */
internal fun ThreadHost.seenHere(): Flow<List<SeenPicture>> = states.distinctUntilChangedBy(::finishedSteps).conflate().map { it.seenPictures(threadId, cwd).filter { one -> !one.guess } }
    // The menu and the card about now count without what is gone, so that is known before they open.
    .onStart { PictureShelf.of(graph).recall(ThreadKey(environmentId, threadId)) }.flowOn(Dispatchers.Default)

private fun finishedSteps(state: ThreadState): Pair<Int, String?> = state.rows.size to state.rows.lastOrNull { it.item.status == "completed" && !it.item.streaming }?.item?.id

/** The newest first, with what looks alike counted once. */
private fun latest(pictures: List<SeenPicture>, most: Int): List<PicturePile> = pictureMoments(pictures.takeLast(60)).flatMap { it.piles.asReversed() }.take(most)

/** A few pictures in one line, as many as there is room for, each in its own shape. Without [acts] they are only looked at. */
@Composable
private fun Strip(tiles: List<WallTile>, tall: Dp, acts: WallActs?, modifier: Modifier) = Layout(
    { for (tile in tiles) key(tile.top.id) { Tile(tile, acts, Modifier, small = true) } },
    modifier.fillMaxWidth().height(tall),
) { measurables, constraints ->
    val gap = WallGap.roundToPx()
    val height = tall.roundToPx()
    val minimum = if (acts == null) 0 else 48.dp.roundToPx()
    var left = 0
    val placed = ArrayList<Pair<Int, androidx.compose.ui.layout.Placeable>>()
    for ((at, one) in measurables.withIndex()) {
        val shape = tiles[at].top.picture.size?.let { it.width.toFloat() / it.height } ?: (4f / 3f)
        val width = (height * shape.coerceIn(WallShapes.start, 2f)).roundToInt().coerceAtLeast(minimum)
        // One that would be cut is left for the page of all of them.
        if (left > 0 && left + width > constraints.maxWidth) break
        placed += left to one.measure(Constraints.fixed(width.coerceAtMost(constraints.maxWidth), height))
        left += width + gap
    }
    layout(constraints.maxWidth, height) { placed.forEach { (x, one) -> one.placeRelative(x, 0) } }
}

/** The last pictures of a thread on its card on Home. A touch goes to the card, as everywhere else on it. */
@Composable
fun CardPictures(environmentId: String, threadId: String, modifier: Modifier) {
    val graph = LocalGraph.current
    val shelf = remember(graph) { PictureShelf.of(graph) }
    val key = remember(environmentId, threadId) { ThreadKey(environmentId, threadId) }
    val known by remember(shelf, key) { shelf.of(key) }.collectAsStateWithLifecycle(null)
    val connection = graph.environments.find(environmentId) ?: return
    val shell by connection.shell.collectAsStateWithLifecycle()
    val done = shell.threads[threadId]?.lastDone
    LaunchedEffect(shelf, connection, key, done) { shelf.glance(connection, threadId) }
    // Only of the last turn: what it shows is what was just done. Nothing is asked of a web host from here.
    val tiles = remember(known?.pictures, known?.lost) { known?.shown?.filter { known?.isLost(it.id) != true }.orEmpty().filter { it.source !is PictureSource.Web }.let { all -> latest(all.takeLastWhile { it.run == all.last().run }, 6) }.map { pile -> WallTile(pile.pictures.map { WallPicture(key, it) }, 0) } }
    if (tiles.isNotEmpty()) Strip(tiles, 56.dp, null, modifier.clearAndSetSemantics { })
}

private class NowActs(private val host: ThreadHost, private val pictures: List<SeenPicture>, private val go: (() -> Unit) -> Unit) : WallActs {
    override fun host(picture: WallPicture) = host

    override fun open(picture: WallPicture, origin: Rect) = go {
        val key = picture.thread
        val all = pictures.asReversed().filter { !host.held(it) }
        val images = all.map { one ->
            GalleryImage(one.target(key.environmentId)).also { it.note = PictureNote(host, host.shell?.title.orEmpty(), PictureCopy(host.graph, key, one), null) { OpenChat.of(key)?.jump?.invoke(one.entry) } }
        }
        host.openGallery(images, all.indexOfFirst { it.id == picture.id }.coerceAtLeast(0), null)
    }

    override fun menu(picture: WallPicture, origin: Origin) = host.openMediaMenu(picture.picture.target(picture.thread.environmentId), origin)
}

/** The last pictures of this conversation in the card about now, and the way to all of them. */
@Composable
internal fun NowPictures(host: ThreadHost, edge: Dp, go: (() -> Unit) -> Unit, empty: @Composable (List<SeenPicture>) -> Unit = {}, heading: @Composable (rows: @Composable () -> Unit) -> Unit) {
    val seen by host.mediaParts.seen.collectAsStateWithLifecycle()
    val key = remember(host) { ThreadKey(host.environmentId, host.threadId) }
    // As it was when the card opened, so that nothing moves in it when one turns out to be gone.
    val gone = remember(key) { host.lostHere() }
    val pictures = remember(seen, gone) { seen.filter { it.id !in gone } }
    if (pictures.isEmpty()) return empty(seen)
    // The preview opens a single image. Keep even similar shots independently reachable.
    val tiles = remember(key, pictures) {
        pictures.takeLast(5).asReversed().map { WallTile(listOf(WallPicture(key, it)), 0) }
    }
    val acts = remember(pictures) { NowActs(host, pictures, go) }
    heading {
        Strip(tiles, 84.dp, acts, Modifier.padding(horizontal = edge, vertical = 8.dp))
        ValueRow(many(R.plurals.thread_gallery_all, pictures.size), onClick = { go { host.openPictures() } })
    }
}

/** Whether it is on a web host that is not asked before a tap. */
internal fun ThreadHost.held(picture: SeenPicture): Boolean = picture.source is PictureSource.Web && strangerOf(picture.target(environmentId))?.let { it !in pictureHosts.shown.value } == true

private fun ThreadHost.lostHere(): Set<String> = PictureShelf.of(graph).known.value?.get(ThreadKey(environmentId, threadId))?.let { known -> known.lost.keys.filterTo(HashSet()) { known.isLost(it) } }.orEmpty()

internal fun ThreadHost.openPictures() = navigator.open(Route.Pictures(environmentId, threadId, shell?.title.orEmpty()))

/** Older turns may have pictures even before the first one has been loaded. */
internal fun ThreadHost.picturesAct(): Act {
    val gone = lostHere()
    val count = mediaParts.seen.value.count { it.id !in gone }
    return Act(say(dev.mako.vita.code.core.R.string.core_gallery), count.takeIf { it > 0 }?.toString(), Icons.Pictures) { openPictures() }
}

/** The header opens into recent pictures. The full gallery stays available for browsing older work. */
@Composable
internal fun HeaderGallery(host: ThreadHost, close: () -> Unit) {
    Column(Modifier.fillMaxWidth().padding(bottom = 8.dp)) {
        NowPictures(host, 16.dp, { open -> close(); open() }, empty = { missing ->
            if (missing.isEmpty()) {
                Text(say(R.string.thread_gallery_none), Vita.type.row, Modifier.padding(horizontal = 16.dp))
                Text(say(R.string.thread_gallery_none_detail), Vita.type.small,
                    Modifier.padding(horizontal = 16.dp, vertical = 6.dp), color = Vita.colors.muted)
            } else {
                Text(many(R.plurals.thread_gallery_lost, missing.size), Vita.type.row, Modifier.padding(horizontal = 16.dp))
            }
            val action = if (missing.isEmpty()) dev.mako.vita.code.core.R.string.core_gallery else R.string.thread_try_again
            ValueRow(say(action), onClick = {
                close()
                if (missing.isNotEmpty()) host.scope.launch(Dispatchers.IO) {
                    PictureShelf.of(host.graph).askAgain(host.session.source, missing.mapTo(HashSet()) { it.id })
                }
                host.openPictures()
            })
        }) { rows -> rows() }
    }
}
