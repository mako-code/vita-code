package dev.mako.vita.code

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SearchDraftFlowTest {
    private fun shop() = StandInMac().apply {
        thread("cart")
        answers["projects.listEntries"] = { json("""{"entries":[{"path":"Cart.kt","kind":"file"}]}""") }
        answers["projects.searchContents"] = {
            json("""{"matches":[
                {"path":"Cart.kt","lineNumber":13,"lineContent":"val price = subtotal()"},
                {"path":"billing/Tax.kt","lineNumber":22,"lineContent":"return price + tax"}
            ]}""")
        }
    }

    private fun Phone.findPrices() {
        until("the folder") { sees("Cart.kt") }
        tap("Search files")
        tap("Contents")
        write("Search files", "price")
        until("lines in both files") { sees("val price = subtotal()") && sees("return price + tax") }
    }

    @Test fun `selected hits in different files go together to the original chat without sending`() = shop().use { mac ->
        withTestPhone {
            val host = join(mac)
            val draft = graph.drafts.open(Drafts.thread(host.id, "cart"))
            draft.setText("Keep this question")
            workspace.fromMain.open(Route.Files(host.id, "/Users/sam/shop/src", "cart"))
            findPrices()
            hold("val price = subtotal()")
            until("selection mode") { sees("1 line") && sees("Ask the agent") }
            tap("return price + tax")
            until("both selected") { sees("2 lines") }
            tap("Ask the agent")
            until("the existing conversation") { app.watch.openThread == host.id to "cart" }
            assertTrue(draft.string.startsWith("Keep this question\n\nInvestigate"))
            val records = draft.liveRecords()
            assertEquals(listOf("src/Cart.kt", "src/billing/Tax.kt"), records.map { it["filePath"].str() })
            assertEquals(listOf("L13", "L22"), records.map { it["rangeLabel"].str() })
            assertEquals(listOf("val price = subtotal()", "return price + tax"), records.map { it["diff"].str() })
            assertTrue(mac.asked("message.dispatch").isEmpty())
            assertTrue(mac.asked("thread.create").isEmpty())
        }
    }

    @Test fun `browsing from a new task returns to that draft and cancellation clears the selection`() = shop().use { mac ->
        withTestPhone {
            val host = join(mac)
            val key = Drafts.task("shop")
            workspace.fromMain.open(Route.NewThread(host.id, "p", draftId = key))
            val draft = graph.drafts.open(key)
            until("a task in Shop") { graph.drafts.onScreen == key && draft.place?.projectId == "p" }
            type("Before the search")
            tap("Add photos or files")
            tap("Browse files")
            findPrices()
            tap("Select matches")
            tap("val price = subtotal()")
            until("selection controls replace the search field") { sees("1 line") && !sees("Close search") }
            tap("Cancel")
            until("the search again") { sees("Select matches") && !sees("Ask the agent") }
            assertEquals("Before the search", draft.string)
            tap("Select matches")
            tap("return price + tax")
            tap("Ask the agent")
            until("the same task") { workspace.front is Route.NewThread && graph.drafts.onScreen == key }
            assertTrue(draft.string.startsWith("Before the search\n\nInvestigate"))
            assertEquals("billing/Tax.kt", draft.liveRecords().single()["filePath"].str())
            assertEquals("p", draft.place?.projectId)
            assertTrue(mac.asked("thread.create").isEmpty())
        }
    }

    @Test fun `read only search offers no composer actions`() = shop().use { mac ->
        mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
        withTestPhone {
            val host = join(mac)
            workspace.fromMain.open(Route.Files(host.id, "/Users/sam/shop", "cart"))
            findPrices()
            assertFalse(sees("Select matches"))
        }
    }
}
