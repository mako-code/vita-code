package dev.mako.vita.code

import androidx.compose.runtime.Composable
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.review.Links
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.review.ReviewStore
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val First = "a1b2c3d4"
private const val Second = "b2c3d4e5"

/** A pull request that somebody pushes to. */
private class Pushed {
    val forge = StandInForge()
    val mac = forge.mac
    @Volatile var head = First
    @Volatile var slow = 0L

    init {
        mac.answers["pullRequests.detail"] = { Thread.sleep(slow); json(forge.pull().toString().replace(First, head)) }
        mac.streams += "pullRequests.subscribeRefreshes"
        mac.answers["pullRequests.subscribeRefreshes"] = { json("{}") }
    }

    fun changes(patch: () -> String) {
        mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch())}}""").build() }
    }

    fun file(path: String, line: String) = "diff --git a/$path b/$path\nnew file mode 100644\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1 @@\n+$line\n"
}

private fun Phone.openFirst() {
    go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
}

private fun Phone.lose(mac: StandInMac, host: EnvironmentConnection) { mac.away = true; until("the loss") { host.link.value != Link.Online }; turn(300) }
private fun Phone.find(mac: StandInMac, host: EnvironmentConnection) { mac.away = false; host.wake(); until("the way back", 40_000) { host.link.value == Link.Online } }
private fun kept() = ReviewStore.current!!.drafts.value.orEmpty().values.flatMap { it.comments }

/** Changes that were kept on the phone, of a version that is no more. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedVersionTest {
    @Test
    fun `saved changes are read again when the computer is back, and comments name the version they are about`() {
        val pushed = Pushed()
        val mac = pushed.mac
        pushed.changes { pushed.file("src/Total.kt", if (pushed.head == First) "val version = 1" else "val version = 2") }
        mac.use {
            with(Phone()) {
                eachLine()
                val host = join(mac)
                openFirst(); tap("Review"); until("the changes") { sees("val version = 1") }; turn(500)
                back(); turn(500)
                lose(mac, host)
                pushed.head = Second
                workspace.fromMain.open(Route.PullRequestDiff(host.id, "p", "sam/shop", 1, host = "github.com"))
                until("the saved ones") { sees("val version = 1") }
                find(mac, host)
                until("the newest ones") { sees("val version = 2") }; turn(500)
                assertFalse("they are the newest: ${words()}", sees("The branch has moved"))
                press("Added line 1"); until("a field") { sees("Keep for review") }
                type("Why two?"); tap("Keep for review")
                until("it is kept") { kept().isNotEmpty() }
                assertEquals(listOf(Second to "val version = 2"), kept().map { it.headSha to it.code })
                end()
            }
        }
    }
}

/** The computer keeps changes for a minute, and hears of a push before that is over. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeptVersionTest {
    @Test
    fun `changes the computer had from before a push are not taken for the newest ones`() {
        val pushed = Pushed()
        val old = AtomicInteger(1)
        pushed.changes { pushed.file("src/Total.kt", if (pushed.head == First || old.getAndDecrement() > 0) "val version = 1" else "val version = 2") }
        pushed.mac.use { mac ->
            with(Phone()) {
                eachLine()
                join(mac)
                openFirst()
                pushed.head = Second; pushed.slow = 400
                tap("Review"); until("the newest ones") { sees("val version = 2") }; turn(700)
                assertFalse("${words()}", sees("The branch has moved"))
                press("Added line 1"); until("a field") { sees("Keep for review") }
                type("Why two?"); tap("Keep for review")
                until("it is kept") { kept().isNotEmpty() }
                assertEquals(listOf(Second), kept().map { it.headSha })
                end()
            }
        }
    }
}

/** The page of a pull request is open while somebody pushes to it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushedFilesTest {
    @Test
    fun `the files on the page follow a push`() {
        val pushed = Pushed()
        pushed.changes { pushed.file("src/Early.kt", "val early = 1") + if (pushed.head == First) "" else pushed.file("src/Late.kt", "val late = 1") }
        pushed.mac.use { mac ->
            with(Phone()) {
                join(mac)
                openFirst(); until("the files") { sees("Early.kt") }
                assertFalse(sees("Late.kt"))
                pushed.head = Second
                mac.push("pullRequests.subscribeRefreshes", json("{}"))
                until("the new file, without a touch") { sees("Late.kt") }
                end()
            }
        }
    }
}

/** Links whose page is only known once a computer has answered. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftLinkTest {
    private class Way : Navigator {
        val opened = ArrayList<Route>()
        val toasts = ArrayList<String>()
        override fun open(route: Route, origin: Rect?, originRadius: Float) { opened += route }
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) { toasts += message }
    }

    @Test
    fun `a link opens nothing once its page was left, and a lost answer is no answer`() {
        val mac = StandInMac("""{"pullRequests":true,"issues":true,"attachmentUploads":true}""")
        mac.projects = listOf("""{"id":"p","title":"shop","workspaceRoot":"/Users/sam/shop","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","repositoryIdentity":{"canonicalKey":"github.com/sam/shop","displayName":"sam/shop","provider":"github"}}""")
        mac.use {
            with(Phone()) {
                val host = join(mac)
                // Each answer is sent from a thread of its own, which ends once it is on the line.
                val answering = CopyOnWriteArrayList<Thread>()
                fun held(method: String, hold: CountDownLatch) { mac.answers[method] = { answering += Thread.currentThread(); hold.await(60, TimeUnit.SECONDS); throw Refusal("PullRequestOperationError", "Not found") } }
                mac.answers["test.after"] = { json("{}") }
                val issue = "https://github.com/sam/shop/issues/7"

                for ((url, method) in listOf(issue to "pullRequests.preview", "https://linear.app/acme/issue/ENG-7" to "issueTrackers.list")) {
                    val hold = CountDownLatch(1)
                    held(method, hold)
                    val before = mac.asked(method).size
                    val way = Way()
                    val page = CoroutineScope(Dispatchers.Main + Job())
                    assertTrue(Links.openIssue(url, listOf(host), way, app, page))
                    until("the question about $url") { mac.asked(method).size > before && answering.isNotEmpty() }
                    page.cancel(); turn(300)
                    // The answer that would lead somewhere comes only now, and one that was asked for after it says that the phone has read it.
                    hold.countDown()
                    until("the late answer is sent") { answering.none { it.isAlive } }
                    wait { host.call("test.after") }; turn(300)
                    assertEquals("$url opens nothing any more", emptyList<Route>(), way.opened)
                    assertEquals("nor does it say anything", emptyList<String>(), way.toasts)
                    assertEquals("nor the browser", null, shadowOf(app).nextStartedActivity)
                    answering.clear()
                }

                // The host says that it is no pull request.
                val page = CoroutineScope(Dispatchers.Main + Job())
                mac.answers["pullRequests.preview"] = { throw Refusal("PullRequestOperationError", "Not found") }
                val told = Way()
                Links.openIssue(issue, listOf(host), told, app, page)
                until("the issue") { told.opened.isNotEmpty() }
                assertEquals("7", (told.opened.single() as Route.Issue).key)

                val refused = Way()
                mac.answers["pullRequests.preview"] = { throw Refusal("PullRequestOperationError", "Sign in first") }
                Links.openIssue(issue, listOf(host), refused, app, page)
                until("a refusal is reported") { refused.toasts.isNotEmpty() }
                assertTrue(refused.opened.isEmpty())

                // Nobody says anything.
                val never = CountDownLatch(1)
                val before = mac.asked("pullRequests.preview").size
                mac.answers["pullRequests.preview"] = { answering += Thread.currentThread(); never.await(60, TimeUnit.SECONDS); json("{}") }
                val lost = Way()
                Links.openIssue(issue, listOf(host), lost, app, page)
                until("the question") { mac.asked("pullRequests.preview").size > before }
                mac.away = true
                until("that it was lost") { lost.toasts.isNotEmpty() }
                never.countDown()
                until("nobody holds an answer back") { answering.isNotEmpty() && answering.none { it.isAlive } }; turn(300)
                assertEquals("it is not known to be an issue", emptyList<Route>(), lost.opened)
                page.cancel()
                end()
            }
        }
    }
}

/** Files ticked off faster than the host takes it, or while nobody takes it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LastTickTest {
    @Test
    fun `the last touch wins, and a tick that is refused says so and folds nothing`() {
        val forge = StandInForge()
        val mac = forge.mac
        val hold = CountDownLatch(1)
        mac.answers["pullRequests.setFilesViewed"] = { hold.await(20, TimeUnit.SECONDS); json("{}") }
        fun sent() = mac.asked("pullRequests.setFilesViewed").map { it["files"].arr()!!.single().obj()!!["viewed"].bool() }
        mac.use {
            with(Phone()) {
                eachLine()
                val host = join(mac)
                openFirst(); tap("Review"); until("the changes") { sees("fun total() = 2") }; turn(500)
                tap("Read: src/Total.kt"); until("the first") { sent().size == 1 }
                tap("Read: src/Total.kt"); turn(500)
                assertEquals("one at a time", listOf<Boolean?>(true), sent())
                assertEquals("Off", valueOf("Read: src/Total.kt"))
                hold.countDown(); until("the last") { sent().size == 2 }; turn(500)
                assertEquals(listOf<Boolean?>(true, false), sent())
                assertEquals("Off", valueOf("Read: src/Total.kt"))

                lose(mac, host)
                tap("Read: src/Total.kt"); turn(500)
                assertTrue("${words()}", sees("Connect again to mark files as read."))
                assertTrue("it stays open: ${words()}", sees("fun total() = 2"))
                assertEquals("Off", valueOf("Read: src/Total.kt"))
                assertEquals(2, sent().size)
                end()
            }
        }
    }
}

/** The page of a pull request has no room for a word about a tick that failed, so it is said in passing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RefusedTickTest {
    @Test
    fun `a file that cannot be marked from the page says why`() {
        val forge = StandInForge()
        val mac = forge.mac
        mac.answers["pullRequests.setFilesViewed"] = { throw Refusal("PullRequestOperationError", "The host said no.") }
        mac.use {
            with(Phone()) {
                val host = join(mac)
                openFirst(); until("the files") { sees("Total.kt") }
                hold("Total.kt"); tap("Mark as read")
                until("the reason of the host") { sees("The host said no.") }
                assertFalse("${words()}", sees("1 read"))
                lose(mac, host)
                hold("Total.kt"); tap("Mark as read")
                until("the reason of the phone") { sees("Connect again to mark files as read.") }
                end()
            }
        }
    }
}

/** Tracked files are compared first, and those that Git does not know yet come after them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class StillLookingTest {
    @Test
    fun `nobody says that everything is committed before it is known`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        val hold = CountDownLatch(1)
        fun nothing(more: String = "") = json("""{"cwd":"/Users/sam/shop","sources":[{"id":"w","kind":"working-tree","title":"Working tree","diff":"","diffHash":"none"}]$more}""")
        mac.answers["review.getDiffPreview"] = { asked ->
            if (asked["trackedOnly"].bool() == true) nothing(",\"incomplete\":true")
            else { hold.await(20, TimeUnit.SECONDS); throw Refusal("ReviewError", "Git took too long.") }
        }
        mac.thread("work", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.use {
            with(Phone()) {
                graph.prefs[ReviewPrefs.reviewSource] = "working-tree"
                val host = join(mac)
                changesOf(host); until("the second question") { mac.asked("review.getDiffPreview").size >= 2 }; turn(600)
                assertFalse("still looking: ${words()}", sees("Everything is committed."))
                hold.countDown(); until("what went wrong") { sees("Git took too long.") }
                assertFalse("${words()}", sees("Everything is committed."))
                mac.answers["review.getDiffPreview"] = { nothing() }
                tap("Try again"); until("the answer") { sees("Everything is committed.") }
                end()
            }
        }
    }
}

/** A folder that an agent goes on working in. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderNowTest {
    @Test
    fun `a folder that is opened again shows new files, and old matches answer no new words`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        var names = listOf("Cart.kt")
        mac.answers["projects.listEntries"] = { json("""{"entries":[${names.joinToString { """{"path":"$it","kind":"file"}""" }}]}""") }
        mac.answers["projects.searchEntries"] = { json("""{"entries":[{"path":"Checkout.kt","kind":"file"}]}""") }
        mac.use {
            with(Phone()) {
                val host = join(mac)
                fun open() = workspace.fromMain.open(Route.Files(host.id, "/shop"))
                open(); until("the folder") { sees("Cart.kt") }; turn(500)
                back(); turn(500)
                names = names + "Money.kt"
                open(); until("the new file, without a pull") { sees("Money.kt") }; turn(500)

                tap("Search files"); type("Checkout"); until("the match") { sees("Checkout.kt") }
                lose(mac, host)
                assertTrue("what was found stays: ${words()}", sees("Checkout.kt"))
                type("Receipt"); turn(500)
                assertFalse("no match for these words: ${words()}", sees("Checkout.kt") || sees("Cart.kt"))
                assertTrue("${words()}", sees("The files load once"))
                end()
            }
        }
    }
}

/** The list is read again while its next page is on the way. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NextIssuesTest {
    @Test
    fun `a page asked for before a change brings no closed issue back`() {
        val forge = StandInForge()
        val mac = forge.mac
        val hold = CountDownLatch(1)
        val round = AtomicInteger(1)
        val first = mac.answers.getValue("issues.list")
        forge.issues = listOf("Closed meanwhile") + (1..15).map { "Issue $it" }
        fun cursors() = mac.asked("issues.list").mapNotNull { it["cursors"].obj()?.get("p").str() }
        mac.answers["issues.list"] = { asked ->
            if (asked["cursors"].obj()?.get("p") != null) {
                if (asked["cursors"].obj()?.get("p").str() == "old") hold.await(20, TimeUnit.SECONDS)
                json("""{"entries":[]}""")
            } else json(first(asked).toString().dropLast(1) + ""","nextCursors":{"p":"${if (round.get() == 1) "old" else "new"}"}}""")
        }
        mac.use {
            with(Phone()) {
                join(mac)
                go("Issues"); until("the list") { sees("Closed meanwhile") }; turn(500)
                val list = views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.last { (it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }
                list.config[SemanticsActions.ScrollBy].action!!(0f, 300f)
                until("the next page is asked for") { cursors() == listOf("old") }

                val before = mac.asked("issues.list").size
                round.set(2); forge.issues = forge.issues.drop(1)
                ReviewStore.current!!.issueChanges++
                until("the list is read again") { mac.asked("issues.list").size > before }; turn(700)
                hold.countDown()
                until("the page after the new list") { "new" in cursors() }; turn(500)
                list.config[SemanticsActions.ScrollBy].action!!(0f, -5_000f); turn(700)
                assertTrue("${words()}", sees("Issue 1"))
                assertFalse("it was closed: ${words()}", sees("Closed meanwhile"))
                end()
            }
        }
    }
}
