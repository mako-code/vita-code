package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PreviewNotesTest {
    @Test fun aRepeatedErrorIsCountedAndNotListedAgain() {
        val errors = emptyList<PageError>().with("Uncaught TypeError: x is null", "http://localhost:3000/app.js", 12).with("boom", null, 0)
            .with("Uncaught TypeError: x is null", "http://localhost:3000/app.js", 12).with("  ", "nobody", 1)
        assertEquals(listOf(2, 1), errors.map { it.times })
        assertEquals("Uncaught TypeError: x is null\n    at http://localhost:3000/app.js:12\n    (2 times)", errors[0].words)
        assertEquals("boom", errors[1].words)
    }

    @Test fun aPageThatFailsWithoutEndKeepsOnlyTheLastErrors() {
        val errors = (1..500).fold(emptyList<PageError>()) { all, n -> all.with("error $n", null, 0) }
        assertEquals(30, errors.size)
        assertEquals("error 500", errors.last().message)
        assertTrue(emptyList<PageError>().with("x".repeat(9_000), null, 0).single().message.length <= 1_000)
    }

    @Test fun theConsoleGoesOutAsTheOutputOfATerminal() {
        val record = consoleRecord("c1", "http://localhost:3000/", listOf(PageError("boom"), PageError("bang", "a.js", 3)))
        assertEquals("terminal", record["kind"].str())
        assertEquals("c1", record["contextId"].str())
        assertEquals("http://localhost:3000/\n\nboom\nbang\n    at a.js:3", record["text"].str())
        assertEquals(5L, record["lineEnd"].long())
        assertTrue(consoleRecord("c", "http://localhost/", List(400) { PageError("e$it" + "y".repeat(900)) })["text"].str()!!.length <= TerminalContextMax)
    }

    private fun answer(rect: String = """{"left":0.1,"top":0.2,"right":0.5,"bottom":0.3}""", more: String = "") =
        """{"tag":"button","selector":"#save","html":"<button id=save>Save</button>","styles":"color: red;","text":"  Save\n now ","title":"Shop","rect":$rect$more}"""

    @Test fun anElementIsReadAsThePageTellsIt() {
        val element = pickedElement(answer(more = ""","component":"SaveButton","file":"src/Save.tsx","line":14,"column":5"""))!!
        assertEquals("Save  now".replace("  ", " "), element.label)
        assertEquals("#save", element.selector)
        assertEquals("SaveButton" to "src/Save.tsx", element.component to element.file)
        assertEquals(14 to 5, element.line to element.column)
        assertEquals(PageRect(0.1f, 0.2f, 0.5f, 0.3f), element.rect)
    }

    @Test fun whatAPageMakesUpIsNothing() {
        for (bad in listOf(null, "", "null", "[]", "{}", """{"tag":"","rect":{}}""", answer(rect = "null"), answer(rect = """{"left":0.5,"top":0,"right":0.5,"bottom":1}"""), answer(rect = """{"left":"NaN","top":0,"right":1,"bottom":1}""")))
            assertNull("$bad", pickedElement(bad))
        val huge = pickedElement("""{"tag":"p","html":"${"x".repeat(50_000)}","line":-4,"rect":{"left":-3,"top":-3,"right":9,"bottom":9}}""")!!
        assertEquals(8_000, huge.html.length)
        assertNull(huge.line)
        assertEquals(PageRect(0f, 0f, 1f, 1f), huge.rect)
        assertEquals("<p>", huge.label)
    }

    /** The names and shapes that T3's own `PreviewAnnotationComposerContextRecord` asks for. */
    @Test fun aPageThatIsShownHasTheFormOfAnAnnotation() {
        val record = annotationRecord("a1", "http://localhost:3000/shop", "Shop", pickedElement(answer()), strokes = 2, screenshotId = "p1")
        assertEquals(
            setOf("version", "contextId", "label", "kind", "annotationId", "pageUrl", "pageTitle", "comment", "targetSummary", "styleChanges", "elements", "strokeCount", "screenshotContextId"),
            record.keys + "version",
        )
        assertEquals("preview-annotation", record["kind"].str())
        assertEquals("#save, 2 drawn marks on the screenshot", record["targetSummary"].str())
        assertEquals("p1", record["screenshotContextId"].str())
        val element = record["elements"].arr()!!.single().obj()!!
        assertEquals(setOf("pageUrl", "pageTitle", "tagName", "selector", "htmlPreview", "componentName", "source", "styles"), element.keys)
        val plain = annotationRecord("a1", "http://localhost:3000/shop", null, null, strokes = 0, screenshotId = null)
        assertFalse("strokeCount" in plain || "elements" in plain || "screenshotContextId" in plain)
        assertEquals("localhost:3000", plain["label"].str()!!.removePrefix("http://"))
    }
}
