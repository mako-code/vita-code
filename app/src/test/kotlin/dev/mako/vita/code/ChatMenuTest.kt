package dev.mako.vita.code

import android.view.View
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import dev.mako.vita.code.composer.R as ComposerRes
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

// The windows that grow out of a chat: the menu of its header, and what goes on now over the message box.

private fun busy(mac: StandInMac, title: String = "Smooth chats list") = Talk(mac, "t", title).apply {
    repeat(8) { turn("Question ${it + 1} about the list", "Answer ${it + 1}. " + "The list keeps its place while rows above it change. ".repeat(5)) }
    starts(); said("Make it smooth"); answers("I look for the cause."); ran("rg stutter", "running"); tell()
}

private fun Phone.chat(host: EnvironmentConnection, title: String = "Smooth chats list") {
    graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
    until("Home") { sees(title) }; turn(800)
    follow("vitacode://threads/${host.id}/t")
    until("the conversation", 12_000) { sees("I look for the cause.") }; turn(1_200)
}

/** On a phone that is read from the right the app speaks English and runs from the left, since it has words for no such language. So its window is turned round here, as for the day it has. */
private fun Phone.mirrored(name: String) { if (name == "rtl") { activity.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL; turn(400) } }

private fun header(name: String, title: String) = StandInMac().use { mac ->
    busy(mac, title)
    with(Phone()) {
        val host = join(mac); mirrored(name); chat(host, title)
        val film = Film(this, "head-$name", scale = 0.3f, to = 1f)
        tap(title, wait = 0); film.roll(36, each = 3)
        turn(700); film.shot("open")
        holdBack(0.6f); film.shot("held")
        cancelBack(); turn(300); film.shot("back")
        back(wait = 0); film.roll(42, each = 3); film.save()
        turn(500); assertFalse(hears("Organize"))
        end()
    }
}

private fun agent(id: Int, title: String, progress: String? = null, status: String = "running") =
    """{"id":"s$id","threadId":"t","runId":"r9","status":"$status","title":"$title","prompt":"$title"${if (progress == null) "" else ""","progress":"$progress""""},"startedAt":"${java.time.Instant.now().minusSeconds(60L * id)}"${if (status == "running") "" else ""","completedAt":"${java.time.Instant.now()}""""}}"""

/** The window about now stands right above the message box, wherever that goes, and the box stays in use below it. */
private fun now(name: String, hintId: Int = ComposerRes.string.composer_add_something_while_it_works) = StandInMac().use { mac ->
    val talk = busy(mac)
    with(Phone()) {
        fun word(id: Int) = dev.mako.vita.code.data.Language.resources.getString(id)
        val title = word(dev.mako.vita.code.thread.R.string.thread_now)
        val hint = word(hintId)
        val host = join(mac); mirrored(name)
        val dp = activity.resources.displayMetrics.density
        chat(host)
        until("the box") { hears(hint) }; turn(700)
        fun open() = places(title).any { it.width > 0f }
        fun box() = places(hint).last()
        /** How far in a title begins. Where it ends depends on the clock beside it. */
        fun begins(at: Rect) = if (name == "rtl") activity.window.decorView.width - at.right else at.left
        /** The card ends where the box begins, with the gap of the bar, and is as wide. */
        fun fits(what: String) {
            val dock = graphicsOf("the bar") { box().top }
            assertTrue("$name $what: over the box, ${places(title).last()} and $dock", places(title).last().bottom < dock)
            assertEquals("$name $what: its edge", 36 * dp, begins(places(title).last()), 2f)
        }
        // Inspect the text itself, since a semantics label stays complete even when the words are cut off.
        fun oneLine(label: String) {
            val node = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
                .first { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsProperties.Text)?.singleOrNull()?.text == label }
            val text = mutableListOf<TextLayoutResult>()
            assertTrue("Text layout for $label", node.config[SemanticsActions.GetTextLayoutResult].action!!(text))
            assertEquals("The timer must leave room for $label", 1, text.single().lineCount)
            assertFalse("$label is complete", text.single().isLineEllipsized(0))
        }
        val first = words().last { Regex("\\brg\\b").containsMatchIn(it) && "stutter" !in it }
        oneLine(first)
        val film = Film(this, "now-$name-feed", scale = 0.3f, to = 1f)
        tap(first, wait = 0); film.roll(39, each = 3); film.save(); turn(600); assertTrue(open()); fits("from the feed"); shot("now-$name-plain")
        oneLine(title)
        val place = places(title).last()

        // What each agent does, where that is known.
        talk.tell("""{"subagents":[${agent(4, "Rounding of totals", "Runs the tests of the checkout")},${agent(2, "Receipt as PDF", "Compares two receipts")},${agent(1, "Translations")},${agent(9, "Old prices", "Done", "completed")}]}""")
        until("the agents") { sees("Rounding of totals") }; turn(900); shot("now-$name-agents")
        assertTrue(sees("Runs the tests of the checkout"))
        // The feed behind the panel can also say Working. Inspect just the agent's row.
        val label = "Translations"
        oneLine(label)
        val translations = stops().first { label in it.says() }
        val visible = translations.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }
        assertTrue("Inspect the agent row: $visible", label in visible)
        assertFalse("a redundant status in $visible", word(dev.mako.vita.code.thread.R.string.thread_working) in visible)
        fits("with agents")

        // The box below it is used while it is open, and the keyboard lifts both.
        type("Look at the totals too"); turn(300); assertTrue(open())
        val whole = (activity.window.decorView.height * 0.38f).toInt()
        val lifts = Film(this, "now-$name-lifts", scale = 0.26f)
        lifts.roll(45, each = 3) { keyboard((whole * (it + 1) / 24).coerceAtMost(whole)) }
        turn(500); shot("now-$name-keyboard"); assertTrue("it stays", open()); assertTrue("it stands over the box", places(title).last().bottom < stops().last { "Look at the totals too" in it.says() }.boundsInRoot.top); assertTrue("with the words in it", sees("Look at the totals too")); assertTrue("and under the clock", places(title).last().top > 63)
        back(wait = 0); lifts.roll(36, each = 3); turn(400); assertFalse(open())

        // Opened with the keyboard up, which stays, and let down again in the middle of its way.
        val up = Film(this, "now-$name-up", scale = 0.26f)
        openNow(title); up.roll(96, each = 4) { if (it % 4 == 0) assertFalse("$name: the menu and the card at once, picture $it", places("Organize").any { row -> row.width > 0f } && nowCardOpen(title)) }; turn(500); shot("now-$name-up-rest"); assertTrue(open())
        up.roll(45, each = 3) { keyboard((whole - whole * (it + 1) / 24).coerceAtLeast(0)) }; up.save(); lifts.save(); turn(600)
        places(title).last().let { now -> assertEquals("$name: from the header it goes to the same place", begins(place), begins(now), 2f) }; type(""); turn(500)

        holdBack(0.6f); shot("now-$name-held"); cancelBack(); turn(400); assertTrue(open())
        // Another card takes its place without closing in between.
        val swap = Film(this, "now-$name-swap", scale = 0.26f)
        val chip = words().last { it.contains(word(ComposerRes.string.composer_model).substringBefore("%").trim()) }
        tap(chip, wait = 0); swap.roll(42, each = 3); swap.save(); turn(500)
        assertFalse(open()); assertTrue(sees(word(ComposerRes.string.composer_all_models))); shot("now-$name-model")
        back(); turn(500); assertFalse(sees(word(ComposerRes.string.composer_all_models)))
        end()
    }
}

private fun <T> graphicsOf(what: String, find: () -> T): T = runCatching(find).getOrElse { throw AssertionError("$what is not there", it) }

/** Whether the card itself is there, and not only the row of the menu that leads to it. */
private fun Phone.nowCardOpen(title: String) = places(title).count { it.width > 0f } > 1

/** Through the menu of the header. */
private fun Phone.openNow(title: String) {
    tap("Smooth chats list"); turn(600)
    tap(title, wait = 0)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadMenuTest {
    @Test fun `the header`() = header("plain", "Smooth chats list")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadMenuLongTest {
    @Test fun `with a long title`() = header("long", "Find out why the list of chats stutters when somebody scrolls through it very fast on an old phone")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadMenuArabicTest {
    @Test fun `right to left`() = header("rtl", "Smooth chats list")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HeadMenuLargeTest {
    @Test fun `small, with large text`() { RuntimeEnvironment.setFontScale(2f); try { header("large", "Smooth chats list") } finally { RuntimeEnvironment.setFontScale(1f) } }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowTest {
    @Test fun `the window about now`() = now("411")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w448dp-h997dp-480dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowWideTest {
    @Test fun `on a wide phone`() = now("448")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowSmallTest {
    @Test fun `on a small phone`() = now("320")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchivedChatTest {
    @Test fun `an archived thread has its name and can be brought back`() = StandInMac().use { mac ->
        Talk(mac, "seen").apply { turn("Anything", "Something."); tell() }
        Talk(mac, "old", "Tidy the settings page").apply { turn("Tidy it", "All tidy."); archived = true; tell() }
        with(Phone()) {
            val host = join(mac); graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            until("Home") { sees("Smooth chats list") }; turn(600)
            follow("vitacode://threads/${host.id}/old")
            val film = Film(this, "archived")
            film.roll(60, each = 4) { assertFalse("picture $it says a wrong name", sees("New thread") && places("New thread").any { place -> place.top < 300 }) }
            until("the conversation") { sees("All tidy.") }; turn(600); film.shot("open")
            assertTrue("${spoken()}", places("Tidy the settings page").isNotEmpty() && sees("Archived"))
            tap("Tidy the settings page"); turn(500); film.shot("menu"); film.save()
            tap("Unarchive"); until("the computer is asked") { mac.asked("thread.unarchive").isNotEmpty() }
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "ar-ldrtl-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowRtlTest {
    @Test fun `right to left`() = now("rtl")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "de-w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowGermanTest {
    @Test fun `in German with large text`() {
        RuntimeEnvironment.setFontScale(2f)
        try {
            now("german", ComposerRes.string.composer_reply)
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "fr-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NowWindowFrenchTest {
    @Test fun `in French with large text`() {
        RuntimeEnvironment.setFontScale(2f)
        try {
            now("frSmall", ComposerRes.string.composer_reply)
        } finally {
            RuntimeEnvironment.setFontScale(1f)
        }
    }
}
