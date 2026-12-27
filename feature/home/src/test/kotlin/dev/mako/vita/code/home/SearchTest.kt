package dev.mako.vita.code.home

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Three thousand threads, and somebody who looks for one of them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchTest {
    @Test
    fun `a search finds names and messages, says when there is nothing, and Back leaves it`() = StandInMac().use { mac ->
        repeat(3_000) { mac.thread("t$it", """{"title":"Errand $it","createdAt":"2026-11-${"%02d".format(it % 28 + 1)}T09:00:00.000Z"}""") }
        mac.answers["orchestration.searchThreads"] = { asked ->
            if ("refund" in asked["query"].toString()) json("""{"matches":[{"threadId":"t77","messageId":"m1","snippet":"The refund goes out on Friday","source":"assistant","quality":1,"hits":1,"messageCreatedAt":"2026-11-20T09:00:00.000Z"}]}""") else json("""{"matches":[]}""")
        }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the list") { stage.sees("Errand") }
            stage.press("Search threads")

            stage.type(">Gallery")
            stage.until("gallery command") { stage.sees("Gallery") }
            val from = System.nanoTime()
            stage.type("errand 2741")
            stage.until("its name") { stage.words().any { it.startsWith("Errand 2741") } }
            println("found among 3000 after ${(System.nanoTime() - from) / 1_000_000} ms")
            stage.watch(300)
            stage.shot("search-name")

            stage.type("zebra crossing")
            stage.until("that there is nothing") { stage.sees("No thread matches “zebra crossing”.") }
            stage.watch(300)
            assertFalse("no results of the search before", stage.sees("Errand"))
            stage.shot("search-nothing")

            stage.type("refund")
            stage.until("the message") { stage.sees("The refund goes out on Friday") }
            stage.watch(300)
            stage.shot("search-message")
            stage.press(stage.words().first { "Errand 77" in it })
            assertEquals(listOf("t77"), stage.opened)

            stage.back.onBackPressed()
            // Returning from a match scrolls to the opened thread. The header may be off screen.
            val title = Regex("^Errand [0-9]+(?=,|$)")
            stage.until("the opened thread and its neighbours in the full list") {
                val rows = stage.places(title)
                !stage.frame.busy && "Errand 77" in rows && rows.size > 1 && !stage.sees("The refund goes out")
            }
            assertTrue("the opened thread is on screen", stage.places(title).getValue("Errand 77") in 0f..<891f)
            stage.shot("search-return")
        }
    }

    @Test
    fun `the name on a project folder finds every checkout and each still has its own name`() = StandInMac().use { mac ->
        val date = StandInMac.Then
        fun project(id: String, name: String, custom: Boolean) = """
            {"id":"$id","title":"$name","hasCustomTitle":$custom,"workspaceRoot":"/repo/$id",
            "repositoryIdentity":{"canonicalKey":"orchard","rootPath":"/repo/$id"},
            "createdAt":"$date","updatedAt":"$date"}
        """.trimIndent()
        mac.projects = listOf(project("p", "Midnight Flowers", true), project("q", "checkout-east", false))
        mac.thread("first", """{"projectId":"p","title":"Fix the header"}""")
        mac.thread("second", """{"projectId":"q","title":"Check the receipt"}""")
        mac.answers["orchestration.searchThreads"] = { json("""{"matches":[]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            val store = HomeStore.of(stage.graph)
            stage.until("both checkouts") { stage.sees("Fix the header") && stage.sees("Check the receipt") }
            stage.press("Search threads")
            fun results(text: String): Set<String> {
                stage.type(text)
                stage.until("results for $text") { store.search.value.run { query == text && !searching } }
                return store.search.value.items.filterIsInstance<HomeItem.Row>().mapTo(mutableSetOf()) { it.row.threadId }
            }
            assertEquals(setOf("first", "second"), results("Midnight Flowers"))
            assertEquals(setOf("second"), results("checkout-east"))
        }
    }
}
