package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * What the screen really shows of the message [mark] from Send until it rests, point by point. Where the rows stand can be right while one of
 * them is drawn over another. The bubble has to look in every picture as it does at rest, and nobody else's words may show at its height.
 */
internal class Drawn(private val phone: Phone, private val mark: String) {
    /** The bubble in one picture: its rows [from] to [until] are neither behind the header nor behind the box. [beside] are the words of others at its height that show. */
    private class Shot(val picture: Int, val wide: Int, val tall: Int, val top: Float, val from: Int, val until: Int, val points: IntArray, /** The page itself, which has another shade in each look. */ val ground: Int, val beside: List<String>)

    private val shots = ArrayList<Shot>()

    /** With VITA_DRAWN_SHEETS the first pictures of a flight that went wrong are kept in VITA_PICTURES, to look at. */
    private val film = if (System.getenv("VITA_DRAWN_SHEETS") != null) Film(phone, "wrong-$mark-${++films}-${android.os.Process.myPid()}-${System.nanoTime() % 1000}", columns = 9, scale = 0.32f, from = 0.3f, to = 0.92f) else null
    private val root = phone.activity.window.decorView
    private val dp = phone.activity.resources.displayMetrics.density

    private fun SemanticsNode.up(what: (SemanticsNode) -> Boolean) = generateSequence(this) { it.parent }.firstOrNull(what)
    private fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }

    /** What is on the screen there, as shades of grey. */
    private fun part(left: Int, top: Int, wide: Int, tall: Int): IntArray {
        val picture = Bitmap.createBitmap(wide, tall, Bitmap.Config.ARGB_8888)
        root.draw(Canvas(picture).apply { translate(-left.toFloat(), -top.toFloat()) })
        return IntArray(wide * tall).also { picture.getPixels(it, 0, wide, 0, 0, wide, tall); for (at in it.indices) it[at] = it[at] shr 8 and 255 }
    }

    fun look(picture: Int) {
        if (film != null && filmed++ < 36) film.shot("$picture")
        val nodes = phone.views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
        val bubble = nodes.filter { mark in it.says() }.mapNotNull { node -> node.up { it.config.getOrNull(SemanticsActions.OnLongClick) != null } }.lastOrNull { it.size.width < root.width * 0.9f } ?: return
        val list = bubble.up { it.config.getOrNull(SemanticsActions.ScrollBy) != null } ?: return
        val (left, top) = bubble.positionInRoot
        // The page fades out under the header. The box lies over the bottom, and above that it goes dark: over 26 dp, and over 66 dp for somebody who
        // was further up, which takes a moment to go (Modifier.dusk in FeedList.kt). Every message comes out of that.
        val first = list.positionInRoot.y + 16 * dp
        val last = list.positionInRoot.y + list.size.height - (DockOverlapDp + 66 + 2) * dp
        val from = (first - top).coerceAtLeast(0f).roundToInt()
        val until = (last - top).coerceAtMost(bubble.size.height.toFloat()).roundToInt()
        if (until - from < 8) return
        val x = left.roundToInt()
        val y = top.roundToInt()
        // With the line below it, that says when it was sent. Nodes are made anew whenever somebody asks for them, so they are known by their ids.
        val words = nodes.filter { it.says().isNotBlank() && it.up { up -> up.id == list.id } != null }
        val under = top + bubble.size.height
        val line = words.firstOrNull { it.positionInRoot.y in under - 1..under + 24 * dp && it.positionInRoot.x > root.width / 2 && it.positionInRoot.x + it.size.width > left }
        val end = if (line == null) under else line.positionInRoot.y + line.size.height
        val beside = words.filter { node ->
            val at = node.positionInRoot
            node.id != line?.id && node.up { it.id == bubble.id } == null && at.y + node.size.height > maxOf(top, first) + 4 && at.y < minOf(end, last) - 4 && node.size.width > 0
        }.filter { node ->
            // Whether they can be seen there, and not only stand there.
            val a = maxOf(node.positionInRoot.y, top, first).roundToInt()
            val b = minOf(node.positionInRoot.y + node.size.height, end, last).roundToInt()
            val l = node.positionInRoot.x.roundToInt().coerceIn(0, root.width - 1)
            val r = (node.positionInRoot.x + node.size.width).roundToInt().coerceIn(l + 1, root.width)
            if (b <= a) return@filter false
            val points = part(l, a, r - l, b - a)
            val ground = part(1, a, 1, 1)[0]
            points.indices.count { at -> val px = l + at % (r - l); (px < left - 2 || px > left + bubble.size.width + 2) && abs(points[at] - ground) > 24 } > 6
        }.map { it.says().take(24) }
        shots += Shot(picture, bubble.size.width, bubble.size.height, top, from, until, part(x, y + from, bubble.size.width, until - from), part(2, y + (from + until) / 2, 1, 1)[0], beside)
    }

    /** Everything that was wrong until now. */
    fun wrong(): List<String> {
        val rest = shots.lastOrNull { it.from == 0 && it.until == it.tall } ?: return emptyList()
        val out = ArrayList<String>()
        // So far in from its side the round corners take no more than this.
        val round = (7 * dp).roundToInt()
        val inset = (9 * dp).roundToInt()
        var half = 0
        var passing = 0
        for (shot in shots) {
            if (shot.wide != rest.wide || shot.tall != rest.tall) continue
            fun Shot.at(px: Int, py: Int) = points[(py - from) * wide + px]
            // It fades in as it comes out from behind the box. So much of it is there: both its sides show its color over some rows, which letters of another row do not.
            val rows = maxOf(shot.from, round)..minOf(shot.until, shot.tall - round) - 1
            if (rows.isEmpty()) continue
            fun there(py: Int, px: Int) = (shot.at(px, py) - shot.ground).toFloat() / (rest.at(px, py) - rest.ground).let { if (it == 0) 1 else it }
            val solid = rows.windowed(6).maxOfOrNull { some ->
                val sides = some.map { there(it, inset) to there(it, shot.wide - inset) }
                if (sides.all { (a, b) -> a < 1.15f && b < 1.15f && abs(a - b) < 0.15f }) sides.minOf { (a, b) -> minOf(a, b) } else 0f
            }?.coerceIn(0f, 1f) ?: continue
            val cut = rows.filter { abs(there(it, inset) - solid) > 0.25f || abs(there(it, shot.wide - inset) - solid) > 0.25f }
            // Not while it is see-through. Android draws that rightly on a phone, but in a test Compose cuts such a layer off where it was before it was moved
            // (GraphicsLayer.transformCanvas). One that stays see-through is told of below.
            if (solid > 0.86f && cut.size > 2) out += "picture ${shot.picture}: the bubble at ${shot.top.toInt()} is not whole, ${cut.size} of ${rows.count()} rows from ${cut.first()} on"
            // Behind the box it is not there yet, a picture or two later it is, and from then on wholly.
            half = if (solid in 0.15f..0.88f) half + 1 else 0
            if (half == 5) out += "picture ${shot.picture}: the bubble at ${shot.top.toInt()} is still see-through, ${(solid * 100).toInt()} of 100"
            // Words move by parts of a point, so they are compared by how much light there is in small squares.
            var most = 0f
            val side = 12
            for (by in shot.from / side + 1 until shot.until / side - 1) for (bx in 1 until shot.wide / side - 1) {
                var one = 0; var other = 0
                for (py in by * side until (by + 1) * side) for (px in bx * side until (bx + 1) * side) { one += shot.at(px, py); other += rest.at(px, py) }
                most = maxOf(most, abs((one.toFloat() / (side * side) - shot.ground) - (other.toFloat() / (side * side) - rest.ground) * solid))
            }
            if (solid > 0.9f && cut.size <= 2 && most > Foreign) out += "picture ${shot.picture}: other ink in the bubble at ${shot.top.toInt()}, by ${most.toInt()}"
            // Older rows can pass beside it on their way up: for a picture when somebody sends from further up just as the keyboard goes, and for a few when
            // a message that waited begins its turn while the one before still folds. It stands at its place at once then, and they glide to theirs.
            val older = solid > 0.15f && shot.beside.isNotEmpty() && shot.beside.all { Older.containsMatchIn(it) }
            passing = if (older) passing + 1 else 0
            if (solid > 0.15f && shot.beside.isNotEmpty() && (!older || passing > Passes)) out += "picture ${shot.picture}: ${shot.beside} at the height of the bubble, which is at ${shot.top.toInt()}"
            if (System.getenv("VITA_DRAWN") != null) println("DRAWN $mark ${shot.picture} top=${shot.top} from=${shot.from} until=${shot.until} of ${shot.tall} solid=$solid cut=${cut.size} most=$most beside=${shot.beside}")
        }
        if (out.isNotEmpty()) film?.save()
        return out
    }

    private var filmed = 0

    /** In how many pictures there was something of it to look at. A measure that sees nothing finds nothing wrong either. */
    val seen get() = shots.count { it.until - it.from > it.tall / 2 }

    private companion object { var films = 0; const val Foreign = 20f; /** So many pictures older rows need at most to be gone. */ const val Passes = 8; /** What was said before begins with a mark of its own, and below it stands when that was. */ val Older = Regex("^(?:q\\d+|a\\d+x\\d+|s\\d+|\\d+:\\d+)\\b") }
}
