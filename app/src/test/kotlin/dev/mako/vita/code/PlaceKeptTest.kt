package dev.mako.vita.code

import android.app.Activity
import android.app.Application
import android.os.Bundle
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.ReadPlace
import dev.mako.vita.code.data.ReadPlaces
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import java.io.File
import kotlin.math.abs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotSame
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
    private fun Phone.file() = File(app.filesDir, "places.json")

    private fun Phone.savedPlace(environmentId: String): ReadPlace? {
        val once = CoroutineScope(Job())
        return try { ReadPlaces(file(), once).of(environmentId, "long") } finally { once.cancel() }
    }

    /**
     * [Phone.kill] makes only the screens anew, and the process goes on with all it had in memory. So the places are read from
     * their file again as the next screen begins: after the old one has said its last word, and before the new one asks for one.
     */
    private fun Phone.forgetsPlaces() = app.registerActivityLifecycleCallbacks(object : Application.ActivityLifecycleCallbacks {
        override fun onActivityPreCreated(activity: Activity, savedInstanceState: Bundle?) {
            app.unregisterActivityLifecycleCallbacks(this)
            graph.javaClass.getDeclaredField("places").apply { isAccessible = true }.set(graph, ReadPlaces(file(), app.scope))
        }
        override fun onActivityCreated(activity: Activity, savedInstanceState: Bundle?) = Unit
        override fun onActivityStarted(activity: Activity) = Unit
        override fun onActivityResumed(activity: Activity) = Unit
        override fun onActivityPaused(activity: Activity) = Unit
        override fun onActivityStopped(activity: Activity) = Unit
        override fun onActivitySaveInstanceState(activity: Activity, outState: Bundle) = Unit
        override fun onActivityDestroyed(activity: Activity) = Unit
    })

    @Test fun `also when Android has ended the app meanwhile, from what it had saved`() = phone { mac, _ ->
        val host = graph.environments.connections.value!!.first()
        comesBack(mac) { _ ->
            // Android tells nobody that it ends an app, so the place has to be saved once the app is out of sight.
            leave()
            until("the place is saved") { savedPlace(host.id).let { it != null && it.lines.isNotEmpty() && it == graph.places.of(host.id, "long") } }
            come()
            val inMemory = graph.places
            forgetsPlaces(); remakes = true; kill()
            assertNotSame("the places come from the file", inMemory, graph.places)
        }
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
