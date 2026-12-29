package dev.mako.vita.code

import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.view.Choreographer
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.review.ReviewPrefs
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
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

/** A new file as a patch tells of it. */
private fun added(path: String, vararg lines: String) = "diff --git a/$path b/$path\nnew file mode 100644\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${lines.size} @@\n" + lines.joinToString("") { "+$it\n" }

private fun branch(patch: String) = json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"${patch.hashCode()}"}]}""")

/** As with TalkBack, every line is a stop of its own. */
private fun Phone.stopAtLines() = shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)

private fun Phone.scrollDown(by: Float) {
    fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
    fun SemanticsNode.scrolls() = config.getOrNull(SemanticsActions.ScrollBy)?.action != null && (config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f
    roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.last { it.layoutInfo.isPlaced && it.scrolls() }.config[SemanticsActions.ScrollBy].action!!(0f, by)
    turn(700)
}

/** The list of changed files gets shorter while somebody reads far down in it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShorterChangesTest {
    @Test
    fun `hiding most of the files from far down leaves the others on the page`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        val patch = (1..4).joinToString("") { added("src/Kept$it.kt", "val a = $it") } + (1..30).joinToString("") { added("src/test/Case$it.kt", "val b = $it", "val c = $it") }
        mac.answers["review.getDiffPreview"] = { branch(patch) }
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.use {
            with(Phone()) {
                val host = join(mac)
                // The app goes on when a page breaks, which must not hide that it did.
                var broke: Throwable? = null
                CrashLog.rescue.let { rescue -> CrashLog.rescue = { error -> broke = broke ?: error; rescue?.invoke(error) == true } }
                follow("vitacode://threads/${host.id}/done/review")
                until("the changes") { sees("Kept1.kt") }; turn(600)
                scrollDown(9_000f)
                assertTrue("far down: ${words()}", sees("Case20.kt") || sees("Case30.kt"))
                tap("More"); runCatching { tap("Hide test files"); turn(900) }.onFailure { throw AssertionError("the page broke: ${broke?.stackTraceToString()?.take(900)}", it) }
                assertEquals("nothing broke unseen", null, broke)
                assertTrue("the others are there: ${words()}", sees("Kept4.kt"))
                assertFalse("${words()}", sees("Case30.kt"))
                end()
            }
        }
    }
}

/** A pull request whose changes are read again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadAgainTest {
    @Test
    fun `comments kept for the review stay under their lines`() {
        val forge = StandInForge()
        val mac = forge.mac
        var head = "a1b2c3d4"
        var slow = 0L
        mac.answers["pullRequests.detail"] = { head.let { now -> Thread.sleep(slow); json(forge.pull().toString().replace("a1b2c3d4", now)) } }
        mac.use {
            with(Phone()) {
                stopAtLines()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                fun again() {
                    val before = mac.asked("pullRequests.detail").size
                    tap("More"); tap("Reload"); until("both are read") { mac.asked("pullRequests.detail").size > before }
                    if (slow > 0) elapsed(slow)
                    turn(1_500)
                }
                tap("Review"); press("Added line 2"); until("a field") { sees("Keep for review") }
                type("Name the rounding"); tap("Keep for review"); turn(300)
                assertTrue("it waits under its line", sees("Name the rounding"))
                again()
                assertTrue("it still does: ${words()}", sees("Name the rounding"))
                press("Line 1"); until("a field") { sees("Keep for review") }
                type("Say what a cart is"); tap("Keep for review"); turn(300)
                assertTrue("and so does a new one: ${words()}", sees("Say what a cart is"))

                // The branch moved without a word about it, and the computer takes longer to say so than to send the files.
                head = "b2c3d4e5"; slow = 700
                again()
                assertFalse("these are the newest changes: ${words()}", sees("The branch has moved"))
                assertTrue("comments on the old ones can be moved: ${words()}", sees("2 drafts belong to an older version."))

                // Files that do not come are no newer version.
                val files = mac.pages["/api/pull-requests/diff"]!!
                mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(500).body("{}").build() }
                head = "c3d4e5f6"; slow = 0
                again()
                assertTrue("the old changes are said to be old: ${words()}", sees("The branch has moved"))
                mac.pages["/api/pull-requests/diff"] = files
                again()
                assertFalse("${words()}", sees("The branch has moved"))
                end()
            }
        }
    }
}

/** A computer that keeps the changes for a minute, and tells everybody when it is asked to forget them, as the real one does. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgottenChangesTest {
    @Test
    fun `reading again brings the newest changes and the version they belong to`() {
        val forge = StandInForge()
        val mac = forge.mac
        var head = "a1b2c3d4"
        var kept = "val version = 1"
        var slow = 0L
        mac.answers["pullRequests.detail"] = { head.let { now -> Thread.sleep(slow); json(forge.pull().toString().replace("a1b2c3d4", now)) } }
        mac.streams += "pullRequests.subscribeRefreshes"
        mac.answers["pullRequests.subscribeRefreshes"] = { json("{}") }
        mac.answers["pullRequests.invalidate"] = { mac.push("pullRequests.subscribeRefreshes", json("{}")); Thread.sleep(200); if (head == "b2c3d4e5") kept = "val version = 2"; json("{}") }
        mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(added("src/Total.kt", kept))}}""").build() }
        mac.use {
            with(Phone()) {
                stopAtLines()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); until("the changes") { sees("val version = 1") }; turn(500)
                head = "b2c3d4e5"; slow = 700
                tap("More"); tap("Reload"); turn(2_500)
                assertTrue("the newest: ${words()}", sees("val version = 2"))
                assertFalse("and known as such: ${words()}", sees("The branch has moved"))
                end()
            }
        }
    }
}

/** An agent pushes to the branch while somebody writes about a line of it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PushedMeanwhileTest {
    @Test
    fun `a comment belongs to the version it was written about`() {
        val forge = StandInForge()
        val mac = forge.mac
        var head = "a1b2c3d4"
        val activity = mac.answers["pullRequests.activity"]!!
        mac.answers["pullRequests.detail"] = { json(forge.pull().toString().replace("a1b2c3d4", head)) }
        mac.streams += "pullRequests.subscribeRefreshes"
        mac.answers["pullRequests.subscribeRefreshes"] = { json("{}") }
        mac.use {
            with(Phone()) {
                stopAtLines()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); press("Added line 2"); until("a field") { sees("Keep for review") }
                type("Name the rounding")
                // What was said about a line that is gone counts as over from then on.
                mac.answers["pullRequests.activity"] = { json(activity(it).toString().replace("\"line\":2", "\"line\":2,\"isOutdated\":true")) }
                head = "b2c3d4e5"
                mac.push("pullRequests.subscribeRefreshes", json("{}"))
                until("the word about it") { sees("The branch has moved since these changes were loaded.") }
                tap("Keep for review"); turn(300)
                assertTrue("it waits under its line: ${words()}", sees("Name the rounding"))
                tap("Finish review"); turn(900); shot("pushed-review")
                assertTrue("its line has to be found again before it is sent: ${words()}", sees("The branch has moved. Open this comment to find its line again."))
                assertEquals(emptyList<String>(), forge.sent.map { it.method })
                end()
            }
        }
    }
}

/** The page opens with the changes it had last, and somebody writes about a line of them before the newest ones are there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SavedChangesTest {
    @Test
    fun `the field follows its line into the newest changes`() {
        val forge = StandInForge()
        val mac = forge.mac
        var lines = listOf("val first = 1", "val price = 2", "val last = 3")
        val hold = CountDownLatch(1)
        mac.pages["/api/pull-requests/diff"] = {
            if (lines.size > 3) hold.await(20, TimeUnit.SECONDS)
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(added("src/Total.kt", *lines.toTypedArray()))}}""").build()
        }
        mac.use {
            with(Phone()) {
                stopAtLines()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(800)
                lines = listOf("val zero = 0", "val half = 1") + lines
                tap("Review"); press("Added line 2"); until("a field") { sees("Comment on line 2") }
                type("Name the price")
                hold.countDown(); until("the newest") { sees("val zero = 0") }; turn(500)
                assertTrue("the same line: ${words()}", sees("Comment on line 4"))
                tap("Keep for review"); turn(300)
                assertTrue("${words()}", sees("Name the price"))
                tap("Finish review"); turn(900)
                assertTrue("${words()}", sees("Total.kt  ·  Line 4"))
                end()
            }
        }
    }
}

/** A push moves the files of a pull request from one page of them to the next. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class MovedFilesTest {
    @Test
    fun `a file that comes twice is listed once`() {
        val forge = StandInForge()
        val mac = forge.mac
        val firsts = AtomicInteger()
        val hold = CountDownLatch(1)
        mac.pages["/api/pull-requests/diff"] = { asked ->
            val cursor = json(asked.body!!.utf8())["cursor"].str()
            if (cursor == null && firsts.incrementAndGet() == 2) hold.await(35, TimeUnit.SECONDS)
            // A push moved Part5 onto the next page. Nothing new is visible until the third.
            val (numbers, next) = when (cursor) {
                null -> 1..5 to "2"
                "2" -> 5..5 to "3"
                "3" -> 6..6 to null
                else -> error("Unexpected cursor $cursor")
            }
            val patch = numbers.joinToString("") { added("src/Part$it.kt", "val a = $it") }
            val body = """{"patch":${JsonPrimitive(patch)},"nextCursor":${JsonPrimitive(next)}}"""
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(body).build()
        }
        mac.use {
            with(Phone()) {
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                // The detail page saved the first five files. Review opens from that copy
                // while it asks for the same page again. The reader never scrolls.
                until("the first page was saved") { sees("Load more files") }
                try {
                    tap("Review")
                    until("the saved changes") { firsts.get() == 2 && sees("val a = 5") }
                    tap("Files")
                    until("the incomplete count") { sees("5+ changed files") }
                    back()
                } finally {
                    hold.countDown()
                }
                until("both pages") { sees("Part6.kt") }
                turn(600)
                tap("Files"); turn(900); shot("moved-files")
                assertTrue("${words()}", sees("6 changed files"))
                end()
            }
        }
    }

    @Test
    fun `hiding all the files of the first page still shows the rest`() {
        val mac = StandInForge().mac
        val last = AtomicInteger()
        val hold = CountDownLatch(1)
        mac.pages["/api/pull-requests/diff"] = { asked ->
            val cursor = json(asked.body!!.utf8())["cursor"].str()
            if (cursor != null) {
                last.incrementAndGet()
                hold.await(35, TimeUnit.SECONDS)
            }
            val patch = if (cursor == null) added("src/test/PriceTest.kt", "test()") else added("src/Price.kt", "val price = 3")
            // A broken server returns the same next cursor on the second page.
            val body = """{"patch":${JsonPrimitive(patch)},"nextCursor":"after-tests"}"""
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body(body).build()
        }
        mac.use {
            with(Phone()) {
                graph.prefs[ReviewPrefs.hideTests] = true
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                try {
                    tap("Review")
                    until("more changes are on their way") { last.get() > 0 && sees("Show test files") }
                    assertFalse(words().toString(), sees("Only test files changed."))
                } finally {
                    hold.countDown()
                }
                until("the first unfiltered file") { sees("val price = 3") }
                turn(500)
                assertFalse(words().toString(), sees("PriceTest.kt"))
                assertEquals(1, last.get())
                end()
            }
        }
    }
}

/** A push that changes only what lies on the second page of the files. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LaterPageTest {
    @Test
    fun `reading again reads the later pages too`() {
        val forge = StandInForge()
        val mac = forge.mac
        var version = 1
        mac.pages["/api/pull-requests/diff"] = { asked ->
            val second = json(asked.body!!.utf8())["cursor"].str() != null
            val patch = if (second) added("src/Late.kt", "val late = $version") else added("src/Early.kt", "val early = 1")
            MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch)}${if (second) "" else ",\"nextCursor\":\"2\""}}""").build()
        }
        mac.use {
            with(Phone()) {
                stopAtLines()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); until("both pages") { sees("val late = 1") }; turn(500)
                version = 2
                tap("More"); tap("Reload"); turn(1_500)
                assertTrue("${words()}", sees("val late = 2"))
                assertTrue("${words()}", sees("val early = 1"))
                end()
            }
        }
    }
}

/** What was read in the changes of a pull request is read on its page as well. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReadFilesTest {
    @Test
    fun `a file ticked in the changes is ticked on the page`() {
        val forge = StandInForge()
        val mac = forge.mac
        mac.answers["pullRequests.setFilesViewed"] = { json("{}") }
        mac.use {
            with(Phone()) {
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                assertTrue("the files: ${words()}", sees("Total.kt"))
                assertFalse("${words()}", sees("1 read"))
                tap("Review"); tap("Read: src/Total.kt"); until("the tick") { mac.asked("pullRequests.setFilesViewed").isNotEmpty() }; turn(500)
                back(); turn(500); shot("read-files")
                assertTrue("${words()}", sees("1 read"))
                end()
            }
        }
    }
}

/** Boxes in a description, ticked faster than the host takes them. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TwoTicksTest {
    @Test
    fun `a second box is saved after the first`() {
        val forge = StandInForge()
        val mac = forge.mac
        var body = "Rounds once.\n\n- [ ] Refunds\n- [ ] Taxes"
        mac.answers["pullRequests.detail"] = { json(forge.pull().toString().replace("Rounds once.\\n\\n- [ ] Refunds", body.replace("\n", "\\n"))) }
        val taken = CountDownLatch(1)
        mac.answers["pullRequests.update"] = { asked -> taken.await(20, TimeUnit.SECONDS); body = asked["body"].str()!!; json("{}") }
        mac.use {
            with(Phone()) {
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Taxes") }; turn(500)
                press("Refunds"); tap("Tick"); until("the first") { mac.asked("pullRequests.update").isNotEmpty() }
                press("Taxes"); tap("Tick"); turn(500)
                assertEquals("one at a time", 1, mac.asked("pullRequests.update").size)
                taken.countDown(); turn(1_500)
                assertEquals("Rounds once.\n\n- [x] Refunds\n- [x] Taxes", body)
                assertEquals(2, mac.asked("pullRequests.update").size)
                end()
            }
        }
    }
}

/** An agent goes on while the page reads what it did. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LastEditTest {
    @Test
    fun `an edit during the reading is read as well`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        val state = AtomicInteger(1)
        val entered = CountDownLatch(1)
        val hold = CountDownLatch(1)
        fun status() = json("""{"local":{"files":${state.get()}}}""")
        mac.answers["subscribeVcsStatus"] = { status() }
        mac.answers["review.getDiffPreview"] = { state.get().let { now -> if (now == 2) { entered.countDown(); hold.await(20, TimeUnit.SECONDS) }; branch(added("a.kt", "val state = $now")) } }
        mac.thread("work", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.use {
            with(Phone()) {
                val host = join(mac)
                fun reads() = mac.asked("review.getDiffPreview").size
                follow("vitacode://threads/${host.id}/work/review")
                until("the changes") { sees("val state = 1") }; turn(900)
                val before = reads()
                state.set(2); mac.push("subscribeVcsStatus", status()); until("the earlier response is in flight") { entered.count == 0L && reads() > before }
                state.set(3); mac.push("subscribeVcsStatus", status()); turn(1_200)
                hold.countDown()
                until("the last edit", 8_000) { sees("val state = 3") }; turn(900)
                assertEquals("once for each", before + 2, reads())
                end()
            }
        }
    }
}

/** An agent ends a turn while somebody reads what the one before it changed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class NextTurnTest {
    @Test
    fun `whitespace is optional for turn patches and stale answers stay with their own filter`() {
        StandInMac().use { mac ->
            val point = """{"id":"c2","scopeId":"s","runId":"r2","ordinalWithinScope":2,"appRunOrdinal":2,"status":"ready","capturedAt":"${StandInMac.Then}","files":[{"path":"a.kt","kind":"modified","additions":1,"deletions":0}]}"""
            mac.thread("work", """{"title":"Round prices","status":"completed"}""", """{${StandInMac.Finished},"checkpoints":[$point],"checkpointScopes":[{"id":"s","cwd":"/project"}]}""")
            val reply = CountDownLatch(1)
            mac.answers["orchestration.getTurnDiff"] = { asked ->
                val ignored = asked["ignoreWhitespace"].toString() == "true"
                if (ignored) reply.await(20, TimeUnit.SECONDS)
                val code = if (ignored) "val filtered = 1" else "val original = 2"
                json("""{"diff":${JsonPrimitive(added("a.kt", code))}}""")
            }
            with(Phone()) {
                stopAtLines()
                val host = join(mac)
                graph.prefs[ReviewPrefs.reviewSource] = "latest-turn"
                follow("vitacode://threads/${host.id}/work/review")
                until("unfiltered patch") { sees("val original = 2") }
                try {
                    tap("More"); tap("Ignore whitespace")
                    until("filtered request") { mac.asked("orchestration.getTurnDiff").any { it["ignoreWhitespace"].toString() == "true" } }
                    tap("More"); tap("Ignore whitespace")
                    until("original restored while the filtered request is in flight") { !graph.prefs[ReviewPrefs.ignoreWhitespace] && sees("val original = 2") }
                } finally { reply.countDown() }
                turn(600)
                assertFalse(sees("val filtered = 1"))
                tap("More"); tap("Ignore whitespace")
                until("filtered patch") { sees("val filtered = 1") }
                assertTrue(graph.prefs[ReviewPrefs.ignoreWhitespace])
                end()
            }
        }
    }

    @Test
    fun `the turn that is read stays until the page is opened anew`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        fun turns(vararg numbers: Int) {
            val points = numbers.joinToString { """{"id":"c$it","scopeId":"s","runId":"r$it","ordinalWithinScope":$it,"appRunOrdinal":$it,"status":"ready","capturedAt":"${StandInMac.Then}","files":[{"path":"a.kt","kind":"modified","additions":1,"deletions":0}]}""" }
            mac.thread("work", """{"title":"Round prices","status":"completed"}""", """{${StandInMac.Finished},"checkpoints":[$points],"checkpointScopes":[{"id":"s","cwd":"/Users/sam/shop"}]}""")
        }
        turns(2)
        mac.answers["review.getDiffPreview"] = { branch(added("a.kt", "val branch = 1")) }
        mac.answers["orchestration.getTurnDiff"] = { asked -> json("""{"diff":${JsonPrimitive(added("a.kt", "val turn = ${asked["toTurnCount"]}"))}}""") }
        mac.use {
            with(Phone()) {
                stopAtLines()
                val host = join(mac)
                graph.prefs[ReviewPrefs.reviewSource] = "latest-turn"
                follow("vitacode://threads/${host.id}/work/review")
                until("the latest turn") { sees("val turn = 2") }; turn(600)
                press("Added line 1"); until("a field") { sees("Tell the agent") }; type("Why two?")
                turns(2, 3); turn(1_500); shot("next-turn")
                assertTrue("still there: ${words()}", sees("val turn = 2"))
                assertTrue("and the words: ${words()}", sees("Why two?"))
                assertFalse("${words()}", sees("val turn = 3"))
                back(); back(); turn(500)
                follow("vitacode://threads/${host.id}/work/review")
                until("the latest turn by now") { sees("val turn = 3") }
                end()
            }
        }
    }
}

/** A finger rests on the page while it opens. With every move of it the page is measured, also between two pictures. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TouchedChangesTest {
    @Test
    fun `the page goes on to the latest turn under a finger`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        mac.thread("work", """{"title":"Round prices","status":"completed"}""", """{${StandInMac.Finished},"checkpoints":[{"id":"c2","scopeId":"s","runId":"r2","ordinalWithinScope":2,"appRunOrdinal":2,"status":"ready","capturedAt":"${StandInMac.Then}","files":[{"path":"a.kt","kind":"modified","additions":1,"deletions":0}]}],"checkpointScopes":[{"id":"s","cwd":"/Users/sam/shop"}]}""")
        // To compare the branch takes longer than to tell of the turns.
        val compared = CountDownLatch(1)
        mac.answers["review.getDiffPreview"] = { compared.await(20, TimeUnit.SECONDS); branch(added("a.kt", "val branch = 1")) }
        mac.answers["orchestration.getTurnDiff"] = { json("""{"diff":${JsonPrimitive(added("a.kt", "val turn = 2"))}}""") }
        val drawn = CountDownLatch(1)
        mac.beforeThread = { drawn.await(20, TimeUnit.SECONDS) }
        mac.use {
            with(Phone()) {
                stopAtLines()
                val host = join(mac)
                graph.prefs[ReviewPrefs.reviewSource] = "latest-turn"
                // The phone hangs right after the first picture of the page, so the turns are there before the second one.
                val main = Handler(Looper.getMainLooper())
                fun afterPicture() {
                    if (sees("Changes on the branch")) { drawn.countDown(); Thread.sleep(500) } else Choreographer.getInstance().postFrameCallback { main.post(::afterPicture) }
                }
                afterPicture()
                follow("vitacode://threads/${host.id}/work/review", wait = 0)
                val down = SystemClock.uptimeMillis()
                fun finger(action: Int) = MotionEvent.obtain(down, SystemClock.uptimeMillis(), action, 500f, 1_100f, 0).let { activity.dispatchTouchEvent(it); it.recycle() }
                finger(MotionEvent.ACTION_DOWN)
                until("the first picture") { finger(MotionEvent.ACTION_MOVE); idle(16); finger(MotionEvent.ACTION_MOVE); drawn.count == 0L }
                finger(MotionEvent.ACTION_CANCEL)
                until("the latest turn", 8_000) { sees("val turn = 2") }
                compared.countDown()
                end()
            }
        }
    }
}
