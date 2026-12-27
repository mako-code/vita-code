package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.LiveWords
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class LiveWordsTest {
    @Test
    fun `the resources say in English what the defaults say`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val defaults = sentences(LiveWords::class.java, LiveWords.English)
        assertEquals(20, defaults.size)
        assertEquals(defaults.toSortedMap(), sentences(LiveWords::class.java, LiveWordsResources { resources }).toSortedMap())
    }
}
