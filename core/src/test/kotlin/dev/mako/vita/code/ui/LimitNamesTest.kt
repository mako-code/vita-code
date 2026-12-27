package dev.mako.vita.code.ui

import dev.mako.vita.protocol.LimitPoolWindow
import dev.mako.vita.protocol.LimitWindow
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LimitNamesTest {
    private fun name(kind: String, label: String) = LimitWindow("x", kind, label).name(RuntimeEnvironment.getApplication().resources)
    private fun word(kind: String, label: String) = LimitPoolWindow("x", kind, label, emptyList(), 50, null, null, emptyList()).word(RuntimeEnvironment.getApplication().resources)

    @Test @Config(qualifiers = "de")
    fun `the known kinds have words of the app, also behind a model`() {
        assertEquals(listOf("Pro Sitzung", "Pro Woche", "Pro Monat"), listOf(name("session", "Session"), name("weekly", "Weekly"), name("monthly", "Monthly")))
        assertEquals("Claude and GPT · Pro Woche", name("weekly", "Claude and GPT weekly"))
        assertEquals("Go · Pro Sitzung", name("session", "Go session"))
        assertEquals("Opus · Pro Woche", name("weekly", "Opus · Weekly"))
        assertEquals("pro Woche", word("weekly", "Weekly"))
    }

    @Test @Config(qualifiers = "de")
    fun `everything else is called what the computer calls it`() {
        for ((kind, label) in listOf("weekly" to "Opus", "monthly" to "Monthly spend", "session" to "5 hours", "other" to "Weekly", "weekly" to "Biweekly", "weekly" to "")) {
            assertEquals(label, name(kind, label))
            assertEquals(label, word(kind, label))
        }
    }

    @Test
    fun `in English it stays what it was`() = assertEquals(listOf("Session", "Weekly", "weekly"), listOf(name("session", "Session"), name("weekly", "Weekly"), word("weekly", "Weekly")))
}
