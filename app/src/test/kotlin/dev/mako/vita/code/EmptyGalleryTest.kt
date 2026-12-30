package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h660dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class EmptyGalleryTest {
    @Test fun `a brand new chat without a first message has an empty gallery`() = StandInMac().use { mac ->
        val title = "A fresh start"
        Talk(mac, "fresh", title).tell()
        with(Phone()) {
            try {
                val computer = join(mac)
                until("Home") { sees(title) }
                follow("vitacode://threads/${computer.id}/fresh")
                until("the conversation") { "Chat tools" in words() }
                tap("Chat tools")
                until("the tools") { "Gallery" in words() }
                tap("Gallery")
                until("a finished empty state", 4_000) { sees(title) && sees("No pictures yet") }
                shot("gallery-new-chat")
                back()
                until("still in the same chat") { "Chat tools" in words() && !sees("No pictures yet") }
            } finally {
                end()
            }
        }
    }

    @Test fun `when an old chat cannot be read the reason is visible and the search can be retried`() = StandInMac().use { mac ->
        val path = "/api/orchestration/threads/old/bounded"
        mac.thread("old", """{"title":"Another season","latestRunCompletedAt":"2024-01-01T10:00:00Z"}""")
        mac.pages[path] = { MockResponse.Builder().code(503).build() }
        with(Phone()) {
            try {
                join(mac)
                until("Home") { on("Home") && sees("Another season") }
                go("Gallery")
                val button = "Look through older chats"
                until("older chats") { hears(button) }
                tap(button)
                until("the search finished") { mac.visits.any { it.url.encodedPath == path } && hears(button) && !sees("Looking through chats") }
                assertTrue(spoken().toString(), hears("Some chats couldn’t be opened"))
                shot("gallery-older-retry")
                mac.pages.remove(path)
                tap(button)
                until("caught up") { hears("No pictures yet") && !hears(button) && !hears("Some chats couldn’t be opened") }
            } finally { end() }
        }
    }

    @Test fun `asking to check old chats does not keep using the network in the background`() = StandInMac().use { mac ->
        val count = AtomicInteger()
        val reply = CountDownLatch(1)
        repeat(3) { n ->
            mac.thread("old$n", """{"title":"Spring $n","latestRunCompletedAt":"2024-01-01T10:00:00Z"}""")
            mac.pages["/api/orchestration/threads/old$n/bounded"] = {
                if (count.incrementAndGet() == 1) check(reply.await(15, TimeUnit.SECONDS))
                MockResponse.Builder().code(503).build()
            }
        }
        with(Phone()) {
            try {
                join(mac)
                until("Home") { on("Home") && sees("Spring") }
                go("Gallery")
                tap("Look through older chats")
                until("first request") { count.get() > 0 }
                leave()
                reply.countDown()
                elapsed(550)
                assertEquals(1, count.get())
                come()
                until("can choose again") { hears("Look through older chats") }
                assertEquals(1, count.get())
            } finally {
                reply.countDown()
                end()
            }
        }
    }
}
