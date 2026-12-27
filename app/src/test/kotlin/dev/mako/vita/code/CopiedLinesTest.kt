package dev.mako.vita.code

import android.content.ClipboardManager
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private val Phone.copied: String? get() = app.getSystemService(ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString()

/** Rests a finger on the line whose spoken words begin with [words]. */
internal fun Phone.holdLine(words: String) {
    views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
        .last { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(words) } && node.config.getOrNull(SemanticsActions.OnLongClick)?.action != null }
        .config[SemanticsActions.OnLongClick].action!!()
    turn(300)
}

/** Lines somebody has picked can be taken along, wherever code is read. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CopiedLinesTest {
    @Test
    fun `picked lines of a thread are copied as code`() {
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to "class A {\n    val a = 1\n    val b = 2\n}")
        copy.mac.answers["projects.listEntries"] = { json("""{"entries":[{"path":"notes.kt","kind":"file"}]}""") }
        copy.mac.answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
        copy.mac.answers["projects.readFile"] = { json("""{"relativePath":"notes.kt","contents":"class A {\n    val a = 1\n}\n","byteLength":26}""") }
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val host = join(copy.mac)
                changesOf(host); until("the changes") { sees("Added line 2:     val a = 1") }; turn(600)
                holdLine("Added line 2:"); press("Added line 3:"); turn(400); shot("copy-lines")
                tap("Copy"); turn(300)
                assertEquals("    val a = 1\n    val b = 2", copied)
                assertTrue("${words()}", sees("2 lines copied"))
                assertFalse("the bar is what it was: ${words()}", sees("Quote"))

                follow("vitacode://threads/${host.id}/work/files"); until("the folder") { sees("notes.kt") }; tap("notes.kt")
                until("the file") { sees("Line 2:     val a = 1") }; turn(600)
                press("Line 2:"); turn(400); shot("copy-file")
                tap("Copy"); turn(300)
                assertEquals("    val a = 1", copied)
                end()
            }
        }
    }
}

/** The same in a pull request, where a held line begins a range. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CopiedRangeTest {
    @Test
    fun `a range of a pull request is copied as code`() {
        val forge = StandInForge()
        val mac = forge.mac
        val patch = "diff --git a/src/Total.kt b/src/Total.kt\n--- a/src/Total.kt\n+++ b/src/Total.kt\n@@ -1,3 +1,3 @@\n fun total() {\n-    old()\n+    fresh()\n }\n"
        mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch)}}""").build() }
        mac.use {
            with(Phone()) {
                eachLine()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); until("the changes") { sees("Added line 2:     fresh()") }; turn(500)
                holdLine("Line 1:"); press("Line 3:"); turn(400); shot("copy-range")
                assertTrue("${words()}", sees("Lines 1 to 3"))
                tap("Copy"); turn(300)
                assertEquals("without what was replaced", "fun total() {\n    fresh()\n}", copied)
                press("Added line 2:"); until("a touch still says something about a line") { sees("Keep for review") }
                end()
            }
        }
    }
}
