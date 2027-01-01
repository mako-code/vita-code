package dev.mako.vita.code

import android.content.Intent
import android.content.pm.ShortcutManager
import android.net.Uri
import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.protocol.Scope
import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What another app shares goes where the user says, and never out by itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class ShareBase {
    protected val where = "Where should this go?"
    protected val names = listOf("Fix the login page", "Update the packages", "Write the release notes", "Tidy the settings", "Speed up the tests", "Explain the crash", "Sort the pictures", "Move to the new icons", "Check the backups")

    /** Nine chats, the first of them opened last. */
    protected fun chats(run: Phone.(StandInMac, EnvironmentConnection) -> Unit) = StandInMac().use { mac ->
        names.forEachIndexed { at, name -> mac.thread("t$at", """{"title":"$name","lastVisitedAt":"2026-12-0${9 - at}T09:00:00.000Z"}""", "{${StandInMac.Finished}}") }
        with(Phone()) { val host = join(mac); run(mac, host); end() }
    }

    protected fun Phone.share(text: String, target: String? = null, vararg files: Uri) = receive(
        Intent(if (files.size > 1) Intent.ACTION_SEND_MULTIPLE else Intent.ACTION_SEND).setClass(app, MainActivity::class.java).setType("*/*").putExtra(Intent.EXTRA_TEXT, text).apply {
            if (files.size > 1) putParcelableArrayListExtra(Intent.EXTRA_STREAM, ArrayList(files.toList())) else files.firstOrNull()?.let { putExtra(Intent.EXTRA_STREAM, it) }
            if (target != null) putExtra(Intent.EXTRA_SHORTCUT_ID, target)
        },
    )

    protected fun Phone.file(name: String): Uri = Uri.parse("content://shared/$name").also { uri -> shadowOf(app.contentResolver).registerInputStreamSupplier(uri) { ByteArrayInputStream("words".toByteArray()) } }
    protected fun Phone.draft(host: EnvironmentConnection, thread: String) = graph.drafts.open(Drafts.thread(host.id, thread))
    /** The question whether it goes to [place], with what is shared still beside it. */
    protected fun Phone.adds(place: String) { until("the last question") { sees("Add it here?") && sees(place) && sees("Nothing is sent yet") }; turn(300) }
    protected fun Phone.opened(thread: String) = until("the chat $thread") { app.watch.openThread?.second == thread }
}

class ShareTest : ShareBase() {
    @Test fun `a file can start a separate task while writing another one`() = chats { mac, _ ->
        receive(Intent(dev.mako.vita.code.widget.IdeaWidget.Action))
        until("an idea") { graph.drafts.onScreen?.startsWith("task:idea-") == true }
        val first = graph.drafts.open(graph.drafts.onScreen!!)
        first.setText("Keep this one")
        share("Another idea", null, file("notes.txt"))
        until("both choices") { sees("Start a new thread") && sees("The new thread you are writing") }
        tap("Start a new thread")
        adds("Start a new thread")
        tap("Add to message")
        until("a separate draft") { graph.drafts.onScreen?.startsWith("task:idea-share-") == true }
        val next = graph.drafts.open(graph.drafts.onScreen!!)
        until("the attachment") { next.files.size == 1 }
        assertTrue(next.string.startsWith("Another idea") && "notes.txt" in next.string)
        assertEquals("Keep this one", first.string)
        assertTrue(first.files.isEmpty() && mac.asked("orchestration.launchThread").isEmpty())
    }

    @Test
    fun `it joins what is written in the open chat`() = chats { mac, host ->
        follow("vitacode://threads/${host.id}/t2"); opened("t2"); turn(700)
        draft(host, "t2").setText("Look at this")
        share("https://example.org/report", null, file("notes.txt")); until("the question") { sees(where) }; turn(900); shot("share-where")
        assertTrue("the open one is named: ${words()}", words().any { it.startsWith("Open now") }); assertTrue(draft(host, "t2").string == "Look at this")
        assertTrue("what is shared is in sight: ${spoken()}", hears("https://example.org/report") && hears("notes.txt"))
        tap(names[2]); adds(names[2]); shot("share-confirm"); tap("Add to message"); until("the file") { draft(host, "t2").files.size == 1 }; until("the question is gone") { !sees(where) }; turn(900); shot("share-landed")
        assertTrue(draft(host, "t2").string, draft(host, "t2").string.startsWith("Look at this\n\nhttps://example.org/report"))
        assertEquals("t2", app.watch.openThread?.second)
        assertTrue("nothing goes out by itself", mac.asked("message.dispatch").isEmpty() && mac.asked("orchestration.launchThread").isEmpty())
        assertTrue(graph.outbox.entries.value.isEmpty())
    }
}

class ShareSearchTest : ShareBase() {
    @Test
    fun `a chat further back is found, and a new thread is still there`() = chats { mac, host ->
        share("Shared once"); until("the question") { sees(where) }; turn(700); assertFalse("only the last ones are offered", hears(names[8]))
        type("backups"); until("it is found") { hears(names[8]) }; turn(500); shot("share-search"); assertFalse(hears(names[0]))
        tap(names[8]); adds(names[8]); tap("Add to message"); opened("t8"); until("its words") { draft(host, "t8").string == "Shared once" }; turn(500)

        mac.thread("t2", """{"title":"New thread","lastVisitedAt":"2026-12-10T09:00:00.000Z"}""")
        until("the old chat has its new name") { host.shell.value.threads["t2"]?.title == "New thread" }
        share("For a new one"); until("the question") { sees(where) }; turn(700)
        assertTrue("the existing chat is offered too", hears("New thread"))
        shot("share-destination")
        assertTrue("creating a thread is distinct from a chat named New thread", hears("Start a new thread"))
        tap("Start a new thread"); adds("Start a new thread"); tap("Add to message")
        until("its draft") { graph.drafts.onScreen != null }; assertEquals("For a new one", graph.drafts.open(graph.drafts.onScreen!!).string)
        assertEquals("the chat keeps its own", "Shared once", draft(host, "t8").string)
        // One that is being written takes the next share.
        val writing = graph.drafts.onScreen; turn(700); share("And this"); until("the question") { sees(where) }; turn(700); tap("The new thread you are writing"); adds("The new thread you are writing"); tap("Add to message"); turn(700)
        assertEquals(writing, graph.drafts.onScreen); assertEquals("For a new one\n\nAnd this", graph.drafts.open(writing!!).string)
        assertTrue(mac.asked("message.dispatch").isEmpty() && mac.asked("orchestration.launchThread").isEmpty())
    }
}

class ShareSmallTest : ShareBase() {
    @Test
    @Config(qualifiers = "w320dp-h568dp-320dpi")
    fun `a new share is reachable with large type on a small phone`() = chats { _, _ ->
        text(2f)
        share("From another app")
        until("the question") { hears(where) }
        turn(700)
        shot("share-destination-small")
        tap("Start a new thread"); adds("Start a new thread"); shot("share-confirm-small")
        tap("Add to message")
        until("the new draft") { graph.drafts.onScreen?.let { graph.drafts.open(it).string } == "From another app" }
    }
}

class ShareAccessTest : ShareBase() {
    @Test
    fun `a share cannot land on a computer that just lost write access`() = chats { mac, host ->
        share("Unsent")
        until("the question") { hears(where) && hears(names.first()) }
        mac.scopes = mac.scopes - Scope.OrchestrationOperate.wire
        mac.away = true
        until("offline") { host.link.value != Link.Online }
        mac.away = false
        host.wake()
        until("read only") { host.link.value == Link.Online && host.scopes.value?.contains(Scope.OrchestrationOperate.wire) == false }
        turn(600)
        assertFalse("a read-only chat is no longer offered", hears(names.first()))
        assertTrue("the share can still be saved as a draft", hears("Start a new thread"))
        back()
        assertTrue(draft(host, "t0").blank)
    }
}

class ShareFilterTest : ShareBase() {
    @Test
    fun `the query stays editable as the list gets shorter`() = chats { mac, host ->
        share("A link")
        until("the question") { hears(where) }
        turn(600)
        type("backups")
        until("the match") { hears(names.last()) }
        mac.remove("t2")
        mac.remove("t3")
        until("two fewer") { host.shell.value.threads.size == 7 }
        turn(500)
        assertTrue("the query must still have a way out", hears("Clear search"))
        tap("Clear search")
        until("the choices are back") { hears(names.first()) }
        back()
    }
}

class ShareConfirmTest : ShareBase() {
    @Test
    fun `the last question can be taken back, and a chat that is gone is no longer asked about`() = chats { mac, host ->
        share("A long note"); until("the question") { sees(where) }; turn(600)
        tap(names[0]); adds(names[0]); assertTrue(hears("A long note"))
        assertTrue("nothing has gone there yet", draft(host, "t0").blank)
        back(700); until("Back leads to the choice") { sees(where) }
        tap(names[1]); adds(names[1]); tap("Choose another", wait = 600); until("and so does the button") { sees(where) }
        tap(names[2]); adds(names[2]); mac.remove("t2")
        until("the choice again") { sees(where) && !hears(names[2]) }
        assertTrue("still in sight", hears("A long note"))
        tap(names[1]); adds(names[1]); tap("Add to message"); opened("t1")
        until("its words") { draft(host, "t1").string == "A long note" }
        assertTrue(draft(host, "t0").blank)
    }
}

class ShareNowhereTest : ShareBase() {
    @Test
    fun `whoever goes back has put it nowhere`() = chats { _, host ->
        follow("vitacode://threads/${host.id}/t0"); opened("t0"); turn(500)
        share("Never mind"); until("the question") { sees(where) }; turn(700); back(900)
        assertFalse(sees(where)); assertTrue(draft(host, "t0").blank); assertEquals("t0", app.watch.openThread?.second)
    }
}

class ShareDirectTest : ShareBase() {
    @Test
    fun `a chat picked in the share sheet of Android is not asked about again`() = chats { _, host ->
        follow("vitacode://threads/${host.id}/t3"); opened("t3")
        val shortcuts = app.getSystemService(ShortcutManager::class.java)
        until("it is offered there") { shortcuts.dynamicShortcuts.any { "/t3" in it.id } }
        val target = shortcuts.dynamicShortcuts.single { "/t3" in it.id }
        assertEquals("the category of res/xml/share_targets.xml", setOf("dev.mako.vita.code.SHARE_TO_THREAD"), target.categories)
        assertTrue("a new thread is no such target", shortcuts.dynamicShortcuts.single { it.id == "new-task" }.categories.isNullOrEmpty())
        back(); until("Home") { app.watch.openThread == null }
        share("Straight there", target.id); opened("t3"); until("its words") { draft(host, "t3").string == "Straight there" }; assertFalse(sees(where))

        // Another app can name any chat, so one that is not offered there is asked about.
        share("From somewhere", target.id.replace("/t3", "/t5")); until("the question") { sees(where) }; assertTrue(draft(host, "t5").blank)
    }
}
