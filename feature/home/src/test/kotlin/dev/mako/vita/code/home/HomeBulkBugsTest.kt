package dev.mako.vita.code.home

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.HomeFrame
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** One refusal among several threads says nothing about the others. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
class HomeBulkBugsTest {
    private class Bulk(val mac: StandInMac, val stage: HomeStage) {
        val said = ArrayList<String>()
        var undo: (() -> Unit)? = null
        val ui = HomeUi()
        val store = HomeStore.of(stage.graph)
        val actions = HomeActions(store, ui, object : Navigator {
            override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
            override fun back() = Unit
            override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
            override fun toast(message: String, action: String?, onAction: () -> Unit) { said += message; undo = onAction.takeIf { action != null } }
        }, HomeFrame(), stage.root, CoroutineScope(Dispatchers.Main))

        fun key(id: String) = "${mac.id}:$id"
        fun draft(id: String) = stage.graph.drafts.open(Drafts.thread(mac.id, id)).apply { setText("Reply to $id") }
    }

    private fun bulk(test: Bulk.() -> Unit): Unit = StandInMac("""{"threadSettlement":true,"threadSnooze":true}""").use { mac ->
        val ids = listOf("one", "two", "three")
        ids.forEach { mac.thread(it, """{"title":"Errand $it"}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val bulk = Bulk(mac, stage)
            stage.until("the threads") { ids.all { bulk.key(it) in bulk.store.snapshot.threads } }
            bulk.test()
        }
    }

    private fun StandInMac.refuses(type: String, id: String) {
        answers[type] = { asked -> if (asked["threadId"].str() == id) throw Refusal("OrchestrationDispatchError", "Not this one") else json("""{"sequence":1}""") }
    }

    @Test
    fun `a refused thread is named beside the Undo of the one that was archived`() = bulk {
        mac.refuses("thread.archive", "two")
        actions.archive(listOf(key("one"), key("two")))
        stage.until("an answer") { said.isNotEmpty() }
        assertEquals("a second message would take the place of the first", listOf("Archived. Could not archive the thread. Not this one"), said)
        checkNotNull(undo) { "No Undo" }.invoke()
        stage.until("it is brought back") { mac.asked("thread.unarchive").isNotEmpty() }
        stage.watch(300)
        assertEquals(listOf("one"), mac.asked("thread.unarchive").map { it["threadId"].str() })
    }

    @Test
    fun `with every thread refused there is nothing to undo`() = bulk {
        mac.answers["thread.archive"] = { throw Refusal("OrchestrationDispatchError", "Not now") }
        actions.archive(listOf(key("one"), key("two")))
        stage.until("an answer") { said.isNotEmpty() }
        assertEquals(listOf("Could not archive 2 threads. Not now"), said)
        assertEquals(null, undo)
    }

    @Test
    fun `a partial delete discards the drafts of the deleted and keeps the refused one selected`() = bulk {
        val gone = draft("one")
        val stays = draft("two")
        mac.refuses("thread.delete", "two")
        ui.selected = setOf(key("one"), key("two"))
        actions.remove(listOf(key("one"), key("two")))
        stage.until("an answer") { said.isNotEmpty() }
        assertTrue("$said", "Could not delete the thread" in said.single())
        assertEquals("", gone.string)
        assertEquals("Reply to two", stays.string)
        assertEquals(setOf(key("two")), ui.selected)
    }

    @Test
    fun `a slow delete leaves a newer selection alone and ends its own`() = bulk {
        val gone = draft("one")
        val wait = CountDownLatch(1)
        mac.answers["thread.delete"] = { wait.await(10, TimeUnit.SECONDS); json("""{"sequence":1}""") }
        try {
            ui.selected = setOf(key("one"))
            actions.remove(listOf(key("one")))
            stage.until("the request") { mac.asked("thread.delete").isNotEmpty() }
            assertEquals("until it is gone", setOf(key("one")), ui.selected)
            ui.selected = setOf(key("three"))
        } finally { wait.countDown() }
        stage.until("deleted") { gone.string.isEmpty() }
        stage.watch(100)
        assertEquals(setOf(key("three")), ui.selected)

        val last = draft("three")
        actions.remove(listOf(key("three")))
        stage.until("deleted too") { last.string.isEmpty() }
        stage.watch(100)
        assertEquals("nothing is left to choose from", null, ui.selected)
    }
}
