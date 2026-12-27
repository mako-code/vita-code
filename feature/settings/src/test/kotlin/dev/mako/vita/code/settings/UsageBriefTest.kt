package dev.mako.vita.code.settings

import android.content.res.Resources
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.UsageBook
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the widget says of the limits. It is a Wednesday at noon. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class UsageBriefTest {
    private val zone = TimeZone.getDefault()
    @Before fun utc() { TimeZone.setDefault(TimeZone.getTimeZone("UTC")); Locale.setDefault(Locale.US) }
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
    @After fun back() = TimeZone.setDefault(zone)

    private val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private val text: Resources get() = RuntimeEnvironment.getApplication().resources
    private fun iso(hours: Double) = Instant.ofEpochMilli(now + (hours * hour).toLong())

    private fun window(used: Int, resetsIn: Double, minutes: Int = 10_080) =
        """{"id":"${if (minutes > 1_440) "seven_day" else "five_hour"}","kind":"${if (minutes > 1_440) "weekly" else "session"}","label":"${if (minutes > 1_440) "Weekly" else "Session"}","usedPercent":$used,"resetsAt":"${iso(resetsIn)}","windowDurationMins":$minutes}"""

    private fun login(name: String, limits: String, driver: String = "claudeAgent", readHoursAgo: Double = 0.0) =
        """{"instanceId":"$name","driver":"$driver","enabled":true,"installed":true,"displayName":"$name","auth":{"status":"authenticated","email":"$name@x.dev"},"usageLimits":{"checkedAt":"${iso(-readHoursAgo)}",$limits}}"""

    private fun computer(id: String, vararg logins: String) = LimitSource(id, id, ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[${logins.joinToString(",")}]}""").obj()!!).limits)
    private fun brief(vararg sources: LimitSource) = UsageBrief.of(sources.toList(), emptyMap(), now) { emptyList() }
    private fun UsageBrief.says(at: Long = now) = at(at).head(false, at, text)

    @Test fun `it says what the page says, in times that stay true`() {
        val source = computer("mac", login("Home", """"windows":[${window(5, 70.0)}]"""), login("Work", """"windows":[${window(80, 72.0)}]"""))
        assertEquals("Work is empty tomorrow", headOfAll(limitScene(listOf(source), UsageBook(), UsageBook(), ZoneId.of("UTC"), now) { emptyList() }.limits, false, now, text).title)
        assertEquals(UsageHead("Work is empty on Thursday", "At this pace, 2 days before it resets"), brief(source).says())
        assertEquals("Work is running low", brief(computer("mac", login("Work", """"windows":[${window(75, 5.0)}]"""))).says()!!.title)
        assertEquals("25% left. Lasts until it resets at 5:00\u00a0PM", brief(computer("mac", login("Work", """"windows":[${window(75, 5.0)}]"""))).says()!!.line)
        assertEquals(UsageHead("Work is empty", "Resets Thu"), brief(computer("mac", login("Work", """"windows":[${window(100, 26.0)}]"""))).says())
    }

    @Test fun `every account has its own line`() {
        val one = brief(computer("mac", login("Home", """"windows":[${window(5, 70.0)}]"""), login("Work", """"windows":[${window(80, 72.0)},${window(10, 4.0, 300)}]""")))
        assertEquals(listOf("Work", "Home"), one.accounts.map { it.name })
        assertEquals(listOf("Empty Thu, resets Sat", "Weekly, resets Sat"), one.accounts.map { it.note(now, front = false, text) })
        assertEquals("what the sentence above has said is not said again", "Weekly, resets Sat", one.accounts.first().note(now, front = true, text))
        assertEquals("20% left", one.accounts.first().tightest.said(false, text))
        assertEquals(43, one.accounts.first().tightest.even(now))
    }

    @Test fun `the time is that of the newest numbers, whatever else is old`() {
        val one = brief(computer("mac", login("Codex", """"windows":[${window(20, 70.0)}]""", "codex", readHoursAgo = 0.8), login("Claude", """"windows":[${window(40, 70.0)}]""")))
        assertEquals(now, one.readAt)
        assertEquals("both are there", setOf("Codex", "Claude"), one.accounts.map { it.name }.toSet())
    }

    @Test fun `what was given back since is not told as if it were known`() {
        val one = brief(computer("mac", login("Claude", """"windows":[${window(40, 70.0)},${window(90, 2.0, 300)}]"""), login("Codex", """"windows":[${window(95, 1.0, 300)}]""", "codex")))
        val later = now + 3 * hour
        assertEquals(now + hour, one.nextChange(now))
        assertEquals(listOf("Claude" to listOf("weekly")), one.at(later).accounts.map { account -> account.name to account.limits.map { it.kind } })
        assertEquals(listOf("Codex hasn’t been read since its reset."), one.missing(later, text))
        assertEquals(emptyList<String>(), one.missing(now, text))
        assertNull(one.at(now + 80 * hour).head(false, now + 80 * hour, text))
    }

    @Test fun `an account is not called empty for longer than its week`() {
        for (session in listOf("", ""","resetsAt":"${iso(-1.0)}"""")) {
            val source = computer("mac", login("Claude", """"windows":[${window(100, 30.0)},{"id":"five_hour","kind":"session","label":"Session","usedPercent":0$session,"windowDurationMins":300}]"""))
            val one = brief(source)
            assertEquals(UsageHead("Claude is empty", "Resets Thu"), one.says())
            assertEquals("both rows say when", listOf("Resets Thu", "Resets Thu"), one.accounts.single().limits.map { it.note(now, front = false, text) })
            val later = now + 31 * hour
            assertNull(one.says(later))
            assertEquals(listOf("Claude hasn’t been read since its reset."), one.missing(later, text))
            assertNull("nor when the old numbers are worked out again", UsageBrief.of(listOf(source), emptyMap(), later) { emptyList() }.says(later))
        }
    }

    @Test fun `numbers read right after the week opened, but still from before, do not keep the account empty`() {
        val one = brief(computer("mac", login("Claude", """"windows":[${window(100, -0.01)},{"id":"five_hour","kind":"session","label":"Session","usedPercent":0,"windowDurationMins":300}]""")))
        assertNull(one.says())
        assertEquals(listOf("Claude hasn’t been read since its reset."), one.missing(now, text))
    }

    @Test fun `an agent without numbers is named`() {
        val one = brief(computer("mac", login("Claude", """"windows":[${window(40, 70.0)}]"""), login("Codex", """"windows":[],"unavailable":{"reason":"probeFailed","message":"spawn codex ENOENT"}""", "codex")))
        assertEquals(listOf("Codex couldn’t be read."), one.missing(now, text))
    }

    @Test fun `a computer that has said nothing yet keeps its accounts`() {
        val studio = computer("studio", login("Codex", """"windows":[${window(40, 70.0)}]""", "codex"))
        val mac = computer("mac", login("Claude", """"windows":[${window(20, 70.0)}]"""))
        val both = brief(mac, studio)
        val start = brief(mac, LimitSource("studio", "studio", null)).with(both, setOf("studio"))
        assertEquals(both.accounts.map { it.name }.toSet(), start.accounts.map { it.name }.toSet())
        assertEquals("one that was signed out is gone", listOf("Claude"), brief(mac, computer("studio")).with(both, emptySet()).accounts.map { it.name })
    }

    @Test fun `the file holds no address`() {
        val login = """{"instanceId":"a","driver":"claudeAgent","enabled":true,"installed":true,"auth":{"status":"authenticated","email":"robin@example.dev"},"usageLimits":{"checkedAt":"${iso(0.0)}","windows":[${window(5, 70.0)}]}}"""
        val one = brief(computer("mac", login, login.replace("\"a\"", "\"b\"").replace("robin@", "kim@")))
        val file = WireJson.encodeToString(UsageBrief.serializer(), one)
        assertFalse(file, "example" in file)
        assertEquals(one, WireJson.decodeFromString(UsageBrief.serializer(), file))
    }
}
