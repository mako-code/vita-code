package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.review.ReviewWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ReviewWordsTest {
    @Test
    fun `the resources say in English what the defaults say`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val words = ReviewWordsResources { resources }
        val english = object : ReviewWords {}
        val defaults = sentences(ReviewWords::class.java, english)
        assertTrue(defaults.size > 90)
        assertEquals(defaults.toSortedMap(), sentences(ReviewWords::class.java, words).toSortedMap())
        assertEquals(english.checksFailing(1), words.checksFailing(1))
        assertEquals(english.behindBy(1, "main"), words.behindBy(1, "main"))
    }
}
