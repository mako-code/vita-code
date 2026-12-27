package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A Markdown file is read as what it says, unless a line of it is meant. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MarkdownFirstTest {
    private val notes = "# Notes\n\nWhat we **found** out.\n\n" + (1..60).joinToString("\n\n") { "Paragraph $it" } + "\n\nThe last word is marmot.\n"

    private fun mac() = StandInMac("""{"attachmentUploads":true}""").apply {
        thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        answers["projects.listEntries"] = { json("""{"entries":[{"path":"notes.md","kind":"file"},{"path":"more.md","kind":"file"}]}""") }
        answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
        answers["projects.readFile"] = { json("""{"relativePath":"notes.md","contents":${JsonPrimitive(notes)},"byteLength":${notes.length}}""") }
    }

    @Test
    fun `it opens as preview, is looked through there, and the last choice holds`() = mac().use { mac ->
        with(Phone()) {
            val host = join(mac)
            fun open(name: String) { follow("vitacode://threads/${host.id}/done/files"); until("the folder") { sees(name) }; tap(name) }
            open("notes.md"); until("the text") { sees("What we found out.") }; turn(500); shot("markdown-first")
            tap("More"); tap("Find"); write("Find in this file", "marmot"); until("the end of it") { sees("1 of 1") && sees("The last word is marmot.") }; turn(400); shot("find-markdown")
            assertFalse("still as preview: ${words()}", sees("**found**"))
            back(); tap("Source"); until("the source") { sees("**found**") }
            // A page beneath would be seen as well.
            fun leave() { back(); back(); turn(400) }
            leave(); open("more.md"); until("the source, as last time") { sees("**found**") }
            tap("Preview"); until("the text") { sees("What we found out.") }
            leave(); open("notes.md"); until("the text again") { sees("What we found out.") }
            assertFalse("${words()}", sees("**found**"))
            end()
        }
    }
}
