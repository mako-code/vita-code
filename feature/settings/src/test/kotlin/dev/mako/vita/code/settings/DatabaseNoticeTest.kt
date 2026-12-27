package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DatabaseNoticeTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val status = "server.getDatabaseStorage"
    private val repair = "server.reclaimDatabaseSpace"
    private val offer = "Reclaim space on Studio Mac"
    private val confirm = "Restart and reclaim"
    private val command = "t3 doctor --compact-database"
    private val gib = 1L shl 30

    private fun ToolStage.restarting() = nodes().any { it.config.getOrNull(SemanticsProperties.StateDescription) == "Restarting" }

    private fun report(
        bytes: Long = gib,
        incremental: Boolean = false,
        canRestart: Boolean = true,
        canShrink: Boolean = false,
        failure: String? = null,
    ) = json("""{"databaseBytes":${5 * gib + 1},"reclaimableBytes":$bytes,
        "incrementalVacuumEnabled":$incremental,"canReclaim":$canRestart,"canReclaimIncremental":$canShrink,
        "compactCommand":"$command","reclaimFailure":${failure?.let { "\"$it\"" }}}""")

    private fun open(initial: JsonObject?, size: Float = 1f, individual: Boolean = false): ToolStage {
        mac.config = json("""{"environment":{"capabilities":{"databaseStorage":true}},"settings":{},"providers":[]}""")
        if (initial != null) mac.streams += status
        mac.answers[status] = { initial ?: throw Refusal("EnvironmentAuthorizationError", "private diagnostic") }
        val page = if (individual) SettingsPages.Computer + mac.id else SettingsPages.Computers
        return ToolStage("/$page", computer, font = size, more = {
            if (individual) prefs[DevicePrefs.dismissedDatabaseNotices] = setOf(mac.id)
        }).also { screen = it }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `the estimate uses live bytes, cancellation stops the request and a changed offer needs a new tap`() {
        mac.answers[repair] = { json("{}") }
        with(open(report())) {
            until("server maintenance") { row(offer) != null && state(offer) == "1.0 GiB" }
            touch(offer)
            until("three minutes for four GiB plus one byte") { row(confirm) != null && says("3 min") }
            page.turn(420)
            page.shot("reclaim-confirm")
            touch("Cancel")
            assertTrue(heard(repair).isEmpty())
            until("back at the offer") { row(offer) != null }
            touch(offer)
            until("ready to restart") { row(confirm) != null }
            val host = page.graph.environments.find(mac.id)!!
            val stale = runBlocking {
                withTimeout(5_000) { host.databaseSpace().filterNotNull().first() }
            }
            mac.push(status, report(2 * gib))
            until("estimate changed") { row(confirm) == null && row(offer) != null && state(offer) == "2.0 GiB" }
            val error = runCatching { runBlocking { stale.reclaim() } }.exceptionOrNull()
            assertTrue("a closed report cannot authorize a restart", error is IllegalStateException)
            assertTrue(heard(repair).isEmpty())
            touch(offer)
            until("new estimate") { row(confirm) != null && says("2 min") }
            touch(confirm)
            until("one request") { heard(repair).size == 1 && restarting() }
            assertEquals(json("{}"), heard(repair).single())
            assertFalse(says(confirm))
            mac.push(status, report(gib - 1))
            until("cleanup complete") { !says("Free up database space") }
        }
    }

    @Test fun `an incremental database needs its own capability and can report a failed restart`() {
        with(open(report(incremental = true), size = 1.65f)) {
            until("manual instructions for an older computer") { says(command) }
            assertFalse(says(offer))
            mac.push(status, report(incremental = true, canRestart = false, canShrink = true))
            until("automatic shrinking and a manual restart") { row(offer) != null && says("shrinks automatically") }
            touch(offer)
            until("confirmation") { row(confirm) != null }
            page.turn(420)
            page.shot("reclaim-large")
            mac.answers[repair] = { throw Refusal("DatabaseReclaimError", "private diagnostic") }
            touch(confirm)
            until("a rejected request can be retried") { row(offer) != null && says("Couldn’t reclaim space") }
            assertFalse(says("private diagnostic"))
            mac.answers[repair] = { json("{}") }
            touch(offer)
            until("confirmed retry") { row(confirm) != null }
            touch(confirm)
            until("restart requested") { restarting() }
            mac.push(status, report(incremental = true, canShrink = true, failure = "Not enough disk space"))
            until("notice after restart") { row(offer) != null && says("Not enough disk space") }
            assertEquals(2, heard(repair).size)
        }
    }

    @Test fun `a dismissed recommendation stays available in that computer's settings`() {
        with(open(report(), individual = true)) {
            until("settings from this computer") { says("Studio Mac") }
            repeat(5) {
                if (row(offer) == null) {
                    nodes().first { SemanticsActions.ScrollBy in it.config }
                        .config[SemanticsActions.ScrollBy].action!!(0f, 520f)
                    page.turn(600)
                }
            }
            until("the action on the computer’s own page") { row(offer) != null }
            assertFalse(says("Dismiss"))
            page.shot("reclaim-computer")
        }
    }

    @Test fun `a refused status stream leaves the other computer controls usable`() {
        with(open(null)) {
            until("status requested") { heard(status).isNotEmpty() && row("Add a computer") != null }
            page.turn(800)
            assertFalse(says("Free up database space"))
            assertFalse(says("private diagnostic"))
            assertEquals(1, heard(status).size)
            assertTrue(heard(repair).isEmpty())
        }
    }

    @Test fun `a read-only pairing may copy the command and dismissing stops the stream`() {
        mac.scopes = mac.scopes - Scope.EnvironmentMaintain.wire
        with(open(report())) {
            until("copy on the host") { says(command) && row("Dismiss") != null }
            assertFalse(says(offer))
            page.shot("reclaim-manual")
            touch("Dismiss")
            until("stop the dismissed notice") { !says(command) && mac.followed(status) == 0 }
            assertTrue(heard(repair).isEmpty())
        }
    }
}
