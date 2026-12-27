package dev.mako.vita.code

import dev.mako.vita.code.ui.OpenPages
import dev.mako.vita.code.ui.Route
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class OpenDocumentTest {
    @Test fun `return to the chat without persisting or fetching a linked document again`() {
        val chat = Route.Thread("a", "t")
        val link = Route.WebPdf("https://docs.example/manual.pdf?ticket=temporary")
        val next = Route.Settings()
        for (stack in listOf(
            OpenPages.Kept(main = listOf(chat, link, next)),
            OpenPages.Kept(main = listOf(chat), side = listOf(link, next)),
            OpenPages.Kept(main = listOf(chat), over = listOf(link, next), writes = true),
        )) {
            val after = stack.returning()
            assertEquals(listOf(chat), after.all)
            assertFalse(after.writes)
        }
    }
}
