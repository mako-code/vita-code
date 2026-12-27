package dev.mako.vita.code

import android.view.KeyEvent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

/** What the field with the cursor is for. */
private fun Phone.field(): String? = stops().firstOrNull { it.config.getOrNull(SemanticsProperties.Focused) == true && it.config.getOrNull(SemanticsActions.SetText) != null }?.config?.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()

/** Writes where the cursor is. */
private fun Phone.write(text: String) {
    stops().first { it.config.getOrNull(SemanticsProperties.Focused) == true && it.config.getOrNull(SemanticsActions.SetText) != null }.config[SemanticsActions.SetText].action!!(AnnotatedString(text)); turn(200)
}

private const val InChat = "Find in this thread"
private const val InFile = "Find in this file"

class FindKeyPhoneTest : SendStays() {
    @Test fun `on a phone Ctrl and F looks through what is open, and with Shift through all threads`() = phone { mac, _ ->
        mac.answers["projects.readFile"] = { json("""{"relativePath":"a.txt","contents":"one\nneedle here\nthree\nanother NEEDLE\n","truncated":false,"byteLength":42}""") }
        mac.answers["filesystem.getMetadata"] = { json("""{"entries":[{"path":"/Users/sam/shop/a.txt","kind":"file"}]}""") }
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(900)
        val threads = field(); assertTrue("the threads on Home: $threads", threads != null && threads != InChat); back(900)
        follow("vitacode://threads/${mac.id}/t"); until("the chat") { hears("The list.") }; turn(900)
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(700); assertEquals(InChat, field())
        back(700); assertFalse(sees(InChat))
        workspace.fromMain.open(Route.File(mac.id, "/Users/sam/shop", "a.txt", "t")); until("the file") { sees("needle here") || draws("needle here") || workspace.front is Route.File }; turn(1_500)
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(700); assertEquals(InFile, field())
        write("needle"); until("both lines") { hears("1 of 2") }
        tap("Next"); until("the second") { hears("2 of 2") }; tap("Next"); until("and round") { hears("1 of 2") }
        assertTrue("again it only takes the cursor there", ctrl(KeyEvent.KEYCODE_F)); turn(400); assertEquals(InFile, field())
        back(700); assertFalse(sees(InFile)); back(900); back(900)
        go("Settings"); turn(900); assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(500)
        assertEquals("the settings are a list as well", "Search settings", field()); assertEquals(Place.Settings, workspace.place)
    }
}

@Config(sdk = [35], qualifiers = "w1100dp-h800dp-land-mdpi")
class FindKeyBesideTest : SendStays() {
    @Test fun `beside each other the one that somebody is in is searched`() = phone { mac, _ ->
        follow("vitacode://threads/${mac.id}/t"); until("the chat") { hears("The list.") }; turn(1_200)
        val hand = Hand(this)
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(700); assertEquals("what has just opened", InChat, field()); back(700)
        val row = stops().first { it.boundsInRoot.right < 460f && "Smooth chats list" in it.says() }.boundsInRoot
        // Beside the words of a row, where nothing happens but that somebody is there.
        hand.swipe(row.center, row.center + Offset(0f, 60f)); turn(900)
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(900)
        val list = field(); assertTrue("the list: $list", list != null && list != InChat); back(900)
        // Writing in the bar of the chat is being in the chat.
        stops().last { SemanticsActions.SetText in it.config }.let { hand.tap(it.boundsInRoot.center) }; turn(500)
        assertTrue(ctrl(KeyEvent.KEYCODE_F)); turn(700); assertEquals(InChat, field()); back(700)
        assertTrue(ctrl(KeyEvent.KEYCODE_F, shift = true)); turn(900); assertEquals("all threads have a key of their own", list, field())
    }
}
