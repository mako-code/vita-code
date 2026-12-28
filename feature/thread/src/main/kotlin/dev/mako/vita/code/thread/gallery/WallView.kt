package dev.mako.vita.code.thread

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.timePattern
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.PictureFrom
import dev.mako.vita.code.ui.PictureGround
import dev.mako.vita.code.ui.PictureMemory
import dev.mako.vita.code.ui.Shapes
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.edgeFade
import dev.mako.vita.code.ui.learn
import dev.mako.vita.code.ui.loadFrom
import dev.mako.vita.code.ui.menu.Origin
import dev.mako.vita.code.ui.menu.menuOrigin
import dev.mako.vita.code.ui.menu.rememberOrigin
import dev.mako.vita.code.ui.theme.OnPicture
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.touchRow
import dev.mako.vita.protocol.WallShapes
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** What a touch on the wall does. */
@Stable
internal interface WallActs {
    fun host(picture: WallPicture): ThreadHost?
    fun open(picture: WallPicture, origin: Rect)
    fun menu(picture: WallPicture, origin: Origin)
}

internal val WallSide = 12.dp
internal val WallGap = 6.dp

internal fun clockTime(at: Long): String = DateTimeFormatter.ofPattern(timePattern("jmm"), Locale.getDefault()).withZone(ZoneId.systemDefault()).format(Instant.ofEpochMilli(at))

/** One line of pictures, all equally tall. */
@Composable
internal fun WallRow(row: WallItem.Row, acts: WallActs, onSeen: (WallTile) -> Unit) {
    SideEffect { row.tiles.forEach(onSeen) }
    val density = LocalDensity.current
    Row(Modifier.fillMaxWidth().padding(start = WallSide, end = WallSide, bottom = if (row.last) 0.dp else WallGap), horizontalArrangement = Arrangement.spacedBy(WallGap)) {
        for (tile in row.tiles) key(tile.top.id) {
            val place = with(density) { Modifier.width(tile.width.toDp()).height(row.height.toDp()) }
            if (tile.pile.size == 1) Tile(tile, acts, place) else Pile(tile, acts, place)
        }
    }
}

/** Pictures that look alike lie on each other, with their number above them. */
@Composable
private fun Pile(tile: WallTile, acts: WallActs, modifier: Modifier) {
    val colors = Vita.colors
    Column(modifier) {
        Text("${tile.pile.size}", Vita.type.small.copy(fontFeatureSettings = "tnum"), Modifier.align(Alignment.End).padding(end = 4.dp, bottom = 2.dp).clearAndSetSemantics { }, color = colors.muted, maxLines = 1)
        Tile(
            tile, acts,
            Modifier.fillMaxWidth().weight(1f).drawBehind {
                val step = 4.dp.toPx()
                val round = CornerRadius(12.dp.toPx())
                drawRoundRect(colors.raised, Offset(step * 3, 0f), Size(size.width - step * 6, step * 4), round)
                drawRoundRect(colors.lifted, Offset(step * 1.5f, step), Size(size.width - step * 3, step * 4), round)
            }.padding(top = 8.dp),
        )
    }
}

private enum class Shown { Coming, There, Away, Gone }

@Composable
internal fun Tile(tile: WallTile, acts: WallActs?, modifier: Modifier, small: Boolean = false) {
    val shape = if (small) Shapes.mark else Shapes.image
    val top = tile.top
    val picture = top.picture
    val context = LocalContext.current
    val colors = Vita.colors
    val graph = LocalGraph.current
    val scope = rememberCoroutineScope()
    val host = remember(acts, top.thread) { acts?.host(top) }
    // A card on Home has no host, and its pictures come back with the computer all the same.
    val connection = remember(graph, top.thread) { graph.environments.find(top.thread.environmentId) }
    val copy = remember(graph, host, top.thread, top.id) { PictureCopy(graph, top.thread, picture) }
    if (!copy.available()) {
        Box(modifier.clip(shape).background(colors.raised), contentAlignment = Alignment.Center) {
            if (!small) Text(say(R.string.thread_image_unavailable), Vita.type.small)
        }
        return
    }
    val memory = PictureMemory.of(context)
    var seen by remember(copy) { mutableStateOf(Shown.Coming) }
    var tries by remember(copy) { mutableIntStateOf(0) }
    val without = remember(copy, tries) { connection?.link?.value != Link.Online }
    var mended by remember(copy) { mutableStateOf(false) }
    fun again() { seen = Shown.Coming; tries++ }
    val from = if (host == null) null else host.heldFrom(copy.target)
    val bounds = remember { arrayOf(Rect.Zero) }
    val origin = rememberOrigin(16.dp, 0.dp)
    if (connection != null && seen == Shown.Away) {
        // Once, when the computer comes back. One that is there and still gives nothing is asked again by a touch.
        LaunchedEffect(connection, tries) {
            connection.returned(without)
            again()
        }
    }
    val cut = picture.size?.let { it.width.toFloat() / it.height < WallShapes.start } == true
    val name = if (tile.pile.size > 1) many(R.plurals.thread_gallery_alike, tile.pile.size) else if (picture.film) say(R.string.thread_video, picture.name) else picture.name.ifEmpty { say(R.string.thread_image) }
    val time = remember(picture.at) { clockTime(picture.at) }
    val spoken = listOfNotNull(name, picture.label, picture.said, time).joinToString(", ")
    Box(
        modifier.menuOrigin(origin).clip(shape).background(colors.raised).onGloballyPositioned { bounds[0] = it.boundsInRoot() }.then(
            if (acts == null) Modifier else Modifier.semantics { contentDescription = spoken }.touchRow(label = from?.let(::loadFrom) ?: say(if (seen == Shown.Away || seen == Shown.Gone) R.string.thread_try_again else R.string.thread_view), inset = 0.dp, covered = true, onLongPress = { acts.menu(top, origin) }) {
                when {
                    from != null -> host?.pictureHosts?.show(from)
                    seen == Shown.Away -> again()
                    seen == Shown.Gone -> scope.launch {
                        copy.read?.let { PictureShelf.of(graph).askAgain(it, setOf(picture.id)) }
                        again()
                    }
                    else -> acts.open(top, bounds[0])
                }
            },
        ),
        contentAlignment = Alignment.Center,
    ) {
        val look = remember(copy, seen) { memory.look(copy.name) }
        when {
            from != null -> PictureFrom(from, Modifier.fillMaxSize())
            seen == Shown.Gone || seen == Shown.Away -> Box(Modifier.fillMaxSize().background(colors.raised), contentAlignment = Alignment.Center) {
                // A remembered blur alone looks like a download that never finishes. Offer a
                // retry even in the header strip, but not on the non-interactive Home card.
                if (acts != null && (seen == Shown.Gone || connection?.link?.value == Link.Online)) {
                    Column(Modifier.padding(8.dp).clearAndSetSemantics { }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Refresh, size = 20.dp, color = colors.muted)
                        if (!small) Text(say(R.string.thread_try_again), Vita.type.small.copy(textAlign = TextAlign.Center), color = colors.ink, maxLines = 3)
                    }
                } else if (look != null) PictureGround(look, shape)
            }
            else -> {
                // It stays until the picture lies over it, or the place would go dark for a moment.
                var covered by remember(copy) { mutableStateOf(false) }
                LaunchedEffect(seen) { if (seen == Shown.There) { delay(220); covered = true } }
                if (!covered) PictureGround(look, shape)
                if (seen != Shown.Away) key(tries) {
                    PictureImage(
                        remember(copy) { copy.request(context, graph) }, null, Modifier.fillMaxSize().then(if (cut && !small) Modifier.edgeFade(colors.ground, bottom = 36.dp) else Modifier),
                        alignment = if (cut || tile.pile.size > 1) Alignment.TopCenter else Alignment.Center, contentScale = TileScale,
                        onSuccess = { result ->
                            seen = Shown.There
                            // A hit on an older disk or memory copy bypasses thumbnail creation.
                            if (picture.size == null && memory.look(copy.name) == null) {
                                val image = result.result.image
                                memory.learn(copy.name, image, IntSize(image.width, image.height))
                            }
                        },
                        onError = {
                            val read = copy.read
                            if (it.result.throwable is PictureGone) seen = Shown.Gone
                            else if (mended || read == null) seen = Shown.Away
                            else scope.launch {
                                // There is a copy, so it is the copy that can't be read. Another try would only read it again.
                                if (graph.environments.pictures.dropCopy(read, copy.file)) { mended = true; again() } else seen = Shown.Away
                            }
                        },
                    )
                }
                if (picture.film) Box(Modifier.size(40.dp).background(OnPicture.veil, CircleShape), contentAlignment = Alignment.Center) { Icon(MediaIcons.Play, size = 18.dp, color = OnPicture.ink, stroke = 2.4f) }
                // One that ends in the color of the page gets an edge, any other needs none.
                val ground = colors.ground.toArgb()
                if (seen == Shown.There && remember(look, ground) { look?.melts(ground) == true }) Box(Modifier.fillMaxSize().border(0.75.dp, colors.ink.copy(alpha = 0.18f), shape))
            }
        }
    }
}
