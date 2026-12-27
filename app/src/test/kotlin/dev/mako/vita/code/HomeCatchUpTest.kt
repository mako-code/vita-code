package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The numbers of threads, the choice of an issue, the search for a project's name and lines of one's own, in the whole app. */
abstract class HomeCatchUp(private val name: String, private val light: Boolean = false, private val font: Float = 1f) {
    private fun shop() = StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").apply {
        val now = Instant.now()
        config = json("""{"settings":{"threadGroupsEnabled":true},"providers":[${StandInMac.provider("codex", "codex", "Codex")}]}""")
        projects = listOf("p" to "Shop", "q" to "Operations").map { (id, title) -> """{"id":"$id","title":"$title","workspaceRoot":"/Users/sam/$id","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
        fun rests(id: String, title: String, hours: Long, project: String = "p", more: String = "") = now.minusSeconds((hours + 48) * 3_600).let { at ->
            thread(id, """{"title":"$title","projectId":"$project","status":"completed","latestRunId":"$id-r","latestRunCompletedAt":"$at","latestUserMessageAt":"$at","latestUserAuthoredMessageAt":"$at","createdAt":"$at","updatedAt":"$at","lastVisitedAt":"$now"$more}""")
        }
        fun issue(scope: String, key: String, title: String) = """{"tracker":"github","host":"github.com","scope":"$scope","key":"$key","displayKey":"#$key","projectId":"p","title":"$title"}"""
        val group = ""","group":{"id":"g","name":"Spring release"}"""
        rests("receipt", "Receipt as PDF", 1)
        rests("bugs", "Bugs from the weekend that people wrote to us about", 2, more = ""","issues":[${issue("acme/shop", "41", "The cart forgets its items")},${issue("acme/shop", "44", "Prices without tax")},${issue("acme/web", "7", "Footer covers the button")}]""")
        rests("notes", "Pick a queue", 3, project = "q")
        rests("g1", "Move the payment page to the new form and keep the old links working", 4, more = "$group,\"runningSubagentCount\":3")
        rests("g2", "Texts", 5, more = group)
        rests("plan", "Checkout plan", 6)
        answers["orchestration.searchThreads"] = { json("""{"matches":[{"threadId":"notes","messageId":"m1","snippet":"The shop needs a queue for its emails","source":"assistant","quality":1,"hits":2,"messageCreatedAt":"$now"}]}""") }
    }

    private fun Phone.press(down: Boolean) {
        activity.dispatchKeyEvent(KeyEvent(0, 0, if (down) KeyEvent.ACTION_DOWN else KeyEvent.ACTION_UP, KeyEvent.KEYCODE_CTRL_LEFT, 0, if (down) KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON else 0))
        elapsed(500) // The physical key must pass the hold delay before the list changes.
    }

    /** How high the row with this name is. */
    private fun Phone.height(title: String) = stops().filter { it.config.getOrNull(SemanticsProperties.Text).orEmpty().any { words -> title in words.text } || title in it.says() }.minOf { it.boundsInRoot.height }

    @Test
    fun walk() = shop().use { mac ->
        RuntimeEnvironment.setFontScale(font)
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            val host = join(mac)
            until("the list") { sees("Receipt as PDF") && sees("Spring release") }
            turn(5_000)
            shot("$name-1-list")

            press(down = true)
            shot("$name-2-numbers")
            // Somebody writes meanwhile, and the numbers stay with their threads.
            mac.thread("late", """{"title":"Just started","createdAt":"${Instant.now()}","latestUserMessageAt":"${Instant.now()}","updatedAt":"${Instant.now()}"}""")
            until("the new thread") { host.shell.value.threads.containsKey("late") }
            turn(3_500)
            shot("$name-3-numbers-later")
            activity.dispatchKeyEvent(KeyEvent(0, 0, KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_1, 0, KeyEvent.META_CTRL_ON or KeyEvent.META_CTRL_LEFT_ON))
            turn(900)
            assertEquals("the first when the numbers came", "g2", app.watch.openThread?.second)
            press(down = false)
            back(); turn(700)

            tap("#41 +2", 900)
            for (words in listOf("The cart forgets its items", "Footer covers the button")) assertTrue("$words in ${words()}", sees(words))
            shot("$name-4-issues")
            tap("Prices without tax", 900)
            assertEquals("44", (workspace.main.top as? dev.mako.vita.code.ui.Route.Issue)?.key)
            back(); turn(700)

            graph.prefs[DevicePrefs.threadRowLayout] = mapOf(
                "top" to listOf("projectIcon", "title:wrap", "time"), "middle" to emptyList(), "bottom" to listOf("projectName", "spacer", "subagents", "issues"),
                "hidden" to listOf("terminals", "agents", "branch", "environment", "pullRequest"), "keep" to listOf("middle", "bottom"),
            )
            turn(1_200)
            shot("$name-5-own-lines")
            assertTrue("a resting thread of a group tells how many agents run: ${words()}", words().any { it.startsWith("3 ") && "agent" in it.lowercase() })
            if (font == 1f) assertEquals("a short name leaves room for a second line", height("Bugs from the weekend"), height("Receipt as PDF"), 2f)

            ctrl(KeyEvent.KEYCODE_F); turn(700)
            type("shop")
            until("the message") { sees("The shop needs a queue for its emails") }
            turn(700)
            shot("$name-6-search")
            val places = stops().associate { it.says() to it.boundsInRoot.top }
            fun top(title: String) = places.entries.filter { title in it.key }.minOf { it.value }
            assertTrue("$places", top("Pick a queue") < top("Receipt as PDF"))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h1100dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeCatchUpTest : HomeCatchUp("home-dark")

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "de-w411dp-h1100dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeCatchUpGermanTest : HomeCatchUp("home-light-de", light = true)

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w360dp-h1400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeCatchUpLargeTest : HomeCatchUp("home-large", font = 2f)
