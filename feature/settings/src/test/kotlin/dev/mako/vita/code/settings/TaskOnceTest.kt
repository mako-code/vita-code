package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The form of a task that runs once: what its dial shows is what is saved. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TaskOnceTest {
    private val tool = ToolMac()
    private lateinit var stage: ToolStage

    @Before fun english() = Locale.setDefault(Locale.US)
    @After fun end() {
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(runAt: Instant): ToolStage = open { runAt }

    /** [runAt] is asked for when the app reads the tasks. */
    private fun open(runAt: () -> Instant): ToolStage {
        tool.mac.streams += "scheduledTasks.subscribe"
        tool.mac.answers["scheduledTasks.subscribe"] = {
            json("""{"timeZone":"UTC","tasks":[{"id":"t","title":"Look","prompt":"Look at it","enabled":true,"projectId":"p","runtimeMode":"full-access","interactionMode":"default",
                "modelSelection":{"instanceId":"codex","model":"m"},"workspaceStrategy":{"type":"root"},"schedule":{"type":"once","runAt":"${runAt()}"}}]}""")
        }
        tool.mac.answers["scheduledTasks.upsert"] = { json("{}") }
        return ToolStage("/${SettingsPages.Tasks}/edit/t", tool).also { stage = it; it.until("the form") { it.dial() != null } }
    }

    private fun ToolStage.dial(): String? = nodes().firstOrNull { "Type a time" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }?.config?.getOrNull(SemanticsProperties.StateDescription)?.replace('\u202F', ' ')

    private fun ToolStage.save(): Instant {
        touch("Save")
        until("saved") { heard("scheduledTasks.upsert").isNotEmpty() }
        return Instant.parse(heard("scheduledTasks.upsert").single()["schedule"].obj()!!["runAt"].str()!!)
    }

    private fun words(at: Instant) = DateTimeFormatter.ofPattern("h:mm a", Locale.US).format(at.atZone(ZoneId.systemDefault()))

    @Test fun `one that ran yesterday is saved with the time that is shown`() = with(open(Instant.now().minusSeconds(86_400))) {
        val shown = dial()
        val sent = save()
        assertTrue("$sent lies ahead", sent.isAfter(Instant.now()))
        assertEquals(shown, words(sent))
    }

    @Test fun `a time that passes while somebody writes moves on, on the dial as well`() {
        // Counted from when the app reads it, so that the start of the page takes nothing of it.
        val at by lazy { Instant.now().plusSeconds(8) }
        with(open { at }) {
            assertEquals(words(at), dial())
            Thread.sleep((at.toEpochMilli() - System.currentTimeMillis() + 50).coerceAtLeast(0))
            page.turn(600)
            val shown = dial()
            page.back()
            assertEquals("nobody changed anything, so leaving asks nothing", 1 to null, Nowhere.backs to Nowhere.raised)
            val sent = save()
            assertTrue("$sent lies ahead", sent.isAfter(Instant.now()))
            assertEquals(shown, words(sent))
        }
    }

    @Test fun `a time ahead stays as it is`() {
        val at = Instant.now().plusSeconds(90_061)
        with(open(at)) { assertEquals(at, save()) }
    }
}
