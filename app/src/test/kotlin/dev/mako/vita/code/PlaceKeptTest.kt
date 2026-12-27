package dev.mako.vita.code

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private fun Phone.marks() = Regex("\\b[aq]\\d+(x\\d+)?\\b").let { mark -> stops().mapNotNull { stop -> mark.find(stop.says())?.value?.let { it to stop.boundsInRoot.top } }.filter { it.second > 100f }.toMap() }

abstract class PlaceKept : SendStays() {
    /** So far somebody goes back each time. */
    internal open val far = 1_500f

    private fun Phone.back(pixels: Float) {
        // Beside a list the chat is the last thing that scrolls.
        val list = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.last { it.layoutInfo.isPlaced && it.config.getOrNull(SemanticsActions.ScrollBy) != null && it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null && it.size.height > activity.window.decorView.height / 3 }
        list.config[SemanticsActions.ScrollBy].action!!(0f, -pixels)
    }

    /** Reads half way in one chat, goes elsewhere with [away], and is there again. */
    internal fun Phone.comesBack(mac: StandInMac, away: Phone.(open: () -> Unit) -> Unit) {
        val host = graph.environments.connections.value!!.first()
        val talk = LongTalk(mac, turns = 14, window = 12, page = 2, id = "long"); talk.listens()
        val open = { follow("vitacode://threads/${host.id}/long") }
        open(); until("the chat") { sees("a13x1") }; turn(1_200)
        repeat(2) { back(far); turn(700) }
        val before = marks(); assertTrue("somebody reads further up: $before", before.isNotEmpty() && "a13x1" !in before)
        away(open)
        until("the chat again") { (workspace.main.top as? Route.Thread)?.threadId == "long" }
        until("${before.keys} are there again", 10_000) { marks().keys.any { it in before } }; turn(900)
        val after = marks(); val both = after.keys.filter { it in before }
        assertTrue("$before, then $after", both.isNotEmpty() && both.all { abs(after.getValue(it) - before.getValue(it)) < 4f })
    }
}

class PlaceKeptAtHomeTest : PlaceKept() {
    @Test fun `whoever goes Home half way comes back to where they had read`() = phone { mac, _ ->
        comesBack(mac) { open -> back(900L); assertEquals(null, workspace.front); turn(1_500); open() }
    }
}

class PlaceKeptWhenEndedTest : PlaceKept() {
    @Test fun `also when Android has ended the app meanwhile`() = phone { mac, _ ->
        comesBack(mac) { _ -> remakes = true; kill() }
    }
}

@Config(sdk = [35], qualifiers = "w1000dp-h700dp-mdpi")
class PlaceKeptBesideListTest : PlaceKept() {
    override val far = 600f

    @Test fun `also beside a list, where another chat takes its place`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        comesBack(mac) { open -> follow("vitacode://threads/${host.id}/t"); until("the other") { hears("The list.") }; turn(900); open() }
    }
}
