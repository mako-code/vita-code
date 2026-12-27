package dev.mako.vita.code

import android.icu.text.MeasureFormat
import android.icu.util.Measure
import android.icu.util.MeasureUnit
import android.text.format.DateFormat
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.ago
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A new phone, on which nobody has chosen a language. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FirstLanguageTest {
    /** The page, the messages of the core, and what Java writes dates and numbers in. */
    private fun speaks(language: String, weekday: String) = with(Phone()) {
        assertEquals("nobody chose it", Language.System, graph.prefs[DevicePrefs.language])
        assertEquals("the page", language, activity.resources.configuration.locales[0].language)
        assertEquals("messages of the app", language, Language.resources.configuration.locales[0].language)
        assertEquals("dates and numbers", language, Locale.getDefault().language)
        assertEquals("a length of time", MeasureFormat.getInstance(Locale.forLanguageTag(language), MeasureFormat.FormatWidth.NARROW).format(Measure(12, MeasureUnit.MINUTE)), ago(0, 12 * 60_000))
        assertEquals(weekday, java.time.DayOfWeek.TUESDAY.getDisplayName(java.time.format.TextStyle.FULL, Locale.getDefault()))
        assertEquals("a pattern of the same language", DateFormat.getBestDateTimePattern(Locale.forLanguageTag(language), "d"), DateFormat.getBestDateTimePattern(Locale.getDefault(), "d"))
        end()
    }

    @Test @Config(qualifiers = "de-rDE-w411dp-h891dp-420dpi") fun `German`() = speaks("de", "Dienstag")
    @Test @Config(qualifiers = "ja-rJP-w411dp-h891dp-420dpi") fun `Japanese`() = speaks("ja", "火曜日")
    @Test @Config(qualifiers = "nl-rNL-w411dp-h891dp-420dpi") fun `Dutch has no words, so everything is English`() = speaks("en", "Tuesday")
}
