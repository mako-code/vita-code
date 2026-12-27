package dev.mako.vita.code.settings

import android.content.Intent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.RecapYear
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class YearPageTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private val laptop = StandInMac(id = "laptop", label = "Laptop")
    private lateinit var screen: ToolStage
    private val call = "server.getWrappedHistory"
    private val archive = "orchestration.getArchivedShellSnapshot"
    private val get = "orchestration.getThreadProjection"
    private val ready = json("""{"settings":{},"environment":{"capabilities":{"wrappedHistory":true}},"providers":[]}""")
    private val legacy = json("""{"settings":{},"providers":[]}""")
    private val table = "Your 2026 in review"
    private val time = RecapYear.compared + 86_400_000

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        laptop.close()
        computer.close()
    }

    private fun report(t: String = "chat") = json("""{"threads":["$t"],"models":[{"name":"Private model","family":"test"}],
        "prompts":[${(0 until 105).joinToString(",") { n ->
            val start = if (n < 36) RecapYear.start + n % 11 * 2_678_400_000L else time
            """{"t":0,"at":${start + n * 180_000},"m":0,"f":"test","phone":1}"""
        }}],
        "settled":[[0,$time]],"tasks":[{"t":0,"at":$time,"from":0,"to":0}],"turns":[[0,$time,${time + 120_000L}]],
        "spend":{"since":$time,"byDay":[[0,$time,42.15]],"items":[{"t":0,"m":0,"usd":42.15}]}}""")

    private fun open(both: Boolean = false, font: Float = 1f, dark: Boolean = true, usage: Boolean = false): ToolStage {
        return ToolStage(if (usage) "/${SettingsPages.Usage}" else "/${SettingsPages.Year}", computer, font = font, dark = dark, more = {
            if (both) follows(laptop, "Laptop", append = true)
        }).also { screen = it }
    }

    private fun ToolStage.toEnd() {
        val list = nodes().first { SemanticsActions.ScrollBy in it.config }
        assertTrue(list.config[SemanticsActions.ScrollBy].action!!(0f, 20_000f))
        page.turn(100)
    }

    @Test fun `two copies count once and the share sheet receives only four totals`() {
        laptop.config = ready
        mac.config = ready
        mac.answers[call] = { report() }
        laptop.answers[call] = { report() }
        with(open(both = true)) {
            until("summary") { says("105") && !says("Some computers") && laptop.asked(call).isNotEmpty() }
            page.turn(60)
            assertFalse(says("210"))
            assertTrue(nodes().any { node ->
                node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { "Prompts per month" in it && "December" in it }
            })
            page.shot("year-overview")
            toEnd()
            assertTrue(says("Studio Mac") && says("Laptop"))
            assertTrue(says("Top 1%") || nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Top 1%" })
            page.shot("year-share")
            touch("Share totals")
            val chooser = shadowOf(RuntimeEnvironment.getApplication()).nextStartedActivity
            assertEquals(Intent.ACTION_CHOOSER, chooser.action)
            val send = chooser.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
            val body = send.getStringExtra(Intent.EXTRA_TEXT)!!
            assertEquals("text/plain", send.type)
            assertTrue("105" in body && "Threads" in body && "Active days" in body)
            assertFalse("Private model" in body || "42.15" in body || "Laptop" in body || "Studio Mac" in body)
            assertTrue(heard(get).isEmpty() && laptop.asked(get).isEmpty())
        }
    }

    @Test fun `one restricted computer cannot hide an allowed one or receive a silent read`() {
        mac.config = ready
        laptop.config = ready
        laptop.scopes = laptop.scopes - Scope.OrchestrationRead.wire
        mac.answers[call] = { report() }
        with(open(both = true, dark = false)) {
            until("missing") { says("Some computers") && says("Needs access") && says("105") }
            page.shot("year-limited")
            assertTrue(laptop.asked(call).isEmpty() && laptop.asked(get).isEmpty())
        }
    }

    @Test fun `with large text both the summary and share action remain reachable`() {
        mac.config = ready
        mac.answers[call] = { report() }
        with(open(font = 2f, dark = false)) {
            until("activity") { says("105") }
            page.turn(60)
            page.shot("year-large")
            toEnd()
            val button = row("Share totals")
            assertNotNull(button)
            assertTrue(button!!.boundsInRoot.height > 64f)
            page.shot("year-large-end")
        }
    }

    @Test fun `a legacy computer needs a tap and only receives requests for two fields`() {
        mac.config = legacy
        // A read-only session also keeps the unrelated writing-helper archive cleanup off this socket.
        mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
        mac.thread("first", """{"latestUserAuthoredMessageAt":"2026-12-01T10:01:00Z"}""")
        val helper = StandInMac.row("hidden", """{"title":"Vita Code · Writing help","latestUserAuthoredMessageAt":"2026-12-01T10:01:00Z"}""")
        mac.answers[archive] = { json("""{"threads":[$helper]}""") }
        mac.answers[get] = { json("""{"runs":[{"requestedAt":"2026-12-01T10:01:00Z","userMessageId":"9e6d0166-9017-4a2d-b1ab-dedf0a1c12ca"}],"subagents":[]}""") }
        with(open()) {
            until("older computer") { row("Studio Mac") != null }
            assertEquals("per-chat projections", 0, heard(get).size)
            assertEquals("archive", 0, heard(archive).size)
            assertEquals("full summary", 0, heard(call).size)
            page.shot("year-legacy")
            touch("Studio Mac")
            until("summary") { says("Comparisons start") }
            assertEquals("first", heard(get).single()["threadId"].str())
            val fields = heard(get).single()["fields"].arr()!!.map { it.str() }
            assertEquals(listOf("runs", "subagents"), fields)
        }
    }

    @Test fun `an older host ignoring narrow projections stops after one probe and can be retried`() {
        mac.config = legacy
        repeat(6) { mac.thread("id$it", """{"latestUserAuthoredMessageAt":"2026-12-01T10:01:00Z"}""") }
        mac.answers[archive] = { json("""{"threads":[]}""") }
        mac.answers[get] = { json("""{"runs":[],"turnItems":[{"text":"private body"}]}""") }
        with(open()) {
            until("older computer") { row("Studio Mac") != null }
            touch("Studio Mac")
            until("refused") { says("Couldn’t read activity") }
            assertEquals(1, heard(get).size)
            assertFalse(says("private body"))
            mac.answers[get] = { json("""{"runs":[],"subagents":[]}""") }
            touch("Studio Mac")
            until("empty") { says("No prompts in this period") }
            assertTrue("the reporting window is visible", says("January 1 – December 21, 2026"))
            assertEquals(7, heard(get).size)
        }
    }

    @Test fun `a refresh retries a failed summary without showing server errors`() {
        mac.config = ready
        mac.answers[call] = { throw Refusal("WrappedError", "private diagnostic") }
        with(open()) {
            until("failed") { says("Couldn’t read activity") }
            assertFalse(says("private diagnostic"))
            assertTrue(heard(get).isEmpty())
            mac.answers[call] = { report() }
            touch("Refresh")
            until("loaded") { says("105") }
            assertEquals(2, heard(call).size)
        }
    }

    @Test fun `the usage link opens the recap but never reads annual history before a tap`() {
        mac.config = ready
        with(open(usage = true)) {
            until("usage") { row(table) != null }
            assertTrue(heard(call).isEmpty())
            touch(table)
            assertTrue(Nowhere.opened.last().toString().contains(SettingsPages.Year))
        }
    }
}
