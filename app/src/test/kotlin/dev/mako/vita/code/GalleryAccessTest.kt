package dev.mako.vita.code

import android.graphics.Bitmap
import dev.mako.vita.code.data.KnownPictures
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ThreadKey
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.protocol.MediaSize
import dev.mako.vita.protocol.PictureSource
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.SeenPicture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class GalleryAccessTest : DeletedChatScene() {
    @Test fun `leaving Gallery stops inspecting the rest of the computer's pictures`() = connected { mac, host, _ ->
        val key = ThreadKey(host.id, "t")
        val pictures = List(48) { n ->
            SeenPicture(PictureSource.Output("t", "shot$n", 0), "", "p$n", n.toLong(), n.toLong(), "m", guess = true)
        }
        runBlocking {
            graph.environments.pictures.update(key) { KnownPictures("t", upTo = System.currentTimeMillis(), pictures = pictures) }
        }
        val count = AtomicInteger()
        val reply = CountDownLatch(1)
        mac.answers["assets.createUrl"] = { request ->
            if ("tool-output-image" in request.toString() && count.incrementAndGet() == 1) {
                check(reply.await(15, TimeUnit.SECONDS))
            }
            throw Refusal("AssetWorkspaceAssetNotFoundError", "Not found")
        }
        try {
            until("Home") { sees("The orchard") && on("Home") }
            go("Gallery")
            until("the first picture was requested") { count.get() > 0 }
            back()
            until("the gallery has closed") { sees("The orchard") && !sees("No pictures yet") }
            turn(800)
        } finally {
            reply.countDown()
        }
        elapsed(500)
        assertEquals("a hidden gallery keeps asking for metadata", 1, count.get())
    }

    @Test fun `Gallery remembers the visible day without keeping its pictures open behind Home`() = connected { _, host, _ ->
        val key = ThreadKey(host.id, "t")
        val today = System.currentTimeMillis()
        val image = Bitmap.createBitmap(240, 180, Bitmap.Config.ARGB_8888)
        val pictures = List(8) { day ->
            val at = today - day * 86_400_000L
            val picture = SeenPicture(
                PictureSource.File("t", "/day-$day.png"), "day-$day.png", "p$day", (8 - day).toLong(), at, "m$day",
                size = MediaSize(240, 180), shown = true, said = "On day $day",
            )
            val copy = PictureFiles.copy(app, key, picture.id)
            copy.parentFile!!.mkdirs()
            copy.outputStream().use { image.compress(Bitmap.CompressFormat.PNG, 100, it) }
            picture
        }
        image.recycle()
        runBlocking {
            graph.environments.pictures.update(key) { KnownPictures("t", upTo = today, pictures = pictures.reversed()) }
        }
        until("Home") { on("Home") }
        go("Gallery")
        until("the newest day") { hears("day-0.png") }
        scroll(activity.window.decorView.height * 1.6f)
        turn(1_000)
        fun days() = spoken().filter { it.startsWith("day-") }
        val visible = days()
        assertTrue("another day: $visible", visible.isNotEmpty() && visible.none { it.startsWith("day-0.") })
        go("Home")
        until("the inactive pictures have been released") { on("Home") && !sees("day-") }
        go("Gallery")
        until("the wall is drawn again") { days().isNotEmpty() }
        assertEquals("the same pictures after returning", visible, days())
        go("Gallery")
        until("reselecting goes to the top") { hears("day-0.png") }
    }

    @Test fun `a local thumbnail and its viewer honor a change of access even while open`() = connected { mac, host, _ ->
        val key = ThreadKey(host.id, "t")
        val picture = SeenPicture(
            PictureSource.File("t", "/page.png"), "page.png", "p", 1, 1, "m",
            size = MediaSize(360, 720), shown = true, said = "A page of fruit",
        )
        val copy = PictureFiles.copy(app, key, picture.id)
        copy.parentFile!!.mkdirs()
        copy.outputStream().use { Bitmap.createBitmap(360, 720, Bitmap.Config.ARGB_8888).compress(Bitmap.CompressFormat.WEBP_LOSSY, 85, it) }
        runBlocking {
            graph.environments.pictures.update(key) { KnownPictures("t", upTo = System.currentTimeMillis(), pictures = listOf(picture)) }
        }
        val all = mac.scopes
        fun grant(read: Boolean, permission: Scope = Scope.FilesystemRead) {
            mac.scopes = if (read) all else all - permission.wire
            mac.away = true
            until("disconnected") { host.link.value != Link.Online }
            mac.away = false
            host.wake()
            until("access updated") { host.link.value == Link.Online && host.scopes.value?.contains(permission.wire) == read }
        }
        until("Home") { sees("The orchard") && on("Home") }
        go("Gallery")
        val tile = "page.png, A page of fruit"
        until("the saved picture") { sees(tile) }
        tap(words().first { it.startsWith(tile) })
        until("viewer") { hears("Close") && hears("Save") && !hears(tile) }
        grant(false)
        until("closed viewer and no accessible thumbnail", 4_000) { !hears("Save") && !sees(tile) && sees("Image unavailable") }
        assertTrue("the picture should work again when allowed", copy.isFile)
        grant(true)
        until("access restored") { sees(tile) && !sees("Image unavailable") }
        grant(false, Scope.OrchestrationRead)
        until("the conversation is private again", 3_000) { !hears(tile) && hears("can’t read chats") }
        grant(true, Scope.OrchestrationRead)
        until("chat access restored") { hears(tile) && !hears("can’t read chats") }
        back()
        follow("vitacode://threads/${host.id}/t")
        tap("Chat gallery")
        tap("Gallery")
        until("this chat’s gallery") { hears("Gallery") && hears("The orchard") }
        grant(false, Scope.OrchestrationRead)
        until("no access in a single chat either") { hears("can’t read chats") && !hears(tile) }
        shot("gallery-access")
        back()
        until("can leave the gallery") { !hears("can’t read chats") }
    }
}
