package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectSearchTest {
    @Test fun `file contents use every option and disclose a literal fallback even without results`() = StandInMac().use { mac ->
        val search = "projects.searchContents"
        mac.answers["projects.listEntries"] = { json("""{"entries":[{"path":"Cart.kt","kind":"file"}]}""") }
        mac.answers[search] = { request ->
            val name = when {
                request["useRegex"].bool() == true -> "Pattern"
                request["wholeWord"].bool() == true -> "Word"
                request["caseSensitive"].bool() == true -> "Case"
                else -> "All"
            }
            if (request["query"].str() == "[") json("""{"matches":[],"regexFallbackError":"Unclosed bracket"}""")
            else json("""{"matches":[{"path":"$name.kt","lineNumber":3,"lineContent":"val price = 3"}]}""")
        }
        withTestPhone {
            val host = join(mac)
            workspace.fromMain.open(Route.Files(host.id, "/shop"))
            until("folder contents") { sees("Cart.kt") }
            tap("Search files")
            tap("Contents")
            type("price")
            until("default") { sees("All.kt") }
            tap("Match case")
            until("case-sensitive results") { sees("Case.kt") && !sees("All.kt") }
            tap("Whole words")
            until("whole words") { sees("Word.kt") && !sees("Case.kt") }
            tap("Regex")
            until("pattern") { sees("Pattern.kt") && !sees("Word.kt") }
            shot("project-search")
            assertEquals(json("""{"cwd":"/shop","query":"price","caseSensitive":true,"wholeWord":true,"useRegex":true,"limit":200}"""), mac.asked(search).last())
            type("[")
            until("the computer fell back to plain text") { sees("Invalid pattern") && sees("No file contains") }
            type(" [a-z]+ ")
            until("fixed pattern") { !sees("Invalid pattern") && sees("Pattern.kt") }
            assertEquals(" [a-z]+ ", mac.asked(search).last()["query"].str())
            type("    ")
            until("indentation is a content query") { mac.asked(search).last()["query"].str() == "    " && sees("Pattern.kt") }
            val count = mac.asked(search).size
            type("x".repeat(257))
            turn(600)
            until("no partial search") { sees("256 characters") }
            assertFalse(sees("Pattern.kt"))
            assertEquals(count, mac.asked(search).size)
            tap("Names")
            assertFalse(sees("Match case"))
        }
    }
}
