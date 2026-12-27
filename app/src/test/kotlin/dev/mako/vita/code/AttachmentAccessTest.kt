package dev.mako.vita.code

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import mockwebserver3.MockResponse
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
class AttachmentAccessTest {
    @Test fun `an open attachment and its actions disappear with read access and reload on grant`() = StandInMac().use { mac ->
        val url = "/assets/notes"
        mac.pages[url] = { MockResponse.Builder().body("First line").build() }
        mac.answers["assets.createUrl"] = { json("""{"relativeUrl":"$url","expiresAt":${System.currentTimeMillis() + 600_000}}""") }
        withTestPhone {
            val host = join(mac)
            val all = mac.scopes
            fun grant(read: Boolean) {
                mac.scopes = if (read) all else all - Scope.OrchestrationRead.wire
                mac.away = true
                until("connection dropped") { host.link.value != Link.Online }
                mac.away = false
                host.wake()
                until("access refreshed") { host.link.value == Link.Online && host.scopes.value?.contains(Scope.OrchestrationRead.wire) == read }
                turn(600)
            }
            workspace.fromMain.open(Route.Attachment(host.id, "note", "notes.txt", "text/plain", 10))
            until("first attachment") { sees("First line") }
            tap("More")
            until("file menu") { sees("Share") }
            grant(false)
            assertFalse("attachment is still readable", sees("First line"))
            assertFalse("file menu is still open", sees("Share"))
            assertFalse("file actions are still reachable", sees("More"))
            assertTrue("denial is explained", sees("may not read"))
            mac.pages[url] = { MockResponse.Builder().body("Updated line").build() }
            grant(true)
            until("fresh file") { sees("Updated line") }
            assertFalse(sees("First line"))
        }
    }
}
