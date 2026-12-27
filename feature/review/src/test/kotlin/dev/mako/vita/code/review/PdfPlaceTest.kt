package dev.mako.vita.code.review

import android.app.Application
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.review.file.PdfPlace
import dev.mako.vita.code.review.file.PdfView
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** A long document goes on where it was read, also from another download of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class, shadows = [LongDocument::class, LongDocument.Sheet::class])
class PdfPlaceTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun `another transfer keeps the page, the place in it and the size`() {
        val files: List<File> = listOf("first.pdf", "second.pdf").map(folder::newFile)
        val place = PdfPlace(1, 0.5f, zoom = 2.2f)
        OnePage().use { page ->
            var round by mutableIntStateOf(0)
            page.show { key(round) { PdfView(files[round], name = "plan.pdf", place = place) } }
            for (next in files.indices) {
                round = next
                page.until { "Page 2 of 2" in page.words() }
                page.turn(120)
                assertEquals("transfer $next", 1, place.page)
                assertEquals("transfer $next", 0.5f, place.part, 0.01f)
                assertEquals(2.2f, place.zoom, 0f)
            }
            // The page, the search and the way out stand together.
            val words = page.words()
            assertTrue("$words", say(R.string.review_position, "2", "2") in words && say(R.string.review_find_in_document) in words && say(R.string.review_open_elsewhere) in words)
        }
    }
}
