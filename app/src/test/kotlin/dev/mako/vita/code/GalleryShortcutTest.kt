package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A gallery never depends on a running agent or on a picture already in memory. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w320dp-h640dp-320dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GalleryShortcutTest {
    @Test fun `the navigation gallery and chat gallery are reachable at twice the text size`() = StandInMac().use { mac ->
        val title = "Planning a weekend in the mountains"
        val answer = "The map is ready."
        Talk(mac, "t", title).apply { turn("Plan the route", answer); tell() }
        with(Phone()) {
            try {
                val host = join(mac)
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Light
                text(2f)
                until("Home") { sees(title) }
                turn(600)
                shot("gallery-home-narrow")
                assertTrue("no Gallery button in the Home title", "Gallery" !in words())
                places()
                assertTrue("Gallery is in the navigation menu", "Gallery" in spoken())
                shot("gallery-navigation-narrow")
                tap("Gallery")
                until("all chats") { sees("No pictures yet") || sees("Look through older chats") }
                back()
                until("the same Home page") { sees(title) && !sees("No pictures yet") }
                ctrl(KeyEvent.KEYCODE_K)
                until("search") { sees("Find anything") }
                for (query in listOf("pictures", "gallery")) {
                    type(query)
                    until("gallery matches $query") { query in spoken() && "Gallery" in spoken() }
                    assertTrue(spoken().toString(), spoken().count { it == "Gallery" } == 1)
                }
                tap("Gallery")
                until("the gallery from search") { sees("No pictures yet") }
                back()
                until("Home after search") { sees(title) && !sees("No pictures yet") }
                follow("vitacode://threads/${host.id}/t")
                until("the quiet chat") { sees(answer) }
                turn(600)
                shot("gallery-chat-narrow")
                // The name needs the room here, so the gallery is among the tools.
                assertFalse("Chat gallery" in words())
                tap("Chat tools")
                until("the tools") { "Gallery" in words() }
                tap("Gallery")
                until("this chat only") { sees("No pictures yet") && sees(title) }
                shot("gallery-empty-narrow")
                back()
                until("the same chat") { sees(answer) && !sees("No pictures yet") }
                assertFalse(sees("Look through older chats"))
                tap(title)
                until("the same action in the thread menu") { "Gallery" in words() }
            } finally {
                end()
            }
        }
    }

    @Test fun `older chats have one clearly labelled action including the count at twice the text size`() = StandInMac().use { mac ->
        repeat(2) { mac.thread("old$it", """{"title":"The garden $it","latestRunCompletedAt":"2024-01-01T10:00:00Z"}""") }
        with(Phone()) {
            try {
                join(mac)
                graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
                text(2f)
                until("Home") { sees("The garden") && on("Home") }
                go("Gallery")
                val look = "Look through older chats"
                until("the older chats") { hears(look) }
                turn(600)
                shot("gallery-older-narrow")
                val actions = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = true) }
                    .filter { node -> node.config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == look } }
                val button = actions.single()
                assertTrue(button.config.getOrNull(SemanticsActions.OnClick)?.action != null)
                assertTrue(button.config.getOrNull(SemanticsProperties.StateDescription) == "2")
                tap(look)
                until("no older chats left") { hears("No pictures yet") && !hears(look) }
            } finally {
                end()
            }
        }
    }
}
