package dev.mako.vita.code.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.drawWithCache
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.addOutline
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.toBitmap
import dev.mako.vita.code.ui.motion.Circle
import dev.mako.vita.code.ui.motion.Streams
import dev.mako.vita.code.ui.motion.drifts
import dev.mako.vita.code.ui.sign.AgentSign
import dev.mako.vita.code.ui.sign.Core
import dev.mako.vita.code.ui.sign.Face
import dev.mako.vita.code.ui.sign.Flowing
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.sign.MarkLine
import dev.mako.vita.code.ui.sign.PictureNote
import dev.mako.vita.code.ui.sign.belongsTo
import dev.mako.vita.code.ui.sign.Sign
import dev.mako.vita.code.ui.sign.Strands
import dev.mako.vita.code.ui.sign.TileProject
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.sign.WindowArt
import dev.mako.vita.code.ui.sign.WindowLook
import dev.mako.vita.code.ui.sign.WindowPose
import dev.mako.vita.code.ui.sign.courseOf
import dev.mako.vita.code.ui.sign.keptPicture
import dev.mako.vita.code.ui.sign.rememberCurrent
import dev.mako.vita.code.ui.sign.tile
import dev.mako.vita.code.ui.strand.asks
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.ThreadStatus
import kotlin.math.floor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * One tile stands for a project everywhere. It flies from a row into the head of a chat as a picture of what
 * it draws, so nothing in here may have a graphics layer of its own: that would be missing on the way.
 * TalkBack hears nothing from it, because whatever it shows is said by the words beside it.
 */

/** What a tile has to know about a thread. */
@Immutable
data class TileThread(val status: ThreadStatus?, /** The driver of its agent. */ val agent: String?, /** Tells it from its neighbors. */ val key: String = "")

/** What stands for a project where no thread is meant. */
@Composable
fun ProjectTile(environmentId: String, project: ProjectShell, size: Dp, modifier: Modifier = Modifier) =
    ThreadTile(remember(environmentId, project) { project.tile(environmentId) }, null, size, modifier)

/**
 * The tile in front of a thread, or of a [project] alone when [thread] is null: a round window into a stream in the colors
 * of the project, which moves as the thread does. [modifier] is on what travels to another page. [show] is what the
 * settings say, or another choice to look at. [on] is the one color behind it, if there is nothing else.
 */
@Composable
fun ThreadTile(project: TileProject?, thread: TileThread?, size: Dp, modifier: Modifier = Modifier, show: TileShow = LocalGraph.current.tiles.look.show, on: Color? = null) {
    val tiles = LocalGraph.current.tiles
    val sign = project?.let(tiles::sign)
    val going = if (thread == null) Going.Shown else if (show == TileShow.Sign) Going.Rests else Going.of(thread.status)
    // One that always rests has no part in what the others of its thread do.
    val key = if (show == TileShow.Sign) "" else thread?.key.orEmpty()
    if (thread != null && show == TileShow.State) return StateTile(sign, going, key, size, modifier, on)
    if (thread != null && show == TileShow.Agent) return AgentTile(sign, thread.agent, going, key, size, modifier, on)
    FaceTile(project?.let { tiles.face(it, show) } ?: if (show == TileShow.Emoji) Face.Glyph("💬") else null, size, modifier, going, key, sign, on)
}

/** What is seen of a project, and what is [going] on in the thread with this [key]. The stream has the colors of [sign], and without one it is gray. */
@Composable
fun FaceTile(face: Face?, size: Dp, modifier: Modifier = Modifier, going: Going = Going.Shown, key: String = "", sign: Sign? = null, on: Color? = null) = when (face) {
    null -> Window(sign, going, key, false, size, modifier, on)
    is Face.Wave -> Window(face.sign, going, key, false, size, modifier, on)
    is Face.Glyph -> Window(sign, going, key, true, size, modifier.clearAndSetSemantics { }, on) { side, _ -> Glyph(face.text, side) }
    is Face.Picture -> PictureTile(face, going, key, size, modifier, on)
}

/** A window reaches this much beyond the room of its tile. */
private const val Reach = 7f / 6f

/** In a smaller tile what stands in the middle stands alone, and is as large as the tile. */
private val Least = 24.dp

/**
 * The window itself. What stands in the [middle] is told how wide it may be. [full] says that there is something, so that
 * the stream runs round it instead of across. It moves for hours, so the tile has a layer of its own and the words of the
 * row are not drawn again with it.
 */
@Composable
private fun Window(sign: Sign?, going: Going, key: String, full: Boolean, size: Dp, modifier: Modifier, on: Color?, middle: @Composable (Dp, Flowing) -> Unit = { _, _ -> }) {
    val context = LocalContext.current
    val flowing = rememberCurrent(key, going)
    val alone = full && size < Least
    val side = if (size < Least) size else size * Reach
    val px = with(LocalDensity.current) { side.roundToPx() }.coerceAtLeast(1)
    val colors = Vita.colors
    val asks = Vita.asks
    val look = remember(sign, key, full, px, colors.dark, asks, colors.rose) { WindowLook(sign?.set, sign?.seed ?: courseOf(key), full, px, if (side < 26.dp) 5 else if (side < 32.dp) 7 else Strands, colors.dark, asks, colors.rose) }
    val still = if (going.flows || alone) null else remember(look, going) { WindowArt.of(context, look, going) }
    val moved = remember(flowing.current) { booleanArrayOf(false) }
    val room = with(LocalDensity.current) { size.roundToPx() }
    val corner = floor((room - px) / 2f)
    // The renderer needs half a pixel more for its soft edge.
    val round = remember(px, corner) { Circle(Offset(corner + px / 2f, corner + px / 2f), px / 2f + 0.5f) }
    if (going.flows) moved[0] = true
    Box(
        (if (moved[0]) Modifier.graphicsLayer() else Modifier).then(modifier).size(size).drifts(Streams, on ?: Color.Unspecified, 2 - corner.toInt(), round, mark = { flowing.current.frame }, runs = { !alone && flowing.seen && flowing.current.moves }, whole = { on != null && flowing.current.settled }) {
            if (alone) return@drifts
            val current = flowing.current
            if (flowing.seen) current.frame
            val x = floor((this.size.width - px) / 2)
            val y = floor((this.size.height - px) / 2)
            val picture = if (current.plain) still?.picture else null
            if (picture != null) drawImage(picture, Offset(x, y))
            else drawIntoCanvas { WindowArt.draw(it.nativeCanvas, context, look, current.pose, x + px / 2f, y + px / 2f) }
        },
        contentAlignment = Alignment.Center,
    ) { middle(if (alone) size else side * Core, flowing) }
}

/** An emoji, or a letter or two. */
@Composable
private fun Glyph(text: String, side: Dp) {
    val plain = text.firstOrNull()?.isLetterOrDigit() != false
    // Sized with the tile and not with the text setting, or a large font would spill out of it.
    val high = with(LocalDensity.current) { (side * if (!plain) 0.74f else if (text.length > 1) 0.6f else 0.74f).toSp() }
    BasicText(text, style = Vita.type.label.copy(fontSize = high, lineHeight = high * 1.2f, fontWeight = FontWeight(600), color = Vita.colors.ink, textAlign = TextAlign.Center), maxLines = 1, softWrap = false)
}

/** How long a tile whose picture was seen before waits for it, empty, before its stream stands in. */
private const val PictureLateMs = 1_200L

/** A picture in the middle, on a ground of its own when it could not be seen in the window. */
@Composable
private fun PictureTile(face: Face.Picture, going: Going, key: String, size: Dp, modifier: Modifier, on: Color?) {
    val graph = LocalGraph.current
    if (graph.assets.absent(face.ref)) return Window(face.until.sign, going, key, false, size, modifier, on)
    val tiles = graph.tiles
    val dark = Vita.colors.dark
    val scope = rememberCoroutineScope()
    val host = graph.environments.find(face.ref.environmentId)
    var note by remember(host, face.ref) { mutableStateOf(tiles.note(face.key)?.takeIf { it.belongsTo(host) }) }
    val held = tiles.held(face.key, host)
    // With its picture at hand it is whole at once, also where it is only on its way, such as into a menu.
    var shown by remember(host, face.ref) { mutableStateOf(note.let { it != null && (held != null || it.revision == graph.pictureAtHand(face.ref)) }) }
    var late by remember(host, face.ref) { mutableStateOf(note == null) }
    if (held != null) SideEffect { shown = true }
    else if (!shown) LaunchedEffect(host, face.ref) {
        graph.keptPicture(face)?.let { return@LaunchedEffect tiles.hold(face.key, it) }
        if (late) return@LaunchedEffect
        delay(PictureLateMs)
        late = true
    }
    val apart = shown && note?.vanishes(dark) == true
    Window(face.until.sign, going, key, if (shown) note?.blank != true else !late, size, modifier, on) { side, _ ->
        Box(Modifier.size(side).background(if (!apart) Color.Unspecified else Color(if (dark) PictureNote.LightGround else PictureNote.DarkGround), Squircle(side * Corner)), contentAlignment = Alignment.Center) {
            val wide = if (apart) side * 0.76f else side
            // The file is still looked at, for it may be another one next time.
            AssetImage(
                face.ref, null, Modifier.size(wide).cut(Squircle(wide * if (apart) 0.1f else Corner)) { shown }, ContentScale.Fit,
                // It comes together with the ground it lies on, or that would be an empty tile for a moment.
                atHand = held?.let { it.note.revision to it.image }, soft = false,
                onPicture = { revision, image ->
                    if (note?.revision == revision) shown = true
                    else scope.launch {
                        val seen = withContext(Dispatchers.Default) { PictureNote.of(revision, image.toBitmap()) }
                        tiles.keep(face.key, seen)
                        note = seen
                        shown = true
                    }
                },
            ) { if (!it) shown = false }
        }
    }
}

/** The corner of a picture, as a part of its size. */
private const val Corner = 0.26f

/** Clips while drawing, and draws nothing before it is [seen]. */
private fun Modifier.cut(shape: Shape, seen: () -> Boolean): Modifier = drawWithCache {
    val path = Path().apply { addOutline(shape.createOutline(size, layoutDirection, this@drawWithCache)) }
    onDrawWithContent { if (seen()) clipPath(path) { this@onDrawWithContent.drawContent() } }
}

/** A plain round ground of the size of a window, for what is no thread. */
@Composable
private fun Plain(size: Dp, modifier: Modifier, middle: @Composable (Dp) -> Unit) {
    val ground = Vita.colors.lifted
    val side = if (size < Least) size else size * Reach
    Box(modifier.size(size).clearAndSetSemantics { }.drawBehind { drawCircle(ground, side.toPx() / 2) }, contentAlignment = Alignment.Center) { middle(side * Core) }
}

/** An emoji, or a letter or two, for a group. */
@Composable
fun GlyphTile(text: String, size: Dp, modifier: Modifier = Modifier) = Plain(size, modifier) { Glyph(text, it) }

/** An icon, for what is no project. */
@Composable
fun IconTile(icon: String, size: Dp, modifier: Modifier = Modifier) = Plain(size, modifier) { Icon(icon, size = maxOf(it * 0.75f, 12.dp), color = Vita.colors.muted) }

/** Who works on a thread. */
@Composable
private fun AgentTile(sign: Sign?, agent: String?, going: Going, key: String, size: Dp, modifier: Modifier, on: Color?) = Window(sign, going, key, true, size, modifier, on) { side, _ ->
    val mark = AgentSign.of(agent)
    Icon(mark.path, size = side, color = mark.color(Vita.colors.dark) ?: Vita.colors.ink, stroke = MarkLine)
}

/** The signs of what goes on, on a field of 12 by 12. */
private object StateMarks {
    private val works = path("M2.500 6v0.010M6 6v0.010M9.500 6v0.010")
    private val asks = path("M2.500 3.700a3.600 3.600 0 1 1 7 1c0 2.300 -3.500 2.200 -3.500 4M6 11.400v0.010")
    private val failed = path("M2 2l8 8M10 2l-8 8")
    private val rests = path("M1 6.500l3.500 3.500L11 2.500")

    private fun path(words: String) = PathParser().parsePathString(words).toPath()

    fun DrawScope.marks(pose: WindowPose, ink: Color) = scale(size.width / 12f, pivot = Offset.Zero) {
        mark(works, pose.works, ink); mark(asks, pose.waits, ink); mark(failed, pose.failed, ink); mark(rests, pose.rests, ink)
    }

    // The old one is gone before the new one comes.
    private fun DrawScope.mark(path: Path, share: Float, ink: Color) {
        if (share > 0.5f) drawPath(path, ink, alpha = (share * 2f - 1f).coerceAtMost(1f), style = Mark)
    }

    private val Mark = Stroke(1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
}

/** What goes on in a thread, as a sign: three points, a question, a cross or a check. */
@Composable
private fun StateTile(sign: Sign?, going: Going, key: String, size: Dp, modifier: Modifier, on: Color?) = Window(sign, going, key, true, size, modifier.clearAndSetSemantics { }, on) { side, flowing ->
    val ink = Vita.colors.ink
    Spacer(Modifier.size(side * 0.62f).drawBehind {
        // The marks only move on the way from one state to the next.
        if (flowing.seen && !flowing.current.settled) flowing.current.frame
        with(StateMarks) { marks(flowing.current.pose, ink) }
    })
}
