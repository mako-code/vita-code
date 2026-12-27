package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.AuthAccess
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerProvider
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the settings say about something that is not finished, not reached or not yet to come. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class SetupStepsTest {
    private val text get() = RuntimeEnvironment.getApplication().resources
    private val berlin = ZoneId.of("Europe/Berlin")
    private val york = ZoneId.of("America/New_York")
    private fun at(iso: String) = Instant.parse(iso)

    @Before fun english() = Locale.setDefault(Locale.US)

    // Runs of a task

    @Test fun `a clock time means the computer's clock, and only chosen days count`() {
        // Friday, 10:00 in Berlin.
        val now = at("2026-12-25T09:00:00Z")
        val weekdays = TaskSchedule(time = "09:00")
        assertEquals(listOf(at("2026-12-28T08:00:00Z"), at("2026-12-29T08:00:00Z")), nextRuns(weekdays, berlin, now))
        assertEquals("the same words mean another moment there", listOf(at("2026-12-25T14:00:00Z"), at("2026-12-28T14:00:00Z")), nextRuns(weekdays, york, now))
        assertEquals("0 is Sunday", listOf(at("2026-12-27T08:00:00Z"), at("2027-01-03T08:00:00Z")), nextRuns(weekdays.copy(days = setOf(0)), berlin, now))
        assertEquals("without its zone nobody can say", emptyList<Instant>(), nextRuns(weekdays, null, now))
    }

    @Test fun `the hour a changed clock leaves out still has its run`() {
        val nightly = TaskSchedule(time = "02:30", days = (0..6).toSet())
        // On March 28 the clock goes from 2:00 to 3:00.
        assertEquals(listOf(at("2027-03-28T01:30:00Z"), at("2027-03-29T00:30:00Z")), nextRuns(nightly, berlin, at("2027-03-27T12:00:00Z")))
    }

    @Test fun `an interval goes on from the run the computer has announced, and a time that is over never comes`() {
        val now = at("2026-12-25T09:00:00Z")
        val every = TaskSchedule(TaskWhen.Interval, minutes = "30")
        assertEquals(listOf(at("2026-12-25T09:10:00Z"), at("2026-12-25T09:40:00Z")), nextRuns(every, null, now, at("2026-12-25T09:10:00Z")))
        assertEquals("an old answer is none", listOf(at("2026-12-25T09:30:00Z"), at("2026-12-25T10:00:00Z")), nextRuns(every, null, now, at("2026-12-25T08:00:00Z")))
        assertEquals(1, nextRuns(TaskSchedule(TaskWhen.Once, runAt = now.plusSeconds(60)), null, now).size)
        assertTrue(nextRuns(TaskSchedule(TaskWhen.Once, runAt = now.minusSeconds(60)), null, now).isEmpty())
        assertTrue(nextRuns(TaskSchedule(TaskWhen.Webhook), berlin, now).isEmpty())
    }

    @Test fun `the time on the computer is told only where it differs`() {
        val run = at("2026-12-28T08:00:00Z")
        val both = runText(run, york, berlin, "Studio Mac", clock24 = true, text)
        assertTrue(both, "03:00" in both && "09:00" in both && "Studio Mac" in both)
        assertFalse("Studio Mac" in runText(run, berlin, ZoneId.of("Europe/Paris"), "Studio Mac", clock24 = true, text))
    }

    // Setup of an agent

    private fun agent(more: String): ServerProvider = ServerConfig.of(json("""{"providers":[{"driver":"acpRegistry","instanceId":"a"$more}]}""")).providers.single()

    @Test fun `the first step that is missing is the next one`() {
        val models = ""","models":[{"slug":"m","name":"M"}]"""
        assertEquals(SetupStep.Program, agent(""","installed":false,"enabled":false,"auth":{"status":"unauthenticated"}""").nextStep())
        assertEquals(SetupStep.On, agent(""","installed":true,"enabled":false,"auth":{"status":"unauthenticated"}""").nextStep())
        assertEquals(SetupStep.Account, agent(""","installed":true,"enabled":true,"auth":{"status":"unauthenticated"}$models""").nextStep())
        assertEquals(SetupStep.Models, agent(""","installed":true,"enabled":true,"auth":{"status":"authenticated"}""").nextStep())
        assertNull(agent(""","installed":true,"enabled":true,"auth":{"status":"authenticated"}$models""").nextStep())
        // Nothing is claimed about an account nobody has told of.
        assertFalse(agent(""","installed":true,"enabled":true$models""").setup().any { it.first == SetupStep.Account })
    }

    // Tools

    private fun tool(signIn: String, unavailable: String? = null, more: String = "") =
        ToolServer.of(json("""{"name":"tickets","summary":"https://x","signIn":"$signIn"${unavailable?.let { ",\"unavailable\":\"$it\"" }.orEmpty()}$more}"""))

    @Test fun `a blocked tool names what helps, and one that was turned off on purpose is not blocked`() {
        assertEquals(R.string.settings_sign_in, tool("signed-out").recovery(manages = true))
        assertEquals(R.string.setup_tool_gateway, tool("signed-out", "labs-off").recovery(manages = true))
        assertEquals(R.string.settings_check_again, tool("unreachable").recovery(manages = true))
        assertEquals(R.string.setup_tool_address, tool("signed-out", "insecure-address").recovery(manages = true))
        assertNull("who may not act is offered nothing", tool("unreachable").recovery(manages = false))
        for (fine in listOf(tool("signed-in"), tool("no-sign-in"), tool("unreachable", "turned-off"), tool("no-sign-in", "runs-locally"))) assertFalse(fine.blocked)
    }

    @Test fun `a check tells a wrong certificate from a missing sign-in and claims nothing about a server that is gone`() {
        assertEquals(ToolCheck.Certificate, ToolCheck.of(tool("unreachable", more = ""","unreachableReason":"untrusted-certificate"""")))
        assertEquals(ToolCheck.Unreachable, ToolCheck.of(tool("unreachable")))
        assertEquals(ToolCheck.SignIn, ToolCheck.of(tool("signed-out")))
        assertEquals(ToolCheck.Off, ToolCheck.of(tool("no-sign-in", "turned-off")))
        assertEquals(ToolCheck.Fine, ToolCheck.of(tool("no-sign-in")))
        assertEquals(ToolCheck.Unknown, ToolCheck.of(null))
    }

    @Test fun `the reason of a service is sorted and its own words are never kept`() {
        val said = mapOf(
            "401 Unauthorized for key sk-secret" to ConnectionProblem.Key, "HTTP 404" to ConnectionProblem.Address, "self signed certificate in chain" to ConnectionProblem.Certificate,
            "connect ETIMEDOUT 10.0.0.3:443" to ConnectionProblem.Slow, "getaddrinfo ENOTFOUND quota.internal" to ConnectionProblem.Unreachable, "sk-secret" to ConnectionProblem.Unknown, null to ConnectionProblem.Unknown,
        )
        for ((message, reason) in said) {
            assertEquals("$message", reason, ConnectionProblem.of(message))
            assertFalse("sk-secret" in text.getString(reason.text) || "internal" in text.getString(reason.text))
        }
    }

    // Usage and access

    @Test fun `a sentence about all accounts is limited to the computers that answered`() {
        val all = UsageHead(text.getString(R.string.usage_room_all), "Lowest: Codex, 72% left")
        assertEquals(all, all.coveredBy(3, 3, text))
        assertEquals(UsageHead("The accounts checked have room", "2 of 3 computers answered. Lowest: Codex, 72% left"), all.coveredBy(2, 3, text))
        val low = UsageHead("Codex is running low", "")
        assertEquals("what is known stays true", UsageHead("Codex is running low", "1 of 2 computers answered"), low.coveredBy(1, 2, text))
    }

    @Test fun `sessions of one device count once, and neither this phone nor the one that goes`() {
        fun session(id: String, key: String?, current: Boolean = false) =
            """{"sessionId":"$id","current":$current,"connected":true,"client":{"label":"$id"},${key?.let { "\"proofKeyThumbprint\":\"$it\"," }.orEmpty()}"issuedAt":"2026-01-01T00:00:00.000Z","expiresAt":"2099-01-01T00:00:00.000Z","scopes":[]}"""
        val sessions = listOf(session("phone", "own", true), session("phone-again", "own"), session("tablet", "t"), session("tablet-again", "t"), session("laptop", "l"), session("laptop-again", "l"), session("old", null))
        val access = AuthAccess.next(null, json("""{"version":1,"type":"snapshot","revision":1,"payload":{"clientSessions":[${sessions.joinToString(",")}],"pairingLinks":[],"connectDevices":[]}}"""))
        assertEquals("the laptop and the old one", 2, access.staying("t", "tablet"))
        assertEquals(2, access.staying(null, "old"))
    }
}
