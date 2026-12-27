package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.SystemClock
import android.view.Choreographer
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// A sent message goes to its place in one movement and never past it. Each scene has a class, because Compose draws once per process.

/** Looks at the bubble that says [mark] in every picture, at the moment in which Android measures and draws. */
private class Bubble(private val phone: Phone, private val mark: String) {
    /** [top] is where the bubble is put, on its way or in its row, [list] where the conversation begins, below the header, and [box] where the message box does. [drawn] is what the screen really shows in the color of a bubble, [grey] the color in its middle. */
    class Look(val at: Long, val top: Float, val tall: Int, val list: Float, val box: Float, val drawn: List<IntRange>, val grey: Int) {
        /** It fades in as it comes out from behind the box, which has a grey of its own. */
        val shows get() = grey > 26 && grey !in 38..40
        /** Bubbles of its size. The round corners and the lighter upper end are not counted, taller ones that the header cuts off are others, and in the box there are buttons of that color. */
        val alike get() = drawn.filter { it.last - it.first in tall - 36..tall - 20 && it.first > list + 45 && it.last < box }
    }

    val looks = ArrayList<Look>()
    private val root = phone.activity.window.decorView
    private val strip = Bitmap.createBitmap(1, root.height, Bitmap.Config.ARGB_8888)

    private fun SemanticsNode.up(what: (SemanticsNode) -> Boolean) = generateSequence(this) { it.parent }.firstOrNull(what)

    /** One column of the screen. */
    private val leftStrip = IntArray(strip.height)
    private val rightStrip = IntArray(strip.height)

    private fun column(x: Float, out: IntArray): IntArray {
        strip.eraseColor(0)
        root.draw(Canvas(strip).apply { translate(-x, 0f) })
        strip.getPixels(out, 0, 1, 0, 0, 1, strip.height)
        for (i in out.indices) out[i] = out[i] ushr 16 and 255
        return out
    }

    /** Where both ends of a bubble are, just inside of them, where no words are. */
    private fun stretches(one: IntArray, other: IntArray): List<IntRange> = buildList {
        var from = -1
        for (y in 0..one.size) if (y < one.size && one[y] in 45..72 && other[y] in 45..72) { if (from < 0) from = y } else if (from >= 0) { add(from until y); from = -1 }
    }

    private val eye = object : Runnable {
        override fun run() {
            phone.views().forEach { it.measureAndLayoutForTest() }
            // The list of threads can lie behind and have the same words, in rows as wide as the screen.
            val bubble = phone.views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
                .filter { node -> node.layoutInfo.isPlaced && node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { mark in it.text } }
                .mapNotNull { node -> node.up { it.config.getOrNull(SemanticsActions.OnLongClick) != null } }.lastOrNull { it.size.width < root.width * 0.8f }
            val list = bubble?.up { it.config.getOrNull(SemanticsActions.ScrollBy) != null }
            if (bubble != null && list != null) {
                val inside = 9 * phone.activity.resources.displayMetrics.density
                val (left, top) = bubble.positionInRoot
                val column = column(left + bubble.size.width - inside, rightStrip)
                looks += Look(SystemClock.uptimeMillis(), top, bubble.size.height, list.positionInRoot.y, list.positionInRoot.y + list.size.height - 44 * phone.activity.resources.displayMetrics.density, stretches(column, column(left + inside, leftStrip)), column[(top + bubble.size.height / 2).toInt().coerceIn(column.indices)])
            }
            again()
        }

        // The stage of a picture in which Android measures and draws, which apps can't ask for.
        fun again() { Choreographer::class.java.getMethod("postCallback", Int::class.java, Runnable::class.java, Any::class.java).invoke(Choreographer.getInstance(), 3, this, null) }
    }

    init { eye.again() }

    fun close() { Choreographer::class.java.getMethod("removeCallbacks", Int::class.java, Runnable::class.java, Any::class.java).invoke(Choreographer.getInstance(), 3, eye, null) }
}

/** VITA_SEED lets the keyboard close at other moments. */
private val later = ((System.getenv("VITA_SEED")?.toInt() ?: 1) - 1) % 20

/** What the keyboard does after Send, and [after] how many pictures it begins to close. */
internal enum class Keyboard(val after: Int?) { Stays(null), Closes(6 + later), ClosesLate(26 + later) }

/** Sends what is in the box and tells everything that is wrong with the way of its bubble. */
private fun Phone.sends(name: String, mark: String, keys: Keyboard): List<String> {
    val bubble = Bubble(this, mark)
    val sent = SystemClock.uptimeMillis()
    sendNow()
    repeat(180) { at ->
        // Android takes a quarter of a second for it.
        keys.after?.let { from -> if (at in from..from + 31) keyboard(1_000 - 1_000 * (at - from + 1) / 32) }
        frame()
    }
    bubble.close()
    val looks = bubble.looks.dropWhile { !it.shows }
    if (looks.isEmpty()) return listOf("$name: never seen")
    val rest = looks.last()
    val still = looks[looks.indexOfLast { abs(it.top - rest.top) > 2f } + 1].at
    val wrong = buildList {
        var least = looks.first().top
        val back = looks.maxOf { look -> least = minOf(least, look.top); look.top - least }
        if (back > 2f) add("it turns back by ${back.toInt()} px")
        looks.maxOf { it.list - it.top }.let { if (it > 0f) add("it is ${it.toInt()} px behind the header") }
        looks.firstOrNull { it.alike.size > 1 }?.let { add("it is drawn twice, at ${it.alike}") }
        looks.firstOrNull { look -> look.alike.any { it.first - look.top !in -2f..26f } }?.let { add("it is drawn at ${it.alike} and not at ${it.top}") }
        if (rest.alike.size != 1) add("it is not drawn where it rests, at ${rest.top}, but ${rest.drawn}")
        if (still - bubble.looks.first().at > 600) add("it rests only after ${still - bubble.looks.first().at} ms")
    }
    println("\nBUBBLE $name: from ${looks.first().top.toInt()} to ${rest.top.toInt()}, rests ${still - bubble.looks.first().at} ms after it set out and ${still - sent} ms after Send, $wrong, ${looks.map { it.top.toInt() }.distinct()}")
    return wrong.map { "$name: $it, ${looks.map { look -> look.top.toInt() }.distinct()}" }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class BubbleScene {
    private fun scene(block: Phone.(StandInMac, (String) -> Unit) -> Unit) = StandInMac().use { mac ->
        val wrong = ArrayList<String>()
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            block(mac) { wrong += it }
            end()
        }
        assertEquals(wrong.joinToString("\n", postfix = "\n"), 0, wrong.size)
    }

    /** Every way the keyboard can go, with one line and with six. */
    private fun ways(each: (name: String, mark: String, text: String, keys: Keyboard) -> Unit) {
        var n = 0
        for (keys in Keyboard.entries) for (lines in listOf(1, 6)) {
            n++
            each("$lines ${if (lines == 1) "line" else "lines"}, keyboard $keys", "m$n ", "m$n goes up in one movement" + (2..lines).joinToString("") { "\nLine $it of it" }, keys)
        }
    }

    internal fun new(away: Boolean) = scene { mac, tell ->
        Talk(mac, "t").apply { turn("What is slow here?", "The list."); tell() }
        // An answer that comes while the keyboard still closes has no room yet, but will have. Where the keyboard stays, it would rightly take the page along.
        var answers = false
        mac.answers["orchestration.launchThread"] = { asked ->
            val first = asked["initialMessage"].obj()!!
            Talk(mac, asked["threadId"].str()!!, "One movement").apply { starts(); said(first["text"].str()!!, first["messageId"].str()!!); if (answers) { answers("Done."); ends() }; tell() }
            json("{}")
        }
        val host = join(mac); until("Home") { sees("Smooth chats list") }; turn(800)
        if (away) { mac.away = true; until("the line is gone") { host.link.value != Link.Online }; turn(400) }
        ways { name, mark, text, keys ->
            answers = keys != Keyboard.Stays
            writeNew(text)
            sends("new thread, computer ${if (away) "away" else "there"}, $name", mark, keys).forEach(tell)
            keyboard(0)
            animate(200)
            back(0)
            animate(1_200)
        }
    }

    internal fun chat(what: String, turns: Int, works: Boolean = false) = scene { mac, tell ->
        val host = join(mac)
        ways { name, mark, text, keys ->
            val talk = Talk(mac, mark.trim()).apply {
                // Two lines, so that no other bubble is as tall as the one that is sent.
                repeat(turns) { turn("Question ${it + 1} about the list, and about what has to be done so that it is never slow again", "Answer ${it + 1}. " + "The list keeps its place while rows above it change their height. ".repeat(6)) }
                if (works) { starts(); said("Go on with the list, and then with everything that has to be done after it"); answers("I look at the list first."); ran("rg stutter", "running") }
                tell()
            }
            until("Home") { sees("Smooth chats list") }
            animate(600)
            follow("vitacode://threads/${host.id}/${talk.id}"); until("the chat") { sees(if (works) "I look at the list first." else "Answer $turns.") }
            animate(1_200)
            keyboard(1_000)
            animate(500)
            type(text)
            animate(400)
            sends("$what, $name", mark, keys).forEach(tell)
            keyboard(0)
            animate(200)
            back(0)
            animate(1_200)
        }
    }
}

class BubbleAwayTest : BubbleScene() { @Test fun `in a new thread while the computer is away`() = new(away = true) }
class BubbleNewTest : BubbleScene() { @Test fun `in a new thread`() = new(away = false) }
class BubbleShortTest : BubbleScene() { @Test fun `in a short chat`() = chat("short chat", 1) }
class BubbleLongTest : BubbleScene() { @Test fun `in a long chat`() = chat("long chat", 30) }
class BubbleWorkTest : BubbleScene() { @Test fun `while the agent works`() = chat("agent works", 6, works = true) }
