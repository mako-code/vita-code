package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.HomeWords
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class HomeWordsTest {
    @Test
    fun `the resources say in English what the defaults say`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val defaults = object : HomeWords {}
        val spoken = HomeWordsResources { resources }
        val said = sentences(HomeWords::class.java, defaults)
        assertTrue(said.size >= 19)
        assertEquals(said.toSortedMap(), sentences(HomeWords::class.java, spoken).toSortedMap())
        assertEquals(listOf(defaults.inMinutes(1), defaults.inHours(1), defaults.inDays(1)), listOf(spoken.inMinutes(1), spoken.inHours(1), spoken.inDays(1)))
    }
}
