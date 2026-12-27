package dev.mako.vita.protocol

import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Test

class IsoMillisTest {
    private fun read(text: String) = runCatching { isoMillis(text) }.getOrElse { it.javaClass }
    private fun java(text: String) = runCatching { Instant.parse(text).toEpochMilli() }.getOrElse { it.javaClass }

    @Test
    fun `reads what servers write as Java does`() {
        for (day in -200_000L..200_000L step 37) {
            val text = Instant.ofEpochMilli(day * 86_400_000 + day * 7_919 % 86_400_000).toString()
            assertEquals(text, java(text), read(text))
        }
    }

    @Test
    fun `leaves every other form to Java, also what is no time`() {
        for (text in listOf(
            "2026-12-22T21:04:05Z", "2026-12-22T21:04:05.123456Z", "2026-12-22T21:04:05.123456789Z", "2026-12-22T21:04:05.678+02:00", "2026-12-22T24:00:00.000Z",
            "2026-02-29T00:00:00.000Z", "2024-02-29T00:00:00.000Z", "1900-02-29T00:00:00.000Z", "2026-04-31T00:00:00.000Z", "2026-13-01T00:00:00.000Z", "2026-00-01T00:00:00.000Z",
            "2026-12-00T00:00:00.000Z", "2026-12-22T23:59:60.000Z", "2026-12-22T21:60:00.000Z", "2026-12-22T21:04:05.6x8Z", "2026-12-22t21:04:05.678z", "0000-01-01T00:00:00.000Z", "", "today",
        )) assertEquals(text, java(text), read(text))
    }
}
