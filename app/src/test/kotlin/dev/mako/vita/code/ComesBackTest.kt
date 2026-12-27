package dev.mako.vita.code

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.ui.Place
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

// Android makes the screen anew, or ends the app and starts it again. Whoever was in a chat is in it afterwards.

class ScreenMadeAnewTest : SendStays() {
    @Test fun `a screen that is made anew has the pages it had, in their order`() = phone { _, _ ->
        val host = graph.environments.connections.value!!.first()
        follow("vitacode://threads/${host.id}/t"); until("the chat") { hears("The list.") }; turn(800)
        type("Half written"); turn(300); remakes = true
        activity.recreate(); turn(1_500)
        assertEquals("made anew once", 1, remade)
        assertEquals("t", (workspace.front as? Route.Thread)?.threadId); assertTrue("${spoken()}", hears("The list.") && hears("Half written"))
        workspace.fromMain.open(Route.Review(host.id, "t")); turn(900); activity.recreate(); turn(1_500)
        assertEquals(Route.Review(host.id, "t"), workspace.front)
        back(900); assertEquals("t", (workspace.front as? Route.Thread)?.threadId)
        back(900); assertEquals(null, workspace.front); assertEquals(Place.Home, workspace.place)
        activity.recreate(); turn(900); assertEquals("a page that was closed stays closed", null, workspace.front)
    }
}

class PlaceInChatKeptTest : SendStays() {
    @Test fun `the place in the chat, the words and the keyboard are as they were`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        val talk = LongTalk(mac, turns = 14, window = 12, page = 2, id = "long"); talk.listens()
        follow("vitacode://threads/${host.id}/long"); until("the chat") { sees("a13x1") }; turn(1_200)
        fun field() = stops().last { SemanticsActions.SetText in it.config }
        fun marks() = Regex("\\b[aq]\\d+(x\\d+)?\\b").let { mark -> stops().mapNotNull { stop -> mark.find(stop.says())?.value?.let { it to stop.boundsInRoot.top } }.filter { it.second > 200f }.toMap() }
        keyboard(1_000); turn(400); field().config[SemanticsActions.OnClick].action!!(); turn(300); type("Half written"); turn(300)
        assertEquals("somebody writes", true, field().config.getOrNull(SemanticsProperties.Focused))
        scroll(-1_800f); turn(900)
        val before = marks(); assertTrue("somebody reads further up: $before", before.isNotEmpty() && "a13x1" !in before)
        fun same(what: String) {
            until("$what: ${before.keys} are there again", 8_000) { marks().keys.any { it in before } }; turn(600)
            val after = marks(); val both = after.keys.filter { it in before }
            assertTrue("$what: $before, then $after", both.isNotEmpty() && both.all { abs(after.getValue(it) - before.getValue(it)) < 4f })
            assertTrue("$what: ${spoken()}", hears("Half written"))
            assertEquals("$what: whoever was writing goes on", true, field().config.getOrNull(SemanticsProperties.Focused))
        }
        remakes = true
        activity.recreate(); repeat(3) { frame() }; keyboard(1_000); same("made anew by Android")
        assertTrue(CrashLog.goesOn(app, IllegalStateException("a row"))); repeat(6) { frame() }; keyboard(1_000); same("made anew by the conversation"); assertEquals(2, remade)
        CrashLog.rescue = null
        assertTrue(CrashLog.goesOn(app, IllegalStateException("anything else"))); repeat(6) { frame() }; keyboard(1_000); same("made anew after a crash"); assertEquals(3, remade)
        keyboard(0); turn(600); activity.recreate(); turn(1_200)
        assertFalse("nobody was writing", field().config.getOrNull(SemanticsProperties.Focused) == true)
    }
}

/** The shade has a tile for the size of text, so this happens while somebody writes. */
class TextOfThePhoneTest : SendStays() {
    @Test fun `larger and bolder text comes to the chat that is open, and nothing is made anew for it`() = phone { _, _ ->
        val host = graph.environments.connections.value!!.first()
        follow("vitacode://threads/${host.id}/t"); until("the chat") { hears("The list.") }; type("Half written"); turn(900)
        val screen = activity
        fun box() = stops().last { it.says() == "The list." }.boundsInRoot
        /** How dark the words are drawn, all in all. */
        fun ink(): Long {
            val at = box(); val root = activity.window.decorView; val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888).also { root.draw(Canvas(it)) }
            val ground = Color.luminance(picture.getPixel(root.width - 30, at.center.y.toInt()))
            return (at.top.toInt() until at.bottom.toInt()).sumOf { y -> (at.left.toInt() until minOf(at.left.toInt() + 400, root.width)).sumOf { x -> (abs(Color.luminance(picture.getPixel(x, y)) - ground) * 255).toLong() } }
        }
        fun same(what: String) {
            assertSame("$what: the same screen", screen, activity); assertEquals("$what: ${workspace.front}", "t", (workspace.front as? Route.Thread)?.threadId)
            assertTrue("$what: ${spoken()}", hears("The list.") && hears("Half written"))
        }
        val plain = box().height; val thin = ink()
        text(heavier = 300); same("bold"); val bold = ink(); assertTrue("bold words have more ink, $thin then $bold", bold > thin * 1.08)
        text(); same("not bold any more"); assertTrue("$thin then ${ink()}", abs(ink() - thin) < thin * 0.03)
        text(scale = 1.5f); same("large"); assertTrue("large words are taller, $plain then ${box().height}", box().height > plain * 1.2f)
        text(); same("as before"); assertEquals(plain, box().height, 2f)
    }
}

@Config(sdk = [35], qualifiers = "w1000dp-h700dp-mdpi")
class PanesMadeAnewTest : SendStays() {
    @Test fun `pages beside each other and over all of them come back where they lay`() = phone { _, _ ->
        val host = graph.environments.connections.value!!.first(); val chat = Route.Thread(host.id, "t", "Smooth chats list"); val review = Route.Review(host.id, "t")
        workspace.fromList.open(chat); turn(900); workspace.fromMain.open(review); turn(900); remakes = true
        fun lie() = workspace.run { listOf(main, side, over).map { it.open() } }
        assertEquals(listOf(listOf(chat), listOf(review), emptyList()), lie())
        activity.recreate(); turn(1_500); assertEquals(listOf(listOf(chat), listOf(review), emptyList()), lie())
        workspace.fromMain.open(Route.Settings("usage")); turn(900); activity.recreate(); turn(1_500)
        assertEquals(listOf(listOf(chat), listOf(review), listOf(Route.Settings("usage"))), lie())
        // Folded while the app was away, all of it lies on each other.
        org.robolectric.RuntimeEnvironment.setQualifiers("w411dp-h891dp-420dpi"); kill(); turn(1_500)
        assertEquals(listOf(listOf(chat, review, Route.Settings("usage")), emptyList(), emptyList()), lie())
    }
    private fun dev.mako.vita.code.ui.motion.Stage<Route>.open() = layers.filter { !it.leaving }.map { it.screen }
}

class AppEndedAfterSendTest : SendStays() {
    @Test fun `recreating the activity right after Send returns to the chat with the message there once`() = phone { mac, talks ->
        talks.slow = 900
        writeNew("Sent, and then away"); Hand(this).tap(onSend()); turn(500)
        val chat = workspace.front
        assertTrue("$chat", chat is Route.Thread)
        kill(); turn(1_500)
        assertEquals(chat, workspace.front); until("the message is there") { bubbles("Sent, and then away") == 1 }
        assertEquals(1, mac.asked("orchestration.launchThread").distinctBy { it["commandId"].str() }.size)
        type("And one into the open chat"); turn(300); Hand(this).tap(onSend()); turn(60)
        kill(); turn(1_500)
        assertEquals(chat, workspace.front)
        until("the second is delivered") { graph.outbox.entries.value.isEmpty() && mac.asked("message.dispatch").isNotEmpty() }
        until("the second is visible once") { bubbles("And one into the open chat") == 1 }
        val sends = mac.asked("message.dispatch").distinctBy { it["commandId"].str() }
        assertEquals(listOf("And one into the open chat"), sends.map { it["text"].str() })
    }
}
