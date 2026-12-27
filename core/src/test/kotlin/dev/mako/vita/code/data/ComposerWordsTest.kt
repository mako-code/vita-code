package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.ComposerWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComposerWordsTest {
    private val resources get() = RuntimeEnvironment.getApplication().resources

    @Test
    fun `the resources say in English what the defaults say`() {
        val defaults = sentences(ComposerWords::class.java, object : ComposerWords {})
        assertTrue(defaults.size > 50)
        assertEquals(defaults.toSortedMap(), sentences(ComposerWords::class.java, ComposerWordsResources { resources }).toSortedMap())
    }

    @Test
    fun `one of something is not several`() {
        val words = ComposerWordsResources { resources }
        assertEquals(object : ComposerWords {}.filesChanged(1), words.filesChanged(1))
        assertEquals("1 commit ahead", words.commitsAhead(1))
        assertEquals("1 saved reset", words.savedResets(1))
    }
}
