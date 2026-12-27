package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Dp = 2.625f
private const val Quiet = "Faster settings page"
private const val Asks = "Clean up the build folder"
private const val Works = "Write tests for refunds"

/** The middle of the header, below a clock of 24 dp. */
private val High = 54 * Dp
private fun Phone.open() = (workspace.main.top as? Route.Thread)?.threadId
private fun Phone.row() = workspace.chats.row.map { it.threadId }
private fun Phone.wide() = activity.window.decorView.width.toFloat()

/** Pushes the header from one share of the width to another. A [thrown] one is let go while it moves. */
private fun Phone.push(hand: Hand, from: Float, to: Float, thrown: Boolean = false) {
    fun at(share: Float) = Offset(wide() * share, High)
    hand.down(at(from))
    val steps = if (thrown) 4 else 16
    repeat(steps) { hand.move(at(from + (to - from) * (it + 1) / steps)) }
    if (!thrown) repeat(30) { hand.move(at(to)) }
    hand.up(at(to)); turn(1_100)
}

/** A chat at rest with much to read, among others that work or wait. */
private fun <T> day(use: Phone.(StandInMac) -> T) = workday().use { mac ->
    Talk(mac, "quiet", Quiet).apply {
        repeat(6) { turn("Question ${it + 1}", (1..8).joinToString("\n\n") { line -> "Answer ${it + 1}, line $line. Two rows of the list were drawn again for every new message." }) }
        tell()
    }
    with(Phone()) {
        graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
        join(mac); keyboard(0)
        until("Home", 15_000) { sees("rm -rf build dist") }; turn(600)
        use(mac)
        end()
    }
}

private fun Phone.quiet(mac: StandInMac) { follow("vitacode://threads/${mac.id}/quiet"); until("the chat") { open() == "quiet" && sees("Answer 6, line 8") }; turn(1_200) }

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushTest {
    @Test
    fun `pushed aside the header brings whoever works or waits, and Back leads to where the first came from`() = day { mac ->
        quiet(mac)
        val hand = Hand(this)
        // The name is there with the first movement, and half way back is back.
        hand.down(Offset(wide() * 0.7f, High)); hand.move(Offset(wide() * 0.6f, High)); hand.move(Offset(wide() * 0.5f, High)); frame()
        assertEquals("the next one comes along from the start", listOf("quiet", "allow"), workspace.main.layers.map { (it.screen as Route.Thread).threadId })
        repeat(30) { hand.move(Offset(wide() * 0.45f, High)) }
        hand.up(Offset(wide() * 0.45f, High)); turn(900)
        assertEquals("quiet", open()); assertEquals(1, workspace.main.layers.size)

        push(hand, 0.9f, 0.1f); assertEquals("whoever waited first, ${row()}, ${workspace.main.layers.map { it.screen }}", "allow", open())
        push(hand, 0.8f, 0.5f, thrown = true); assertEquals("a throw is enough", "ask", open())
        push(hand, 0.9f, 0.1f); assertEquals("then who works", "work", open())
        push(hand, 0.9f, 0.1f); assertEquals("the last one gives a little and comes back", "work", open())
        push(hand, 0.1f, 0.9f); assertEquals("ask", open())
        assertEquals(1, workspace.main.layers.size); assertEquals(emptyList<String>(), wrongs())

        // Up and down is not meant, and the page itself takes nobody away.
        hand.down(Offset(500f, High)); repeat(12) { hand.move(Offset(500f + 9f * it, High + 24f * it)) }; hand.up(Offset(600f, High + 280f)); turn(700)
        assertEquals("ask", open())
        hand.swipe(Offset(900f, 900f), Offset(100f, 900f)); turn(700); assertEquals("ask", open())

        back(1_000)
        assertEquals(null, workspace.main.top); assertEquals(Place.Home, workspace.place)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushKeepsTest {
    @Test
    fun `what is written, the place in the text and the keyboard stay`() = day { mac ->
        quiet(mac)
        val hand = Hand(this)
        repeat(3) { hand.swipe(Offset(500f, 700f), Offset(500f, 1_300f), 12); turn(700) }
        val lines = Regex("Answer (\\d), line (\\d)")
        fun top() = (1..6).flatMap { a -> (1..8).map { "Answer $a, line $it." } }.flatMap { words -> places(words).map { words to it.top } }.filter { it.second > 90 * Dp }.minByOrNull { it.second }!!
        val before = top()
        assertTrue(lines.containsMatchIn(before.first))
        type("Half a thought")
        keyboard(800); turn(500)
        push(hand, 0.9f, 0.1f)
        assertEquals("allow", open())
        val next = graph.drafts.open(Drafts.thread(mac.id, "allow"))
        assertTrue("the next one writes on: ${next.focusAsked}", views().flatMap { it.semanticsOwner.rootSemanticsNode.let(::all) }.any { it.config.getOrNull(androidx.compose.ui.semantics.SemanticsProperties.Focused) == true && it.config.getOrNull(SemanticsActions.SetText) != null })
        assertFalse(sees("Half a thought"))
        keyboard(0); turn(400)
        push(hand, 0.1f, 0.9f); turn(900)
        assertEquals("quiet", open())
        assertTrue("the words are still there", sees("Half a thought"))
        val after = top()
        assertEquals("and so is the place", before.first, after.first)
        assertEquals(before.second, after.second, 60 * Dp)
    }

    private fun all(node: androidx.compose.ui.semantics.SemanticsNode): List<androidx.compose.ui.semantics.SemanticsNode> = listOf(node) + node.children.flatMap(::all)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushHeardTest {
    @Test
    fun `a screen reader goes from chat to chat, and from the right it is the other way round`() = day { mac ->
        quiet(mac)
        fun ways() = stops().firstNotNullOfOrNull { stop -> stop.config.getOrNull(SemanticsActions.CustomActions)?.takeIf { all -> all.any { "chat" in it.label } } }.orEmpty()
        assertEquals("${row()}: ${heard().take(6)}", listOf("Next chat"), ways().map { it.label })
        ways().first().action(); turn(1_200); assertEquals("allow", open())
        assertEquals(listOf("Next chat", "Previous chat"), ways().map { it.label })
        ways().last().action(); turn(1_200); assertEquals("quiet", open())

        activity.window.decorView.layoutDirection = android.view.View.LAYOUT_DIRECTION_RTL; turn(600)
        val hand = Hand(this)
        push(hand, 0.9f, 0.1f); assertEquals("nobody there", "quiet", open())
        push(hand, 0.1f, 0.9f); assertEquals("allow", open())
    }
}

/** A touch on the wave of another place. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaveCardTest {
    @Test
    fun `on another place the wave opens into who works, and on Home it is a picture`() = day { _ ->
        val hand = Hand(this)
        val water = Offset(wide() * 0.5f, 70 * Dp)
        hand.tap(water); turn(600)
        assertEquals("Home says it below", null, workspace.main.top); assertFalse("Who is working" in spoken())
        for (place in listOf("Pull requests", "Issues", "Settings")) {
            go(place); turn(900)
            assertTrue("$place: ${spoken()}", "Who is working" in spoken())
            hand.tap(water); turn(900)
            assertTrue("$place: ${words()}", listOf(Asks, "Move payments to the new API", Works, "Asks to run a command", "Has a question").all(::sees))
            assertEquals("whoever waited first stands first", listOf(Asks, Works), listOf(Asks, Works).sortedBy { places(it).minOf { at -> at.top } })
            if (place != "Settings") { back(700); assertFalse("closed again", hears(Asks)) }
        }
        tap(Works, 1_300)
        assertEquals("work", open())
        back(900); assertEquals(Place.Settings, workspace.place)
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WaveCardAloneTest {
    @Test
    fun `while nobody works or waits there is nothing to touch, and no other chat to go to`() = StandInMac().use { mac ->
        mac.projects = listOf("""{"id":"p","title":"Shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""")
        Talk(mac, "quiet", Quiet).apply { turn("One question", "One answer, line 8"); tell() }
        with(Phone()) {
            join(mac); keyboard(0)
            until("Home", 15_000) { sees(Quiet) }; turn(500)
            go("Settings"); turn(800)
            assertFalse("Who is working" in spoken())
            follow("vitacode://threads/${mac.id}/quiet"); until("the chat") { sees("One answer") }; turn(800)
            push(Hand(this), 0.9f, 0.1f)
            assertEquals("quiet", open()); assertEquals(1, workspace.main.layers.size)
            end()
        }
    }
}
