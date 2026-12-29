package dev.mako.vita.code

import android.graphics.Bitmap
import android.provider.Settings
import android.view.View
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntSize
import dev.mako.vita.code.testing.StandInMac
import java.nio.ByteOrder
import java.nio.IntBuffer
import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime
import kotlin.math.abs
import kotlin.math.roundToInt
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/**
 * What the screen shows of a conversation while its turn ends. It is drawn as on a phone, by the renderer and not in software: rows that go
 * fade as pictures of themselves, and in software there is nothing of them.
 */
internal class Ending(private val phone: Phone, /** For somebody who is further up the page goes dark over a longer way. */ private val up: Boolean) {
    // At 11:15 the sent time and tool time can have identical bounds but a one-pixel difference
    // in the first digit. Right-aligned text rounds the remaining fractional space at the start.
    private data class Label(val text: String, val size: IntSize, val alignment: TextAlign)

    /** Only the green channel is compared. A frame needs one byte per sample, not four. */
    private class Words(val id: Int, val label: Label, val left: Int, val top: Int, val points: ByteArray) {
        val wide get() = label.size.width
        val tall get() = label.size.height
        operator fun get(i: Int) = points[i].toInt() and 255
    }
    private class Shot(val inked: Int, val words: List<Words>, val answer: Float?, /** How far below the answer the line with copy and the time is, and what is seen there. */ val tail: Pair<Float, Words>?, val row: Float?, /** Where the sent message is, in sight or not. */ val sent: Float?)

    private val shots = ArrayList<Shot>()
    private val root = phone.activity.window.decorView
    private val dp = phone.activity.resources.displayMetrics.density
    val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
    private val pixels = IntArray(root.width * root.height)
    // Only green on the opaque page is measured. With tightly packed RGBA on
    // little-endian hosts it is already in bits 8..15, even before conversion.
    private val packed = if (ByteOrder.nativeOrder() == ByteOrder.LITTLE_ENDIAN && picture.rowBytes == 4 * root.width) IntBuffer.wrap(pixels) else null
    private var scratch = ByteArray(0)
    private val lastInk = HashMap<Int, ByteArray>()
    private val layout = ArrayList<TextLayoutResult>(1)

    // Keep every sample and its position, but share the immutable pixels of still text.
    // Even when a line moves, its contents can be identical for all 120 frames.
    private fun sample(node: SemanticsNode, text: String, left: Int, top: Int): Words {
        val width = node.size.width
        val height = node.size.height
        val count = width * height
        if (scratch.size < count) scratch = ByteArray(count)
        val buffer = scratch
        val stride = picture.width
        var at = 0
        for (y in top until top + height) {
            val start = y * stride + left
            for (i in start until start + width) buffer[at++] = (pixels[i] ushr 8).toByte()
        }
        val samples = lastInk[node.id]?.takeIf { it.size == count && java.util.Arrays.equals(it, 0, count, buffer, 0, count) }
            ?: buffer.copyOf(count).also { lastInk[node.id] = it }
        layout.clear()
        node.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(layout)
        val alignment = layout.firstOrNull()?.layoutInput?.style?.textAlign ?: TextAlign.Unspecified
        return Words(node.id, Label(text, node.size, alignment), left, top, samples)
    }
    private var ground = 0
    private var high = 0
    private var upper = 0

    private fun SemanticsNode.up(what: (SemanticsNode) -> Boolean) = generateSequence(this) { it.parent }.firstOrNull(what)
    private fun SemanticsNode.says() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }

    /** [answer] is how the last answer begins. */
    fun look(answer: String) {
        paint(root, picture)
        val nodes = phone.views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
        val list = nodes.lastOrNull { it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.size.height > 500 } ?: return
        // Between the header, under which the page fades out, and the place above the box where it goes dark.
        val from = (list.positionInRoot.y + 18 * dp).roundToInt()
        val until = (list.positionInRoot.y + list.size.height - (if (up) 112 else 72) * dp).roundToInt()
        val wide = root.width
        upper = from
        high = list.size.height
        if (packed == null) picture.getPixels(pixels, wide * from, wide, 0, from, wide, until - from)
        else {
            packed.rewind()
            picture.copyPixelsToBuffer(packed)
        }
        ground = pixels[wide * from + 2] ushr 8 and 255
        val inked = (from until until).count { y ->
            var marks = 0
            for (at in y * wide until (y + 1) * wide) {
                if (abs((pixels[at] ushr 8 and 255) - ground) > 24 && ++marks == 4) break
            }
            marks == 4
        }
        val texts = nodes.filter { node -> node.says().isNotBlank() && node.up { it.id == list.id } != null }
        // Read the bounds in this frame, including the moving parent's offset.
        // positionInRoot can still cache the final position of a newly placed
        // timestamp and make us sample the reply's pixels in its place.
        val words = texts.mapNotNull { node ->
            val (x, y) = node.boundsInRoot.topLeft
            val left = x.roundToInt().coerceAtLeast(0); val top = y.roundToInt()
            if (top < from || top + node.size.height > until || left + node.size.width > wide || node.size.width < 8) return@mapNotNull null
            sample(node, node.says(), left, top)
        }
        val said = texts.lastOrNull { it.says().startsWith(answer) }
        val under = said?.let { it.positionInRoot.y + it.size.height }
        val tail = nodes.lastOrNull { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { name -> name == "Copy answer" } }?.let { node ->
            val (x, y) = node.boundsInRoot.topLeft; val at = y.roundToInt()
            if (under == null || at < from || at + node.size.height > until) null
            else (y - under) to sample(node, "Copy", x.roundToInt(), at)
        }
        shots += Shot(inked, words, said?.positionInRoot?.y?.takeIf { it < until }, tail, texts.lastOrNull { it.says().startsWith("Worked for") }?.positionInRoot?.y, texts.lastOrNull { it.says().startsWith("s1 ") }?.positionInRoot?.y)
    }

    /** What is wrong, one line for each kind. */
    fun wrong(checkMotion: Boolean): List<String> {
        val rest = shots.last()
        val out = ArrayList<String>()
        val least = minOf(shots.first().inked, rest.inked)
        val bare = shots.withIndex().filter { it.value.inked < least * 0.5f }
        if (bare.isNotEmpty()) out += "next to nothing on the page in ${bare.size} pictures (${bare.first().index} to ${bare.last().index}), ${bare.minOf { it.value.inked }} lines of $least"
        // Each text looks as at rest, more or less there, with nothing else in it.
        val over = ArrayList<Pair<Int, String>>()
        // A message, a call and a reply can show the same minute. For text present
        // at rest, compare the same node. A call folded away has its own clock in
        // the opening frame. Text that only existed mid-stream has no settled sample.
        val references = rest.words.groupBy { it.label }
        val before = shots.first().words.associateBy { it.id }
        shots.forEachIndexed { at, shot ->
            for (one in shot.words) {
                val candidates = references[one.label] ?: continue
                val still = candidates.firstOrNull { it.id == one.id }
                    ?: before[one.id]?.takeIf { it.label == one.label }
                    ?: candidates.minBy { abs(it.left - one.left) }
                // All of it is there and nothing else, point by point. That is most pictures, and measuring them again would find no difference.
                if (one.points.contentEquals(still.points)) continue
                val there = there(one, still)
                // What waits for its turn is not seen, and at its place there can still be what goes.
                if (there < Seen) continue
                var most = 0.0
                for (by in 0 until one.tall / Side) for (bx in 0 until one.wide / Side) {
                    var off = 0.0
                    for (y in by * Side until (by + 1) * Side) for (x in bx * Side until (bx + 1) * Side) { val i = y * one.wide + x; off += (one[i] - ground) - there * (still[i] - ground) }
                    most = maxOf(most, abs(off) / (Side * Side))
                }
                if (most > Foreign) over += at to "“${one.label.text.take(16)}” at ${one.top} by ${most.roundToInt()}"
            }
        }
        if (over.isNotEmpty()) out += "words over words in ${over.map { it.first }.distinct().size} pictures (${over.first().first} to ${over.last().first}): ${over.first().second}, ${over.maxBy { it.second.substringAfterLast(' ').toInt() }.second}"
        // A readable reply should travel with the fold. A snap can look correct at
        // either endpoint and still skip the entire transition between them.
        val start = shots.first().answer
        val end = rest.answer
        if (checkMotion && start != null && end != null && start - end > 24 * dp) {
            val middle = (start + end) / 2
            if (shots.none { it.answer != null && abs(it.answer - middle) < (start - end) / 4 }) {
                out += "the reply jumped from $start to $end"
            }
        }
        // The line under the answer, with copy and the time.
        val apart = shots.withIndex().filter { (_, shot) -> shot.tail != null && rest.tail != null && abs(shot.tail.first - rest.tail.first) > 12 && there(shot.tail.second, rest.tail.second) >= Seen }
        if (apart.isNotEmpty()) out += "the line under the answer stands away from it in ${apart.size} pictures, by ${apart.maxOf { abs(it.value.tail!!.first - rest.tail!!.first) }.toInt()}"
        // A sent message in sight goes up or stays. Out at the top it can be gone, and then it does not come back.
        if (shots.first().sent.let { it != null && it >= upper }) {
            val falls = shots.zipWithNext().withIndex().filter { (_, two) -> two.second.sent.let { it != null && (two.first.sent == null || it > two.first.sent!! + 2) } }
            if (falls.isNotEmpty()) out += "the sent message comes down or comes back in picture ${falls.first().index + 1}, from ${falls.first().value.first.sent?.toInt()} to ${falls.first().value.second.sent?.toInt()}"
        }
        // Against the row above it. That all of the page goes on to its end is another thing, and one in sight goes up by what the steps leave free.
        val way = shots.mapNotNull { shot -> if (shot.answer == null || shot.row == null) null else shot.answer - shot.row }
        val far = if (way.isEmpty()) 0f else way.zipWithNext { a, b -> abs(b - a) }.sum()
        val flies = way.zipWithNext { a, b -> abs(b - a) }.count { it > 2 }
        if (flies > 3 && far > high / 3) out += "the answer flies ${far.toInt()} px in $flies pictures, from ${way.first().toInt()} below the row before it to ${way.last().toInt()}"
        return out
    }

    /**
     * How much of [still] there is in [one], from none to all of it. What is there shows in all of its letters, so the faintest of them count: other
     * words at the same place can cover most of them, but not all. What slides over it hides whole lines of points, so each line is asked by
     * itself, and the middle one tells.
     */
    private fun there(one: Words, still: Words): Double {
        if (one.points.size != still.points.size) return 0.0
        val most = still.points.indices.maxOf { abs(still[it] - ground) }
        if (most < 24) return 0.0
        // Same per-line 10th percentile and median as before, without boxing every pixel,
        // grouping it into lists, and sorting copies of all of them for each frame.
        val points = DoubleArray(still.wide)
        val lines = DoubleArray(still.tall)
        var filled = 0
        for (row in 0 until still.tall) {
            var count = 0
            for (i in row * still.wide until (row + 1) * still.wide) {
                val contrast = still[i] - ground
                if (abs(contrast) > most * 0.6f) points[count++] = (one[i] - ground).toDouble() / contrast
            }
            if (count > 0) {
                points.sort(0, count)
                lines[filled++] = points[count / 10]
            }
        }
        lines.sort(0, filled)
        return lines[filled / 2].coerceIn(0.0, 1.0)
    }

    fun tells() = "inked ${shots.map { it.inked }.distinct().take(24)}, answer ${shots.map { it.answer?.toInt() }.distinct().take(24)}, row ${shots.map { it.row?.toInt() }.distinct().take(12)}"

    companion object {
        private const val Side = 12
        private const val Foreign = 16
        private const val Seen = 0.2

        private val render by lazy {
            System.setProperty("robolectric.pixelCopyRenderMode", "hardware")
            Class.forName("org.robolectric.shadows.HardwareRenderingScreenshot")
                .getDeclaredMethod("takeScreenshot", View::class.java, Bitmap::class.java).apply { isAccessible = true }
        }

        /** Puts what [view] shows into [into], as the renderer of a phone draws it. */
        fun paint(view: View, into: Bitmap) { render.invoke(null, view, into) }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class TurnEnds {
    /** What a turn says: [parts] with a step after each, [pace] pictures apart, and an answer of [long] sentences, [after] so many pictures of which it ends. Somebody may have gone [up]. */
    internal class Way(val name: String, val parts: Int = 5, val pace: Int = 0, val long: Int = 5, val after: Int = 1, val up: Int = 0, val keys: Boolean = true, /** The answer is told in one go with the end. */ val joined: Boolean = false, /** The time of day of the conversation, or else it is half an hour old. */ val clock: LocalTime? = null, /** Before this picture of the end the phone hangs, for longer than the end of a turn waits for the rows. */ val hangs: Int? = null) {
        /** What is told at once is there before the next picture, so that the end comes in the same picture every time, however busy this computer is. */
        val held = pace == 0 && (!joined || hangs != null)
    }

    internal fun ends(ways: List<Way>, still: Boolean = false) = StandInMac().use { mac ->
        if (still) Settings.Global.putFloat(RuntimeEnvironment.getApplication().contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 0f)
        val wrong = ArrayList<String>()
        withTestPhone {
            val host = join(mac)
            for ((round, way) in ways.withIndex()) {
                val ago = way.clock?.let { Duration.between(LocalDate.now().atTime(it).atZone(ZoneId.systemDefault()), ZonedDateTime.now()).toMillis() } ?: 1_800_000
                val talk = LongTalk(mac, turns = 4, window = 6, page = 1, ago = ago, id = "t$round") { 1 }
                opens(host, "a3x0", talk.id); if (way.keys) { keyboard(1_000); animate(400) }
                val eye = Still(this)
                sendsStill(eye, "s1", "ends-${way.name}-${if (still) "still-" else ""}sent"); eye.goes = { true }
                for (part in 0 until way.parts) { talk.writes("a4x$part " + "The list keeps its place while rows change. ".repeat(3)); eye.frames(way.pace); talk.runs("rg row$part"); eye.frames(way.pace) }
                val answer = "a4x${way.parts}"
                if (way.held) Thread.sleep(300)
                if (way.held) eye.until("the phone has what was said before") { "a4x0" in eye.now!!.marks }
                talk.writes("$answer " + "This is the answer and it stays. ".repeat(way.long))
                if (!way.joined) eye.until("the phone has it") { words().any { answer in it } || eye.now!!.marks.keys.any { it.startsWith("a4x0") || it == "s1" } }
                if (!way.joined) eye.frames(way.after)
                if (way.up > 0) { eye.led = true; scroll(-way.up.toFloat()); eye.frames(70); eye.led = false }
                val ending = Ending(this, way.up > 0)
                val sheet = System.getenv("VITA_PICTURES")?.let { Sheet(ending.picture, "ends-${way.name}${if (still) "-still" else ""}") }
                try {
                    ending.look(answer); sheet?.add("before")
                    eye.doing = way.name; talk.ends()
                    if (way.held) Thread.sleep(300)
                    repeat(120) { at -> if (at == way.hangs) Thread.sleep(1_100); eye.frame(); ending.look(answer); if (at < 80 && at % 2 == 0) sheet?.add("$at") }
                    sheet?.save()
                } finally {
                    ending.picture.recycle()
                    eye.close()
                }
                val found = ending.wrong(checkMotion = !still && way.pace > 0 && way.up == 0)
                println("ENDS ${way.name}${if (still) " still" else ""}: ${if (found.isEmpty()) "right" else found.joinToString("; ")} | ${ending.tells()}")
                found.forEach { wrong += "${way.name}: $it" }
                keyboard(0)
                back(0)
                animate(1_100)
            }
        }
        assertEquals("${wrong.size} wrong\n${wrong.joinToString("\n")}\n", 0, wrong.size)
    }

    /** Pictures side by side, drawn by the renderer. */
    private class Sheet(private val frame: Bitmap, private val name: String) {
        private val shots = ArrayList<Pair<String, Bitmap>>()
        fun add(label: String) {
            shots += label to Bitmap.createScaledBitmap(frame, (frame.width * 0.24f).toInt(), (frame.height * 0.24f).toInt(), true)
        }
        fun save() {
            val wide = shots[0].second.width + 6; val high = (shots[0].second.height * 0.62f).toInt() + 24
            val sheet = Bitmap.createBitmap(wide * 9, high * ((shots.size + 8) / 9), Bitmap.Config.ARGB_8888)
            val canvas = android.graphics.Canvas(sheet).apply { drawColor(0xFF000000.toInt()) }
            val ink = android.graphics.Paint().apply { color = 0xFFFFCC00.toInt(); textSize = 18f }
            shots.forEachIndexed { at, (label, one) ->
                val x = (at % 9) * wide; val y = (at / 9) * high
                canvas.drawText(label, x + 4f, y + 18f, ink)
                canvas.drawBitmap(one, android.graphics.Rect(0, 0, one.width, high - 24), android.graphics.Rect(x, y + 24, x + one.width, y + high), null)
            }
            java.io.File(System.getenv("VITA_PICTURES")!!, "$name.png").outputStream().use { sheet.compress(Bitmap.CompressFormat.PNG, 90, it) }
        }
    }
}

class TurnEndsBelowTest : TurnEnds() {
    @Test fun `an answer that came at once and is still below when the turn ends`() =
        ends(listOf(
            Way("fast-1"),
            Way("fast-8", after = 8),
            Way("fast-short", long = 1, clock = LocalTime.of(11, 15)),
            Way("fast-long", long = 40),
            Way("fast-tall", keys = false, parts = 9, clock = LocalTime.of(11, 16)),
        ))
}

class TurnEndsJoinedTest : TurnEnds() {
    @Test fun `an answer that arrives together with the end of its turn`() =
        ends(listOf(Way("joined", joined = true), Way("joined-short", long = 1, joined = true), Way("joined-long", long = 40, joined = true), Way("joined-one", parts = 1, joined = true), Way("joined-tall", parts = 9, keys = false, joined = true)))
}

class TurnEndsPeekingTest : TurnEnds() {
    @Test fun `an answer of which the beginning is in sight when the turn ends`() =
        ends(listOf(Way("peeks-14", after = 14), Way("peeks-20", after = 20), Way("peeks-26", after = 26), Way("peeks-34", after = 34), Way("peeks-45", after = 45), Way("near-2", parts = 2, long = 8), Way("near-2-later", parts = 2, long = 8, after = 14), Way("near-3", parts = 3, after = 10), Way("near-tall", parts = 6, keys = false), Way("near-tall-later", parts = 6, keys = false, after = 16)))
}

class TurnEndsFollowedTest : TurnEnds() {
    @Test fun `an answer whose end is followed when the turn ends`() =
        ends(listOf(Way("slow", pace = 30, after = 80), Way("slow-short", pace = 30, long = 1, after = 80), Way("slow-long", pace = 30, long = 40, after = 120), Way("one-step", parts = 1, pace = 30, after = 80), Way("rests", parts = 1, pace = 30, long = 1, after = 80), Way("rests-tall", parts = 2, pace = 30, after = 80, keys = false), Way("up", pace = 30, after = 80, up = 1_200), Way("up-little", pace = 30, after = 80, up = 420)))
}

/** The answer goes over the place of its time before that is there. Thin digits have so few points that its words cover most of them in one picture. */
class TurnEndsThinTimeTest : TurnEnds() {
    @Test fun `an answer that crosses the place of a time with thin digits`() =
        ends(listOf(LocalTime.of(11, 53), LocalTime.of(11, 11)).map { Way("rests-tall-${it.hour}-${it.minute}", parts = 2, pace = 30, after = 80, keys = false, clock = it) })
}

class TurnEndsStillTest : TurnEnds() {
    @Test fun `without animations`() = ends(listOf(Way("fast-1"), Way("peeks-20", after = 20), Way("slow", pace = 30, after = 80)), still = true)
}

/** The rows have to be known as movable in the picture before the lines change. A phone that hangs can bring both in one, and a sent message then came in from the lower edge. */
class TurnEndsHangingTest : TurnEnds() {
    @Test fun `the phone hangs in any picture of the end of a turn`() =
        ends((0..5).map { Way("hangs-$it", parts = 6, keys = false, hangs = it) })
}

class TurnEndsHangingJoinedTest : TurnEnds() {
    @Test fun `the phone hangs while the last words arrive with the end of their turn`() =
        ends((0..5).map { Way("hangs-joined-$it", parts = 6, keys = false, joined = true, hangs = it) })
}

/** An answer of which nothing can be read yet stands at its place at once, like one that is still below. */
class TurnEndsAtTheEdgeTest : TurnEnds() {
    @Test fun `an answer that has only just come in at the lower edge when the turn ends`() =
        ends((6..9).map { Way("edge-$it", parts = 2, long = 8, after = it) })
}
