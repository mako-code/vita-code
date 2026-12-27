package dev.mako.vita.code

import android.view.KeyEvent
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileAccessTest {
    @Test fun `withdrawing file access removes the open search and file actions, and restores them on grant`() = StandInMac().use { mac ->
        mac.answers["projects.listEntries"] = { json("""{"entries":[{"path":"Cart.kt","kind":"file"}]}""") }
        mac.answers["projects.searchEntries"] = { json("""{"entries":[{"path":"Checkout.kt","kind":"file"}]}""") }
        mac.answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
        mac.answers["projects.readFile"] = { json("""{"relativePath":"Cart.kt","contents":"class Cart"}""") }
        withTestPhone {
            val host = join(mac)
            val all = mac.scopes
            fun grant(read: Boolean) {
                mac.scopes = if (read) all else all - Scope.FilesystemRead.wire
                mac.away = true
                until("lost connection") { host.link.value != Link.Online }
                mac.away = false
                host.wake()
                until("permissions after reconnect") { host.link.value == Link.Online && host.scopes.value?.contains(Scope.FilesystemRead.wire) == read }
            }
            workspace.fromMain.open(Route.Files(host.id, "/shop"))
            until("folder contents") { sees("Cart.kt") }
            tap("Search files")
            type("Checkout")
            until("matches") { sees("Checkout.kt") }
            val searches = mac.asked("projects.searchEntries").size
            grant(false)
            until("the reason is visible") { sees("may not read files") }
            turn(500)
            assertFalse(sees("Search files"))
            assertFalse(sees("Checkout.kt"))
            assertEquals(searches, mac.asked("projects.searchEntries").size)
            grant(true)
            until("the folder opens again") { sees("Cart.kt") }
            tap("Cart.kt")
            until("file contents") { sees("class Cart") }
            ctrl(KeyEvent.KEYCODE_F)
            until("file search") { sees("Find in this file") }
            grant(false)
            until("the reason is visible") { sees("may not read files") }
            turn(500)
            assertFalse("a denied file has no search: ${words()}", sees("Find in this file"))
            assertFalse(sees("class Cart"))
            assertFalse(sees("More"))
            ctrl(KeyEvent.KEYCODE_F)
            assertFalse(sees("Find in this file"))
            mac.answers["projects.readFile"] = { json("""{"relativePath":"Cart.kt","contents":"class NewCart"}""") }
            grant(true)
            until("the file loads again") { sees("class NewCart") }
            assertTrue("the user can browse again", sees("More"))
            tap("More")
            tap("Copy")
            until("copy menu") { sees("Contents") }
            grant(false)
            until("the file closes") { sees("may not read files") }
            turn(800)
            assertFalse("Copy remained open after losing access", sees("Contents"))
        }
    }
}
