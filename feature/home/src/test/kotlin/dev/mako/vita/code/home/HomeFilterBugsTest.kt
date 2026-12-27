package dev.mako.vita.code.home

import dev.mako.vita.code.data.DraftNote
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import kotlinx.coroutines.launch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1480dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeFilterBugsTest {
    @Test
    fun `Inbox and Failed show a refused task and leave out what is only a draft`() = StandInMac().use { mac ->
        mac.thread("t", """{"title":"Errand one"}""")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            val drafts = stage.graph.drafts
            drafts.open(Drafts.task("plain")).setText("Plan the launch")
            drafts.open(Drafts.task("refused")).giveBack("Fix the receipt", emptyList(), emptyList(), DraftNote(DraftNote.Kind.Refused, "Studio Mac"))
            // Its note is advice for whoever reads it, and nothing went wrong.
            drafts.open(Drafts.task("linked")).giveBack("Try the example", emptyList(), emptyList(), DraftNote(DraftNote.Kind.PromptFromLink))
            fun unsent() = store.state.value.items.filterIsInstance<HomeItem.Unsent>().associate { it.row.title to it.row.failed }
            stage.until("all three") { unsent().size == 3 }
            assertEquals(mapOf("Plan the launch" to false, "Fix the receipt" to true, "Try the example" to false), unsent())

            for (which in listOf(StatusFilter.Inbox, StatusFilter.Failed)) {
                store.filter { HomeFilter(status = which) }
                stage.until("the refused one in $which") { store.state.value.status == which && unsent().keys == setOf("Fix the receipt") }
                stage.until("on the page") { stage.sees("Fix the receipt") && !stage.sees("Plan the launch") && !stage.sees("Try the example") }
            }
            for (which in listOf(StatusFilter.Unread, StatusFilter.NeedsYou, StatusFilter.Working)) {
                store.filter { HomeFilter(status = which) }
                stage.until("none in $which") { store.state.value.status == which && unsent().isEmpty() }
            }
        }
    }

    @Test
    fun `a computer that is switched off keeps its name while Home is narrowed to it`() = StandInMac().use { one ->
        StandInMac(id = "second", label = "Attic Mac").use { two ->
            one.thread("a", """{"title":"Errand one"}""")
            two.thread("b", """{"title":"Errand two"}""")
            HomeStage(one, two) { HomePane(it) }.use { stage ->
                val store = HomeStore.of(stage.graph)
                stage.until("both") { stage.sees("Errand one") && stage.sees("Errand two") && store.state.value.machines.any { it.label == "Attic Mac" } }
                store.filter { HomeFilter(two.id) }
                stage.until("one of them") { stage.sees("Only Attic Mac") && !stage.sees("Errand one") }

                store.scope.launch { stage.graph.environments.setEnabled(two.id, false) }
                stage.until("it is off") { store.snapshot.machines[two.id]?.link == Link.Off }
                stage.watch(600)
                assertTrue(stage.words().toString(), stage.sees("Only Attic Mac") && !stage.sees("Errand one"))
                stage.press("Filter and more, on")
                stage.watch(600)
                stage.press("Computer")
                stage.watch(500)
                assertTrue(stage.words().toString(), stage.sees("Attic Mac") && stage.sees("Studio Mac"))
                stage.press("All computers")
                stage.until("everything") { stage.sees("Errand one") && !stage.sees("Only Attic Mac") }
                assertFalse("it is offered only while it is chosen", store.state.value.machines.any { it.id == two.id })
            }
        }
    }
}
