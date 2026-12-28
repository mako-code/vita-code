package dev.mako.vita.code

import android.content.ClipboardManager
import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import android.view.KeyEvent
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.protocol.LinkTarget
import dev.mako.vita.protocol.readLink
import dev.mako.vita.protocol.threadLink
import java.io.ByteArrayInputStream
import java.io.IOException
import java.io.InputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Links, shares, keys and the app icon's menu in the whole app, joined to the real test server. Nothing is sent to it. */
@RunWith(ServerOnRequest::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AppLiveTest {
    @Before fun needsServer() = Phone.needsServer()

    @Test
    fun `from a pairing link to drafts and back`() = with(Phone()) {
        val host = pair()
        val threads = host.shell.value.threads.values.filter { it.lineage.listed && it.archivedAt == null && it.deletedAt == null }
        until("the list") { !sees("Connect your computer") && threads.any { sees(it.title) } }
        shot("app-list")

        // Agent sessions can have reserved characters and even escaped parts in their ids.
        val thread = threads.first { it.title.isNotBlank() }
        val link = threadLink(host.id, thread.id)
        follow(link)
        until("the thread") { app.watch.openThread == host.id to thread.id }
        shot("app-thread")

        // Keys: a link to the open thread, and the list of everything.
        assertTrue(ctrl(KeyEvent.KEYCODE_C, shift = true))
        val copied = app.getSystemService(ClipboardManager::class.java).primaryClip!!.getItemAt(0).text.toString()
        val pull = thread.linkedPullRequest?.url ?: thread.pullRequests?.firstOrNull()?.url ?: thread.branchPullRequest?.url
        assertEquals(pull ?: link, copied)
        assertTrue(ctrl(KeyEvent.KEYCODE_K))
        until("the palette") { sees("Find anything") }
        // Copy link may be several viewports down in a lazy list.
        type("> copy")
        until("the command for the open thread") { sees("Copy link") && !sees("Settings") }
        shot("app-palette")
        type("> set")
        until("only what fits") { sees("Settings") && !sees("Copy link") }
        back()
        assertFalse("no new task is open, so this key stays with the screen", ctrl(KeyEvent.KEYCODE_H, shift = true))

        // The menu of the app's icon follows what was opened.
        val menu = app.getSystemService(ShortcutManager::class.java)
        until("the shortcut") { menu.dynamicShortcuts.any { it.id == "thread:$link" } }
        val shortcut = menu.dynamicShortcuts.single { it.id == "thread:$link" }
        assertEquals(LinkTarget.Thread(host.id, thread.id), readLink(shortcut.intent!!.dataString!!))
        assertEquals("vitacode://new", menu.dynamicShortcuts.first { it.id == "new-task" }.intent!!.dataString)

        // A prompt for a repository nobody here has.
        follow("https://app.t3.codes/new?prompt=Look%20at%20this&repo=nobody/nothing-here")
        until("the question") { sees("You don’t have nobody/nothing-here") }
        shot("app-missing")
        tap("Start without a project")
        until("the draft") { graph.drafts.onScreen?.let { graph.drafts.open(it).string } == "Look at this" }
        val draft = graph.drafts.open(graph.drafts.onScreen!!)
        assertTrue(host.shell.value.projects[draft.place!!.projectId]!!.isScratch)
        assertEquals("it says where the words come from", 1, draft.notes.size)
        shot("app-draft")

        // A share joins the draft on screen. A file that can't be read is named and tried again.
        val good = Uri.parse("content://shared/notes.txt")
        val bad = Uri.parse("content://shared/broken.txt")
        shadowOf(app.contentResolver).registerInputStreamSupplier(good) { ByteArrayInputStream("words".toByteArray()) }
        var broken = true
        shadowOf(app.contentResolver).registerInputStreamSupplier(bad) {
            if (broken) object : InputStream() { override fun read() = throw IOException("gone") } else ByteArrayInputStream("late".toByteArray())
        }
        receive(
            Intent(Intent.ACTION_SEND_MULTIPLE).setClass(app, MainActivity::class.java).setType("*/*").putExtra(Intent.EXTRA_TEXT, "And this")
                .putParcelableArrayListExtra(Intent.EXTRA_STREAM, arrayListOf(good, bad)),
        )
        until("the question where to") { sees("Where should this go?") }; turn(600); tap("The new thread you are writing"); tap("Add to message")
        until("what is missing is named") { sees("1 file couldn’t be added") }
        shot("app-left-out")
        assertTrue(draft.string, draft.string.startsWith("Look at this\n\nAnd this"))
        assertEquals(1, draft.files.size)
        broken = false
        tap("Try again")
        until("the second file and the error cleared") { draft.files.size == 2 && !sees("couldn’t be added") }
        assertEquals("only one computer, so this key has nowhere to go but is taken", true, ctrl(KeyEvent.KEYCODE_H, shift = true))
        draft.clear()

        // The same share twice makes one draft.
        back()
        until("the draft is closed") { graph.drafts.onScreen == null }
        val share = { Intent(Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "Shared once") }
        fun again() {
            receive(share())
            until("the question where to") { sees("Where should this go?") }
            tap("Start a new thread")
            tap("Add to message")
            // The new draft can be on screen while the share sheet is still taking Back.
            until("the share sheet has closed") { !workspace.sheets.covers }
        }
        again()
        until("its draft") { graph.drafts.onScreen != null }
        val first = graph.drafts.onScreen!!
        assertEquals("Shared once", graph.drafts.open(first).string)
        graph.drafts.open(first).setText("Shared once, and more")
        until("the draft is ready to edit") { sees("Project: Choose a project") }
        assertFalse("a share leaves the message visible", sees("Where should it happen?"))
        tap("Project: Choose a project")
        until("the project picker opens on request") { sees("Where should it happen?") }
        back()
        until("only the question is gone") { !sees("Where should it happen?") }
        assertEquals(first, graph.drafts.onScreen)
        back()
        until("closed", 3_000) { graph.drafts.onScreen == null }
        again()
        until("the draft again") { graph.drafts.onScreen == first }
        assertEquals("Shared once, and more", graph.drafts.open(first).string)
        graph.drafts.open(first).clear()
        back()
        until("the draft returns to the original chat") {
            graph.drafts.onScreen == null && app.watch.openThread == host.id to thread.id
        }

        // Links that lead nowhere say so.
        follow("vitacode://threads/another-computer/t")
        until("the reason") { sees("This thread is on a computer this phone isn’t connected to.") }
        tap("Close")
        follow("https://app.t3.codes/new?prompt=x&pr=nobody/nothing-here/7")
        until("the reason") { sees("No connected computer has nobody/nothing-here.") }
        tap("Close")
        assertTrue(ctrl(KeyEvent.KEYCODE_F))
        until("search opens in the thread") { hears("Find in this thread") }
        end()
    }
}
