package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.RequestWords
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class RequestWordsTest {
    @Test
    fun `the resources say in English what the defaults say`() {
        val resources = RuntimeEnvironment.getApplication().resources
        val defaults = sentences(RequestWords::class.java, object : RequestWords {})
        assertEquals(102, defaults.size)
        assertEquals(defaults.toSortedMap(), sentences(RequestWords::class.java, RequestWordsResources { resources }).toSortedMap())
    }
}
