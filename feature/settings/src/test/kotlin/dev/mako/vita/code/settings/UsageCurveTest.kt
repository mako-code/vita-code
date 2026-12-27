package dev.mako.vita.code.settings

import android.content.res.Resources
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.LimitReading
import dev.mako.vita.protocol.LimitSource
import dev.mako.vita.protocol.LimitStory
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.UsageBook
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.util.Locale
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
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

/** What the curve shows, for every kind of limit. It is a Wednesday at noon. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS")
class UsageCurveTest {
    @Before fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(File(RuntimeEnvironment.getApplication().filesDir, "prefs.json"), CoroutineScope(Dispatchers.Unconfined)))

    private val now = Instant.parse("2026-12-23T12:00:00Z").toEpochMilli()
    private val hour = 3_600_000L

    private fun limit(used: Double, resetsIn: Double, minutes: Int = 10_080, readings: List<LimitReading> = emptyList()): UsageLimit {
        val config = """{"providers":[{"instanceId":"a","driver":"claudeAgent","enabled":true,"installed":true,"displayName":"a","auth":{"status":"authenticated","email":"a@x.dev"},"usageLimits":{"checkedAt":"${Instant.ofEpochMilli(now)}","windows":[
            {"id":"w","kind":"${if (minutes > 1_440) "weekly" else "session"}","label":"Weekly","usedPercent":$used,"resetsAt":"${Instant.ofEpochMilli(now + (resetsIn * hour).toLong())}","windowDurationMins":$minutes}]}}]}"""
        return limitScene(listOf(LimitSource("mac", "Mac", ServerConfig.of(WireJson.parseToJsonElement(config).obj()!!).limits)), UsageBook(), UsageBook(), ZoneId.of("UTC"), now) { readings }.limits.single().tightest
    }

    private fun story(used: Double, resetsIn: Double, minutes: Int = 10_080, readings: List<LimitReading> = emptyList()): LimitStory = limit(used, resetsIn, minutes, readings).story!!
    private fun curve(story: LimitStory) = CurveOf.story(story, now, showUsed = false)

    @Test fun `the line never leaves what was read`() {
        val resets = now + 72 * hour
        // Hours before now, and what was used. It falls in steps, and once it was given back in between.
        val steps = listOf(90 to 2.0, 80 to 2.0, 79 to 40.0, 60 to 40.0, 40 to 41.0, 39 to 78.0, 10 to 78.0)
        val all = curve(story(80.0, 72.0, readings = steps.map { (ago, used) -> LimitReading(now - ago * hour, used, resets) }))
        val past = all.take(CurveOf.Points)
        assertTrue("it only falls", past.zipWithNext().all { (a, b) -> b <= a + 1e-6 })
        assertEquals(1f, past.first(), 1e-4f)
        assertEquals(0.2f, past.last(), 1e-4f)
        val back = curve(story(10.0, 72.0, readings = listOf(LimitReading(now - 50 * hour, 90.0, resets), LimitReading(now - 48 * hour, 0.0, resets)))).take(CurveOf.Points)
        assertTrue("nor when it jumps up", back.all { it in 0.1f..1f } && back.last() > 0.89f)
    }

    @Test fun `empty before the reset has a ring at that time, and what lasts ends at the reset`() {
        val out = story(80.0, 72.0)
        val all = curve(out)
        assertEquals(1f, all[CurveOf.Ring])
        assertEquals(0f, all[CurveOf.End])
        // 80 % in 4 days, so the last 20 % take one more.
        assertEquals(5 / 7f, all[CurveOf.EndAt], 0.001f)
        assertTrue("sooner with much use, later with little", all[CurveOf.LowAt] < all[CurveOf.EndAt] && all[CurveOf.HighAt] > all[CurveOf.EndAt])
        val lasts = curve(story(20.0, 72.0))
        assertEquals(0f, lasts[CurveOf.Ring])
        assertEquals(1f, lasts[CurveOf.EndAt])
        assertEquals(0.65f, lasts[CurveOf.End], 0.001f)
        assertEquals("the light is as wide as the forecast is unsure", lasts[CurveOf.High] - lasts[CurveOf.Low], (story(20.0, 72.0).forecast!!.let { it.best - it.worst }).toFloat(), 0.001f)
    }

    @Test fun `empty, full, and only just begun`() {
        val empty = curve(story(100.0, 40.0))
        assertEquals("the ring stands at now", empty[CurveOf.Now], empty[CurveOf.EndAt], 0.001f)
        assertEquals("and nothing lies ahead", 0f, empty[CurveOf.Ahead] + empty[CurveOf.Cone])
        val full = curve(story(0.0, 100.0))
        assertEquals("what nobody uses stays", listOf(1f, 1f, 1f, 0f, 0f), listOf(full[CurveOf.Ahead], full[CurveOf.EndAt], full[CurveOf.End], full[CurveOf.Cone], full[CurveOf.Ring]))
        assertFalse("some minutes are no curve", story(1.0, 167.7).drawn)
        assertTrue(story(3.0, 160.0).drawn && story(0.0, 167.7).drawn)
        assertNull("without a reset there is no time to draw", limit(30.0, -2.0).story)
    }

    @Test fun `a row says why its number is amber`() {
        val text: Resources = RuntimeEnvironment.getApplication().resources
        Locale.setDefault(Locale.US)
        val row = limit(60.0, 96.0).emptyThenBack(now, text)
        assertEquals("Empty Fri, resets Sun", row)
        // 16 hours from now it is tomorrow.
        assertEquals("Empty Thu, resets Sun", limit(82.0, 95.0).emptyThenBack(now, text))
        assertNull("what lasts needs no word", limit(20.0, 72.0).emptyThenBack(now, text))
        assertNull("nor what is empty already", limit(100.0, 72.0).emptyThenBack(now, text))
        assertNull("minutes before the reset are no reason", limit(57.5, 72.0).emptyThenBack(now, text))
        val sameDay = limit(99.0, 20.5).emptyThenBack(now, text)!!
        assertFalse("not the same day twice: $sameDay", Regex("Empty (\\S+), resets \\1").matches(sameDay))
    }
}
