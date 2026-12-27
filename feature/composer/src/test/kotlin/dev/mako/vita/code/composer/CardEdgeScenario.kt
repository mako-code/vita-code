package dev.mako.vita.code.composer

import android.graphics.Bitmap
import android.graphics.Canvas
import android.view.MotionEvent
import dev.mako.vita.code.data.ThreadKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** One line of a card in one picture, in dp: how wide the card is there, and how far the white bar on it ends before its left and its right edge. */
private class Line(val wide: Float, val left: Float?, val right: Float?) {
    override fun toString() = "${wide.toInt()}: ${left?.toInt()}..${right?.toInt()}"
}

/** A card grows out of what was touched, and the white bar on it is never cut off at its edge. */
internal abstract class CardEdgeTest(look: String) : GapTest(look) {
    private fun line(y: Float): Line? = with(stage) {
        val root = window()
        val dp = root.resources.displayMetrics.density
        val seen = Bitmap.createBitmap(root.width, 1, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it).apply { translate(0f, -y) }) }
        val light = IntArray(seen.width) { seen.getPixel(it, 0) shr 8 and 0xFF }
        // The page behind it is darker than any card, and no letter on it is as wide as this.
        fun edge(from: IntProgression): Int? = from.firstOrNull { at -> (0 until (6 * dp).toInt()).all { light.getOrElse(at + it * from.step) { 0 } >= Card } }
        val left = edge(light.indices) ?: return null
        val right = edge(light.indices.reversed()) ?: return null
        if (right - left < 12 * dp) return null
        // The bar is a flat stretch that is lighter than the card, and longer than a stroke of a letter.
        fun bar(from: IntProgression): Int? = from.firstOrNull { at -> (0 until (5 * dp).toInt()).all { light.getOrElse(at + it * from.step) { 0 } >= Card + 30 } }
        return Line((right - left) / dp, bar(left..right)?.let { (it - left) / dp }, bar(right downTo left)?.let { (right - it) / dp })
    }

    /** Looks at the line at [y] in every picture of what [act] begins. */
    fun watch(name: String, y: Float, share: Float = 0.5f, act: () -> Unit) {
        val all = ArrayList<Line?>()
        strip(name, count = 40, during = { if (it > 0) all += line(y) }, all = true, size = 0.5f, share = share) { act() }
        val seen = all.filterNotNull()
        println("$name: $seen")
        assertTrue("$name: the bar is there in the end, $seen", seen.last().right != null)
        val cut = seen.filter { it.right != null && (it.right < 7f || it.left!! < 7f) }
        assertEquals("$name: the bar touches the edge of the card, $seen", emptyList<Line>(), cut)
        // An empty card is no answer either.
        val whole = seen.last().wide
        assertTrue("$name: it stands there empty for too long, $seen", seen.count { it.right == null && it.wide > whole * 0.8f } <= 3)
    }

    fun edges(name: String) = with(stage) {
        chat(); drafted("Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller | Novak]."); turn(600)
        val row = place("CSV").center.y; pressBack(); assertFalse(sees("Something else"))
        watch("$name-gap", row) { touched("Which format? CSV") }
        // From one question to the other its rows come in from the side.
        turn(500); tap("JSON"); until("the next") { sees("2 of 2") }; turn(900); val json = row + 48 * window().resources.displayMetrics.density
        watch("$name-back", json) { touched("Back") }; assertTrue(sees("1 of 2"))
        // Whatever else stands above the box and has the bar on it. The first glance is for where it will be, on a line between two rows of the page behind it.
        pressBack(); draft().clear(); turn(700)
        touched("Model:"); turn(1_200); val tile = place("All models").bottom + 31 * window().resources.displayMetrics.density; pressBack(); turn(600)
        watch("$name-model", tile, share = 0.75f) { touched("Model:") }
        pressBack(); turn(600)
    }

    private companion object { const val Card = 0x23 }
}

internal class CardEdgePlainTest : CardEdgeTest("") {
    @Test fun `the white bar keeps its distance while a card grows`() = edges("edge")
}

internal class CardEdgeRtlTest : CardEdgeTest("rtl") {
    @Test fun `and from right to left`() = edges("edge-rtl")
}

/** On a narrow phone the model gives up the word for its effort when Undo and Write again come. */
internal class ChipGivesWayTest : GapTest("+w360dp-h740dp") {
    @Test
    fun `the model's button gives way while the two come`() = with(stage) {
        chat(); draft().clear(); turn(700)
        smart.draftReply(reply, ThreadKey(host.id, "t")); turn(300)
        val dp = window().resources.displayMetrics.density
        /** How far the button's ground goes to the right, in dp from its left edge, whatever it says it measures. */
        fun reach(): Float {
            val chip = place("Model:")
            val y = chip.center.y - 14 * dp
            val seen = Bitmap.createBitmap(window().width, 1, Bitmap.Config.ARGB_8888).also { window().draw(Canvas(it).apply { translate(0f, -y) }) }
            val from = (chip.left + 24 * dp).toInt()
            val ground = seen.getPixel(from, 0)
            return ((from until seen.width).first { seen.getPixel(it, 0) != ground } - chip.left) / dp
        }
        val whole = reach()
        val wide = ArrayList<Float>()
        val apart = ArrayList<Float?>()
        smart.finishes(reply, "Go with CSV, and keep every nested field. Then send it to them.")
        strip("chip-gives-way", count = 90, all = true, size = 0.5f, share = 0.24f, during = {
            wide += reach()
            apart += if (canTap("Write again")) (place("Write again").left - place("Model:").left) / dp - wide.last() else null
        }) { }
        println("chip ${wide.map { it.toInt() }}\napart ${apart.map { it?.toInt() }}")
        assertTrue("they are there", canTap("Undo") && canTap("Write again")); assertTrue("it is narrower: $whole, $wide", wide.last() < whole - 12)
        assertEquals("it leaps: $wide", emptyList<Float>(), wide.zipWithNext { a, b -> kotlin.math.abs(a - b) }.filter { it > 13f })
        // By the time the two can be seen the button has left their place. Each has some room around its sign.
        assertTrue("$apart", apart.filterNotNull().drop(6).all { it >= -8f })
        assertTrue("it does not wait for them: $apart", apart.filterNotNull().drop(12).all { it >= 0f })
        // And back again, when the way back is gone.
        wide.clear(); strip("chip-comes-back", count = 40, all = true, size = 0.5f, share = 0.24f, during = { wide += reach() }) { draft().insert("Thanks.") }
        assertEquals("$wide", whole, wide.last(), 1f); assertEquals("it leaps: $wide", emptyList<Float>(), wide.zipWithNext { a, b -> kotlin.math.abs(a - b) }.filter { it > 13f })
    }
}

/** The words of a draft form in front of the user. The box makes room as they do, so none of them is cut off at its edge. */
internal class WordsFormTest : GapTest() {
    @Test
    fun `no line is cut off while the words form`() = with(stage) {
        chat(); draft().clear(); turn(700)
        smart.draftReply(reply, ThreadKey(host.id, "t")); turn(400)
        smart.finishes(reply, "Go with CSV, and keep every nested field. Then send it to them and show me the file it writes.\n\nAfter that go on with the import.")
        val dp = window().resources.displayMetrics.density
        val tall = ArrayList<Float>()
        // How light it is a little above the first line, in every picture in which there are words. That is the ground of the box, and the page is darker.
        val above = ArrayList<Int>()
        strip("words-form", count = 80, all = true, size = 0.5f, share = 0.24f, during = {
            if ("Go with" in draft().string) {
                val field = place("Go with"); tall += field.height / dp
                val seen = Bitmap.createBitmap((30 * dp).toInt(), 1, Bitmap.Config.ARGB_8888).also { window().draw(Canvas(it).apply { translate(-field.center.x, 10 * dp - field.top) }) }
                above += (0 until seen.width).minOf { seen.getPixel(it, 0) shr 8 and 0xFF }
            }
        }) { }
        assertTrue("it grows: $tall", tall.last() > tall.first() + 30)
        assertEquals("the box ends below the first line: $above, $tall", emptyList<Int>(), above.filter { it < 0x1E })
    }
}

/** The keyboard belongs to whoever had it before the card came. */
internal class GapKeyboardTest : GapTest() {
    @Test
    fun `it goes back to how it was`() = with(stage) {
        chat(); val card = { sees("Your answer") || sees("Something else") }
        fun asks(raw: String) { keyboard(false); closeKeyboard(); drafted(raw); assertTrue(card()); assertFalse(asksForKeyboard) }
        // Nobody was writing. The card brought it, and takes it along.
        asks("Send it to [which customer?] now."); type("Novak", into = "Your answer"); keyboard(true); assertTrue(asksForKeyboard)
        tap("Done"); until("it goes") { !card() }; turn(500); assertEquals("Send it to Novak now.", draft().string); assertFalse("typed", asksForKeyboard); assertEquals(null, writesIn())
        asks("Go with [CSV | Which format? | JSON] now."); type("XML", into = "Something else"); keyboard(true)
        tap("JSON"); until("it goes") { !card() }; turn(500); assertFalse("chosen after all", asksForKeyboard)
        asks("Send it to [which customer?] now."); type("Miller", into = "Your answer"); keyboard(true)
        touch(60f, 60f); assertFalse(card()); assertFalse("closed beside it", asksForKeyboard); assertEquals("Send it to Miller now.", draft().string)
        // To a question with answers to choose from it does not go along.
        asks("Send [which file?] to [whom? | Miller | Novak]."); type("the list", into = "Your answer"); keyboard(true)
        tap("Done"); until("the next") { sees("2 of 2") }; turn(500); assertFalse(asksForKeyboard); keyboard(false); tap("Novak"); until("it goes") { !card() }; turn(500); assertFalse(asksForKeyboard)

        // Somebody who was writing the message goes on with it.
        draft().clear(); turn(500); type("the import of that customer is broken again"); keyboard(true); assertTrue(asksForKeyboard)
        tap("Send", long = true); until("it works") { canTap("Cancel") }; smart.finishes("polish:$reply", "The import is broken for [which customer?]. Find the cause."); until("the card") { card() }; turn(900)
        type("Novak", into = "Your answer"); tap("Done"); until("it goes") { !card() }; turn(500)
        assertTrue("the keyboard stays", asksForKeyboard); assertEquals("The import is broken for Novak. Find the cause.", writesIn())
    }
}

/** On a turned phone every card above the box is as wide as the box. */
internal class CardWidthTest : GapTest("+w891dp-h411dp-land-420dpi") {
    @Test
    fun `each card and the box end at the same two lines`() = with(stage) {
        val plus = "Add photos or files"
        val dp = window().resources.displayMetrics.density
        chat(); draft().clear(); turn(700)
        val box = place(plus).left - 4 * dp to place("Send").right + 4 * dp
        fun same(name: String) {
            turn(900); shot("wide-$name")
            val card = pane()
            assertEquals("$name on the left: $card, $box", box.first, card.left, 2 * dp); assertEquals("$name on the right: $card, $box", box.second, card.right, 2 * dp)
        }
        tap("Model:", exact = false); same("model"); tap("All models"); turn(700); same("all-models"); pressBack(); pressBack()
        tap(plus); same("plus"); pressBack()
        if (canTap("Help with writing")) { tap("Help with writing"); same("help"); pressBack() }
        drafted("Go with [CSV | Which format? | JSON] and send it to [which customer? | Miller | Novak]."); same("gap")
    }
}
