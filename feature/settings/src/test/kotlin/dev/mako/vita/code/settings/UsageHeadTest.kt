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
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** What the page says first, for every case there is. It is a Wednesday at noon. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class UsageHeadTest {
    private val zone = TimeZone.getDefault()
    @Before fun utc() { TimeZone.setDefault(TimeZone.getTimeZone("UTC")); Locale.setDefault(Locale.US) }
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))
    @After fun back() = TimeZone.setDefault(zone)

    private val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L
    private val text: Resources get() = RuntimeEnvironment.getApplication().resources

    private fun window(used: Int, resetsIn: Double, id: String = "seven_day", minutes: Int = 10_080, label: String = "Weekly") =
        """{"id":"$id","kind":"${if (minutes > 1_440) "weekly" else "session"}","label":"$label","usedPercent":$used,"resetsAt":"${Instant.ofEpochMilli(now + (resetsIn * hour).toLong())}","windowDurationMins":$minutes}"""

    private fun limits(vararg accounts: Pair<String, String>): List<AccountLimits> {
        val config = """{"providers":[${accounts.joinToString(",") { (name, windows) -> """{"instanceId":"$name","driver":"claudeAgent","enabled":true,"installed":true,"displayName":"$name","auth":{"status":"authenticated","email":"$name@x.dev"},"usageLimits":{"checkedAt":"${Instant.ofEpochMilli(now)}","windows":[$windows]}}""" }}]}"""
        val sources = listOf(LimitSource("mac", "Mac", ServerConfig.of(WireJson.parseToJsonElement(config).obj()!!).limits))
        return limitScene(sources, UsageBook(), UsageBook(), ZoneId.of("UTC"), now) { emptyList() }.limits
    }

    private fun all(vararg accounts: Pair<String, String>, used: Boolean = false) = headOfAll(limits(*accounts), used, now, text)
    private val room = "Home" to window(5, 70.0)

    @Test fun `it runs out before it is given back`() {
        assertEquals(UsageHead("Work is empty tomorrow", "At this pace, 2 days before it resets"), all(room, "Work" to window(80, 72.0)))
        assertEquals("Work is empty on Saturday", all("Work" to window(50, 100.0)).title)
        // An hour after midnight is soon, and not another day.
        assertEquals("Work is empty in 1h 15m", all("Work" to window(80, 1.5 + 2.0, "five_hour", 600, "10 hours")).title.replace(Regex("in .*"), "in 1h 15m"))
    }

    @Test fun `it is empty`() = assertEquals(UsageHead("Work is empty", "Resets in 1d 2h"), all(room, "Work" to window(100, 26.0)))

    @Test fun `little is left, and that lasts`() = assertEquals(UsageHead("Work is running low", "25% left. Lasts until it resets in 5h"), all(room, "Work" to window(75, 5.0)))

    @Test fun `all have room, or the only one has`() {
        assertEquals(UsageHead("All accounts have room", "Lowest: Work, 60% left"), all(room, "Work" to window(40, 60.0)))
        assertEquals(UsageHead("Work has room", "60% left. Resets in 2d 12h"), all("Work" to window(40, 60.0)))
        assertEquals("Lowest: Work, 40% used", all(room, "Work" to window(40, 60.0), used = true).line)
    }

    /** Set in Android, whatever the language usually does. */
    private fun clock(hours: Int) { android.provider.Settings.System.putString(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.System.TIME_12_24, "$hours") }

    @Test fun `times follow the phone's own clock and not the language`() {
        val at = now + 3 * hour
        fun said() = listOf(shortly(at, now), whenIs(now + 26 * hour, now, text, exact = true), moment(at).substringAfterLast(',').trim(), slotName("2026-12-23T15:00:00Z", ZoneId.of("UTC"), long = false), slotName("2026-12-23T15:00:00Z", ZoneId.of("UTC"), long = true))
        clock(24)
        assertEquals("15:00", shortly(at, now))
        assertEquals("a number alone is no time in a sentence", "tomorrow at 14:00", whenIs(now + 26 * hour, now, text, exact = true))
        assertEquals(listOf("15", "Wed 15:00"), listOf(false, true).map { slotName("2026-12-23T15:00:00Z", ZoneId.of("UTC"), it) })
        assertFalse(said().any { "PM" in it })
        val sameDay = limits("Work" to window(88, 35.0)).single().tightest.emptyThenBack(now, text)
        assertEquals("Empty Thu 06:00, resets 23:00", sameDay)
        clock(12)
        assertEquals("3:00\u00a0PM", shortly(at, now))
        Locale.setDefault(Locale.GERMANY)
        assertEquals("3:00\u00a0PM", shortly(at, now).replace('\u202F', '\u00a0'))
        assertTrue(said().toString(), said().all { "PM" in it })
    }

    @Test fun `days and dates as people say them`() {
        fun say(hours: Double, exact: Boolean = false) = whenIs(now + (hours * hour).toLong(), now, text, exact)
        assertEquals("in 39m", say(0.65))
        assertEquals("tomorrow at 2\u00a0AM", say(14.0, exact = true))
        assertEquals("on Sunday", say(96.0))
        assertEquals("on Jan\u00a03", say(24.0 * 11))
        assertEquals(listOf("3:00\u00a0PM", "Sat", "Jan\u00a03"), listOf(3.0, 72.0, 24.0 * 11).map { shortly(now + (it * hour).toLong(), now) })
    }
}
