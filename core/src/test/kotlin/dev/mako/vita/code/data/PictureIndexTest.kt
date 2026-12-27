package dev.mako.vita.code.data

import android.app.Application
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.SeenPicture
import java.io.File
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class PictureIndexTest {
    private val app = RuntimeEnvironment.getApplication()
    private val picture = SeenPicture(PictureSource.Web("https://example.test/fruit.png"), "fruit.png", "one", 1, 100, "answer")
    private fun saved(id: String) = KnownPictures(id, pictures = listOf(picture))
    private fun index() = PictureIndex(app, examples = false)

    @Test fun `a saved preview takes precedence over a stale missing flag only in its own chat`() = runBlocking {
        val here = ThreadKey("orchard", "first")
        val other = here.copy(threadId = "second")
        val missing = mapOf(picture.id to System.currentTimeMillis())
        val first = index()
        for (chat in listOf(here, other)) first.update(chat) { saved(chat.threadId).copy(lost = missing) }
        PictureFiles.copy(app, here, picture.id).apply {
            parentFile!!.mkdirs()
            writeBytes("RIFF....WEBP".toByteArray())
        }
        val again = index()
        again.recall(here)
        again.recall(other)
        val known = again.known.value!!
        assertFalse(known.getValue(here).isLost(picture.id))
        assertTrue(known.getValue(other).isLost(picture.id))
    }

    @Test fun `a legacy name belongs to the id inside it and only that id`() = runBlocking {
        val key = ThreadKey("orchard", "part/name")
        val other = key.copy(threadId = "part?name")
        val folder = PictureFiles.known(app, key.environmentId).apply { mkdirs() }
        val old = File(folder, "part_name.json").apply {
            writeText(Json.encodeToString(KnownPictures.serializer(), saved(key.threadId)))
        }
        val shelf = index()
        shelf.recall(other)
        assertNull(shelf.known.value?.get(other))
        shelf.forget(other)
        assertTrue(old.isFile)
        shelf.recall(key)
        assertFalse(old.exists())
        assertEquals(saved(key.threadId), shelf.known.value?.get(key))
        shelf.update(other) { saved(other.threadId) }
        val next = index()
        next.recall(other)
        next.recall(key)
        assertEquals(setOf(key, other), next.known.value?.keys)
        next.forget(key)
        assertEquals(setOf(other), next.known.value?.keys)
        val again = index()
        again.recall(key)
        again.recall(other)
        assertEquals(setOf(other), again.known.value?.keys)
    }

    @Test fun `the gallery can stay closed while a deletion removes all its copies`() = runBlocking {
        val key = ThreadKey("orchard", "trees")
        val other = key.copy(threadId = "flowers")
        val second = key.copy(environmentId = "other")
        val keys = listOf(key, other, second)
        fun copy(chat: ThreadKey) = PictureFiles.copy(app, chat, picture.id)
        val first = index()
        for (chat in keys) {
            first.update(chat) { saved(chat.threadId) }
            copy(chat).apply { parentFile!!.mkdirs(); writeText("thumbnail") }
        }
        val old = File(PictureFiles.copies(app, key.environmentId), copy(key).name).apply { writeText("old") }
        val closed = index()
        closed.forget(key)
        assertFalse(copy(key).exists())
        assertFalse(old.exists())
        assertTrue(copy(other).isFile)
        assertTrue(copy(second).isFile)
        for (chat in keys) closed.recall(chat)
        assertEquals(setOf(other, second), closed.known.value?.keys)
        closed.forget(key.environmentId)
        assertEquals(setOf(second), closed.known.value?.keys)
        assertFalse(copy(other).exists())
        assertTrue(copy(second).exists())
    }

    @Test fun `offline thumbnails migrate and a late download cannot undo unpairing`() = runBlocking {
        LogComputer().use { mac ->
            LogPhone(mac, app.cacheDir).use { phone ->
                val host = phone.connection
                val key = ThreadKey(host.id, "trees")
                val target = PictureFiles.copy(app, key, picture.id)
                val old = File(PictureFiles.copies(app, host.id), target.name).apply { parentFile!!.mkdirs(); writeText("old") }
                val shelf = index()
                val read = ThreadRead(host, key.threadId)
                assertTrue(shelf.hasCopy(read, target))
                assertEquals("old", target.readText())
                assertFalse(old.exists())
                val unfinished = File(app.cacheDir, "download").apply { writeText("new") }
                host.forget()
                shelf.forget(host.id)
                assertFalse(shelf.finishCopy(read, unfinished, target))
                assertFalse(target.exists())
            }
        }
    }
}
