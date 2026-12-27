package dev.mako.vita.code

import android.content.ComponentCallbacks2
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PairedAssetsTest : DeletedChatScene() {
    private fun link(name: String) = json("""{"relativeUrl":"/pictures/$name","expiresAt":${System.currentTimeMillis() + 600_000},"fileRevision":"1"}""")

    @Test fun `readers rejecting the same image share one renewal`() = connected { mac, host, _ ->
        val assets = graph.assets
        val picture = AssetRef.attachment(host.id, "renew")
        val requests = java.util.concurrent.atomic.AtomicInteger()
        mac.answers["assets.createUrl"] = { link("image-${requests.incrementAndGet()}") }
        runBlocking {
            val original = checkNotNull(assets.link(picture))
            val renewed = checkNotNull(assets.link(picture, original))
            assertTrue(renewed.url.endsWith("/image-2"))
            assertEquals(renewed, assets.link(picture, original))
            assertEquals(renewed, assets.cached(picture))
            assertEquals(2, requests.get())
        }
    }

    @Test fun `a newly paired computer inherits neither the signed links nor the missing files of an old login`() = connected { mac, host, _ ->
        val assets = graph.assets
        val picture = AssetRef.attachment(host.id, "same")
        val missing = AssetRef.projectIcon(host.id, "/shop", null)
        mac.answers["assets.createUrl"] = {
            if (it["resource"].obj()?.get("_tag").str() == "project-favicon") throw Refusal("AssetAttachmentNotFoundError", "Missing")
            link("old")
        }
        runBlocking {
            assertTrue(assets.url(picture).url.endsWith("/old"))
            assertNull(assets.link(missing))
            assertTrue(assets.absent(missing))
            graph.environments.remove(host.id)
        }
        assertNull(assets.cached(picture))
        assertFalse(assets.absent(missing))
        mac.answers["assets.createUrl"] = { link("new") }
        join(mac)
        runBlocking {
            assertTrue(assets.url(picture).url.endsWith("/new"))
            assertTrue(assets.link(missing)?.url?.endsWith("/new") == true)
        }
    }

    @Test fun `a signature that arrives after deletion and restore belongs to neither the new chat nor its cache`() = connected { mac, host, _ ->
        val assets = graph.assets
        val picture = AssetRef.media(host.id, "t", "shot.png")
        val other = AssetRef.media(host.id, "other", "shot.png")
        val asked = CountDownLatch(1)
        val reply = CountDownLatch(1)
        mac.answers["assets.createUrl"] = {
            if (it["resource"].obj()?.get("threadId").str() == "t") {
                asked.countDown()
                check(reply.await(20, TimeUnit.SECONDS))
            }
            link("old")
        }
        val kept = runBlocking { assets.url(other) }
        val late = app.scope.async { runCatching { assets.url(picture) } }
        try {
            until("the computer received the request") { asked.count == 0L }
            mac.remove("t", deleted = true)
            until("the old chat is gone") { !host.mayKeep("t") }
            Talk(mac, "t", "Restored").apply { turn("How many trees?", "Six"); tell() }
            until("the id is live again") { host.mayKeep("t") && host.shell.value.threads["t"]?.title == "Restored" }
        } finally {
            reply.countDown()
        }
        assertTrue(runBlocking { late.await() }.exceptionOrNull() is IOException)
        assertNull(assets.cached(picture))
        assertEquals(kept, assets.cached(other))
        mac.answers["assets.createUrl"] = { link("restored") }
        assertTrue(runBlocking { assets.url(picture) }.url.endsWith("/restored"))
    }

    @Test fun `a reconnect with reduced file access invalidates a signed workspace link and keeps readable attachments`() = connected { mac, host, _ ->
        val file = AssetRef.workspaceFile(host.id, "t", "shop.png")
        val sent = AssetRef.attachment(host.id, "order")
        val assets = graph.assets
        mac.answers["assets.createUrl"] = { link("first") }
        runBlocking { assets.url(file); assets.url(sent) }
        mac.scopes = mac.scopes - Scope.FilesystemRead.wire
        mac.away = true
        until("disconnected") { host.link.value != Link.Online }
        mac.away = false
        host.wake()
        until("reduced grant") { host.link.value == Link.Online && host.scopes.value?.contains(Scope.FilesystemRead.wire) == false }
        assertNull(assets.cached(file))
        val before = mac.asked("assets.createUrl").size
        assertNull(runBlocking { assets.link(file) })
        assertEquals(before, mac.asked("assets.createUrl").size)
        assertTrue(runBlocking { assets.url(sent) }.url.endsWith("/first"))
    }

    @Test fun `memory pressure drops signed links and missing icons but leaving for another app keeps them`() = connected { mac, host, _ ->
        val assets = graph.assets
        val picture = AssetRef.attachment(host.id, "photo")
        val missing = AssetRef.projectIcon(host.id, "/shop", null)
        mac.answers["assets.createUrl"] = {
            if (it["resource"].obj()?.get("_tag").str() == "project-favicon") throw Refusal("AssetAttachmentNotFoundError", "Missing")
            link("first")
        }
        runBlocking {
            val signed = assets.url(picture)
            assertNull(assets.link(missing))
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_UI_HIDDEN)
            assertEquals(signed, assets.cached(picture))
            assertTrue(assets.absent(missing))
            app.onTrimMemory(ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW)
            assertNull(assets.cached(picture))
            assertFalse(assets.absent(missing))
            mac.answers["assets.createUrl"] = { link("second") }
            assertTrue(assets.url(picture).url.endsWith("/second"))
            assertTrue(assets.link(missing)?.url?.endsWith("/second") == true)
        }
    }

    @Test fun `one signing request serves all readers and a late reply cannot refill a cleared cache`() = connected { mac, host, _ ->
        val picture = AssetRef.attachment(host.id, "photo")
        val assets = graph.assets
        val asked = CountDownLatch(1)
        val reply = CountDownLatch(1)
        mac.answers["assets.createUrl"] = {
            asked.countDown()
            check(reply.await(20, TimeUnit.SECONDS))
            link("old")
        }
        val first = app.scope.async { assets.link(picture) }
        val next = try {
            until("signing the picture") { asked.count == 0L }
            List(5) { app.scope.async(start = CoroutineStart.UNDISPATCHED) { assets.url(picture) } }
                .also { assets.clear() }
        } finally {
            reply.countDown()
        }
        runBlocking {
            val result = checkNotNull(first.await())
            next.forEach { assertEquals(result, it.await()) }
            assertEquals(1, mac.asked("assets.createUrl").count { it["resource"].obj()?.get("attachmentId").str() == "photo" })
            assertNull(assets.cached(picture))
            mac.answers["assets.createUrl"] = { link("new") }
            assertTrue(assets.url(picture).url.endsWith("/new"))
        }
    }
}
