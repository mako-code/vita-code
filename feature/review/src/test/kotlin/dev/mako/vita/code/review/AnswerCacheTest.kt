package dev.mako.vita.code.review

import android.app.Application
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A saved list tells how old it is, whenever it was last looked at. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AnswerCacheTest {
    @get:Rule val folder = TemporaryFolder()
    private val answer = buildJsonObject { put("truncated", JsonPrimitive(true)) }

    @Test fun `reading an answer makes it no younger`() = runBlocking {
        val cache = AnswerCache(folder.root)
        cache.write("list", answer, at = 5)
        repeat(2) { assertEquals(answer to 5L, cache.saved("list")!!.let { it.value to it.at }) }
        assertEquals(answer, cache.read("list"))
        assertNull(cache.saved("other"))
    }

    @Test fun `an answer from an app before this one is still read, without an age`() = runBlocking {
        val cache = AnswerCache(folder.root)
        cache.write("list", answer)
        folder.root.listFiles()!!.single().writeText(answer.toString())
        assertEquals(answer to null, cache.saved("list")!!.let { it.value to it.at })
    }
}
