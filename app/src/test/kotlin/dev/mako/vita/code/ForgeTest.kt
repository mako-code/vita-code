package dev.mako.vita.code

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.SavedDraft
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference
import kotlinx.serialization.builtins.MapSerializer
import kotlinx.serialization.builtins.serializer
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

/** A computer with a project on a forge, and the pull requests and issues there. */
internal class StandInForge {
    val mac = StandInMac("""{"pullRequests":true,"issues":true,"attachmentUploads":true}""")
    private val now = System.currentTimeMillis()
    fun ago(minutes: Int) = JsonPrimitive(java.time.Instant.ofEpochMilli(now - minutes * 60_000L).toString())

    /** What others would see of the user. Reads are not in it. */
    val writes = listOf(
        "pullRequests.runAction", "pullRequests.comment", "pullRequests.submitReview", "pullRequests.requestReviewers", "pullRequests.setLabels", "pullRequests.update",
        "pullRequests.setReaction", "pullRequests.replyToThread", "pullRequests.setThreadResolution", "issues.update", "issues.comment", "issues.setState", "issues.react",
    )
    val sent get() = mac.calls.filter { it.method in writes }

    fun row(number: Int, title: String, more: String = "", minutes: Int = number) =
        """{"provider":"github","host":"github.com","projectId":"p","repository":"sam/shop","number":$number,"title":${JsonPrimitive(title)},"url":"https://github.com/sam/shop/pull/$number","author":{"login":"lena"},"state":"open","additions":12,"deletions":3,"createdAt":${ago(900)},"updatedAt":${ago(minutes)}$more}"""

    @Volatile var rows = listOf(row(1, "Round prices half up"), row(2, "Keep a draft while offline"), row(3, "Tidy up settings"))
    @Volatile var provider = """{"host":"github.com","kind":"github","configured":true}"""
    @Volatile var errors = ""
    @Volatile var artifacts = false
    @Volatile var detail = """"state":"open","isDraft":true"""
    @Volatile var issues = listOf("Old endpoint goes away", "Refunds are slow")

    private val actions = """["merge","ready","draft","close","reopen","update-branch"]"""
    fun pull() = json(
        """{"provider":"github","projectId":"p","repository":"sam/shop","number":1,"title":"Round prices half up","body":"Rounds once.\n\n- [ ] Refunds","url":"https://github.com/sam/shop/pull/1","author":{"login":"sam"},"viewer":"sam",
        "mergeability":"mergeable","baseComparison":"behind","behindBy":2,"headBranch":"sam/round","headSha":"a1b2c3d4","baseBranch":"main","changedFiles":1,"additions":12,"deletions":3,"createdAt":${ago(900)},"updatedAt":${ago(9)},"mergeCapabilities":{"squash":true},
        "capabilities":{"artifacts":$artifacts,"comment":true,"actions":$actions,"mergeMethods":["squash"],"updateMethods":["merge","rebase"],"reactions":true,"labels":true,"edit":{"changeRequest":true,"comment":true},"review":{"inlineComment":true,"reply":true,"resolve":true,"verdicts":["comment","approve"]},"reviewers":{"request":true,"listCandidates":true}},
        "viewerPermissions":{"actions":$actions,"comment":true,"resolve":true,"verdicts":["comment","approve"],"requestReviewers":true,"updateMethods":["merge","rebase"],"labels":true,"editChangeRequest":true},$detail}""",
    )

    init {
        mac.answers["pullRequests.list"] = { json("""{"viewers":{"github.com":"sam"},"providers":[$provider],"entries":[${rows.joinToString()}],"errors":[$errors]}""") }
        mac.answers["pullRequests.detail"] = { pull() }
        mac.answers["pullRequests.activity"] = {
            json("""{"comments":[],"reviewThreads":[{"id":"t1","path":"src/Total.kt","line":2,"canResolve":true,"comments":[{"id":"x","author":{"login":"ivy"},"body":"Should this round half up?","createdAt":${ago(58)}}]}],"commits":[{"oid":"a1b2c3d4e5","messageHeadline":"Round totals half up","committedDate":${ago(90)},"additions":12,"deletions":4}],"reactions":[{"content":"heart","count":2}]}""")
        }
        mac.answers["pullRequests.reviewerCandidates"] = { json("""{"candidates":[{"kind":"user","id":"u-ivy","login":"ivy"},{"kind":"user","id":"u-omar","login":"omar"}]}""") }
        mac.answers["pullRequests.labelCandidates"] = { json("""{"candidates":[{"name":"payments","color":"1f883d"},{"name":"needs docs"}]}""") }
        mac.answers["pullRequests.filesViewed"] = { json("""{"files":[]}""") }
        mac.answers["pullRequests.invalidate"] = { json("{}") }
        writes.forEach { method -> mac.answers[method] = { json("{}") } }
        mac.answers["issues.list"] = {
            val entries = issues.mapIndexed { at, title -> """{"projectId":"p","projectTitle":"Shop","tracker":"github","host":"github.com","scope":"sam/shop","key":"${90 + at}","displayKey":"#${90 + at}","title":${JsonPrimitive(title)},"url":"https://github.com/sam/shop/issues/${90 + at}","state":{"category":"open","name":"Open"},"createdAt":${ago(900)},"updatedAt":${ago(5 + at)}}""" }
            json("""{"trackers":[{"tracker":"github","host":"github.com","configured":true}],"entries":[${entries.joinToString()}]}""")
        }
        val patch = "diff --git a/src/Total.kt b/src/Total.kt\n--- a/src/Total.kt\n+++ b/src/Total.kt\n@@ -1,3 +1,3 @@\n class Cart {\n-    fun total() = 1\n+    fun total() = 2\n }\n"
        mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch)}}""").build() }
    }
}

private fun Phone.nodes(): List<SemanticsNode> {
    fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
    return roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
}

/** Touches the row whose spoken words begin with [words]. */
internal fun Phone.press(words: String) {
    fun row() = nodes().lastOrNull { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { it.startsWith(words) } && node.config.getOrNull(SemanticsActions.OnClick) != null }
    until("a row that says $words") { row() != null }
    row()!!.config[SemanticsActions.OnClick].action!!()
    turn(500)
}

/** Writes into the field called [label], whatever else can be written in beneath. */
internal fun Phone.write(label: String, words: String) {
    fun field() = nodes().lastOrNull { node -> node.config.getOrNull(SemanticsActions.SetText)?.action != null && generateSequence(node) { it.parent }.take(2).any { label in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() } }
    until("the field $label") { field() != null }
    field()!!.config[SemanticsActions.SetText].action!!(AnnotatedString(words))
    turn(200)
}

/** Reads the list in front again, as TalkBack asks for it. */
internal fun Phone.refreshPage() {
    nodes().flatMap { it.config.getOrNull(SemanticsActions.CustomActions).orEmpty() }.last { it.label == "Reload" || it.label.startsWith("Refresh") }.action()
    turn(600)
}

private fun Phone.openPull(forge: StandInForge) {
    until("the pull request") { sees("Rounds once.") }
    turn(500)
    assertEquals("reading sends nothing", emptyList<String>(), forge.sent.map { it.method })
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w360dp-h688dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeLinksTest {
    @Test
    fun `the artifact link opens once and the host can block an immediate merge`() {
        val forge = StandInForge()
        forge.detail = """"state":"open","unresolvedThreadsBlockMerge":true"""
        forge.artifacts = true
        forge.mac.use { mac ->
            mac.answers["pullRequests.artifacts"] = { json("""{"items":[]}""") }
            with(Phone()) {
                join(mac)
                val page = "https://github.com/sam/shop/pull/1/artifacts"
                follow("vitacode://pull-requests/${mac.id}/p/sam%2Fshop/1?url=${android.net.Uri.encode(page)}")
                until("artifacts for this version") { sees("This version has no artifacts.") }
                turn(650)
                shot("review-artifacts")
                back()
                until("back on the request") { sees("Resolve all review threads before merging.") }
                turn(700)
                assertFalse("a blocked request cannot be merged", "Merge" in spoken())
                assertEquals(1, mac.asked("pullRequests.artifacts").size)
                assertTrue(forge.sent.isEmpty())
                shot("review-unresolved")
                end()
            }
        }
    }
}

/** Nothing others can see leaves the phone before it was asked for, and nothing leaves it twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeAskTest {
    @Test
    fun `what others will see is asked for once`() {
        val forge = StandInForge()
        val mac = forge.mac
        mac.use {
            with(Phone()) {
                join(mac)
                go("Pull requests"); press("sam/shop number 1")
                openPull(forge)
                fun sent() = forge.sent.map { it.method.substringAfter('.') + (it.payload["action"].str()?.let { action -> " $action" } ?: "") }

                // The white button of the bar.
                tap("Mark ready"); shot("ask-ready")
                assertEquals("one touch is no order", emptyList<String>(), sent())
                back()
                assertEquals("Back is a no", emptyList<String>(), sent())
                tap("Mark ready"); tap("Mark ready for review"); until("the order") { sent().isNotEmpty() }
                assertEquals(listOf("runAction ready"), sent())
                turn(400)

                // The branch of others is written to as well.
                val before = sent().size
                tap("Branch"); tap("Update with a merge"); turn(900); shot("ask-update")
                assertEquals("asks first", before, sent().size)
                back(); back()

                // People are asked for a review by a button, and not by putting a sheet away.
                tap("Reviews"); tap("Request review"); until("the people") { sees("omar") }
                tap("omar"); shot("ask-reviewer"); back(); turn(700)
                assertEquals("a sheet that is put away sends nothing", before, sent().size)

                // Words that are on their way are not sent again.
                val answered = CountDownLatch(1)
                mac.answers["pullRequests.comment"] = { answered.await(20, TimeUnit.SECONDS); json("{}") }
                tap("More"); tap("Add a comment"); write("Write a comment", "Looks good"); tap("Post comment"); until("the comment leaves") { mac.asked("pullRequests.comment").isNotEmpty() }
                back(); turn(400)
                if (!sees("Posting")) { tap("More"); tap("Add a comment"); turn(300) }
                assertTrue("it says that it is on its way: ${words()}", sees("Posting"))
                answered.countDown(); turn(800)
                assertEquals(1, mac.asked("pullRequests.comment").size)
                end()
            }
        }
    }
}

/** What the lists and the capsule say about how much there is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeListTest {
    @Test
    fun `a list says no more than it knows`() {
        val forge = StandInForge()
        val mac = forge.mac
        mac.use {
            with(Phone()) {
                join(mac)
                fun count(place: String): String? { places(); return valueOf(place).also { back() } }
                go("Pull requests"); until("the list") { sees("3 open") }
                assertEquals("3 open", count("Pull requests"))

                // A search without a find says so once, and the cross in its field takes the words away.
                tap("Search pull requests"); write("Search pull requests", "zebra"); until("nothing") { sees("Nothing matches") }; turn(400); shot("list-nothing")
                assertEquals("said once: ${words()}", 1, words().count { "Nothing matches" in it })
                tap("Clear search"); until("all of them") { sees("3 open") }; tap("Cancel"); turn(400)

                // What was closed on its page is gone from the list and from the number.
                mac.answers["pullRequests.runAction"] = { forge.rows = forge.rows.drop(1); json("{}") }
                press("sam/shop number 1"); openPull(forge)
                tap("More"); tap("Close pull request"); assertEquals(emptyList<String>(), forge.sent.map { it.method })
                tap("Close pull request"); until("the order") { forge.sent.isNotEmpty() }
                back(); until("one less") { sees("2 open") }
                assertEquals("2 open", count("Pull requests"))

                // One project that cannot be read leaves a lower bound.
                forge.errors = """{"projectId":"q","projectTitle":"Website","message":"The repository was not found."}"""
                forge.rows = forge.rows.take(1)
                refreshPage(); until("a lower bound") { sees("1+ open") }; shot("list-error")
                assertEquals("1+ open", count("Pull requests"))

                // Nobody signed in is not nothing open.
                forge.errors = ""; forge.rows = emptyList()
                forge.provider = """{"host":"github.com","kind":"github","configured":false,"detail":"Sign in to GitHub on this computer."}"""
                refreshPage(); until("the way out") { sees("Sign in to GitHub on this computer.") }; turn(500); shot("list-sign-in")
                assertFalse("it cannot know that: ${words()}", sees("Nothing open"))
                assertEquals("nor can the capsule", null, count("Pull requests"))

                go("Issues"); until("the issues") { sees("2 open") }
                assertEquals("2 open", count("Issues"))
                forge.issues = forge.issues.take(1)
                refreshPage(); until("one less") { sees("1 open") }
                assertEquals("1 open", count("Issues"))
                end()
            }
        }
    }
}

/** What is written about a line is not lost, whatever is touched and whatever happens to the code meanwhile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LineWordsTest {
    @Test
    fun `words about a line stay until they are sent or put away`() {
        val forge = StandInForge()
        val mac = forge.mac
        fun work(lines: String) {
            val patch = "diff --git a/src/Cart.kt b/src/Cart.kt\nnew file mode 100644\n--- /dev/null\n+++ b/src/Cart.kt\n@@ -0,0 +1,${lines.lines().size} @@\n" + lines.lines().joinToString("\n") { "+$it" } + "\n"
            mac.answers["review.getDiffPreview"] = {
                json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"${patch.hashCode()}"}]}""")
            }
        }
        work("class Cart {\n    fun total() = 1\n}")
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.use {
            with(Phone()) {
                // As with TalkBack, every line is a stop of its own.
                org.robolectric.Shadows.shadowOf(app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                val host = join(mac)

                // A pull request.
                go("Pull requests"); press("sam/shop number 1"); openPull(forge)
                tap("Review"); press("Added line 2")
                until("a field for words") { sees("Keep for review") }
                write("Comment on line 2", "Name the rounding"); shot("line-words")
                press("Line 1")
                assertTrue("another line takes the words over: ${words()}", sees("Name the rounding"))
                back()
                assertFalse("Back closes the field", sees("Name the rounding"))
                assertTrue("and stays in the changes: ${words()}", sees("Added line 2"))
                tap("Undo"); assertTrue("not lost: ${words()}", sees("Name the rounding"))
                tap("Keep for review"); turn(300)
                assertTrue("it waits under its line", sees("Name the rounding"))
                assertEquals("on this phone alone", emptyList<String>(), forge.sent.map { it.method })
                // It is changed, and another line is touched before that was kept.
                tap("Name the rounding"); write("Comment on line 1", "Name the rounding mode"); press("Added line 2")
                assertTrue("the change is kept: ${words()}", sees("Name the rounding mode"))
                assertTrue("and the new field is empty: ${words()}", sees("Comment on line 2") && words().count { "Name the rounding" in it } == 1)
                back(); back(); back(); back()

                // The changes of a thread, whose agent goes on.
                follow("vitacode://threads/${host.id}/done/review")
                press("Added line 2"); until("a field for words") { sees("Tell the agent") }
                write("Tell the agent about these lines", "Why one?")
                work("import java.math\n\nclass Cart {\n    fun total() = 1\n}")
                tap("More"); tap("Reload"); until("the new state") { sees("Added line 4") }; turn(400); shot("line-moved")
                assertTrue("the agent's work takes no words away: ${words()}", sees("Why one?"))
                val order = words()
                assertTrue("they follow their line: $order", order.indexOfFirst { "Added line 4" in it } < order.indexOfFirst { "Why one?" in it } && order.indexOfFirst { "Why one?" in it } < order.indexOfFirst { "Added line 5" in it })
                // Other lines are quoted before that was sent.
                nodes().last { node -> node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().any { "Added line 1" in it } && node.config.getOrNull(SemanticsActions.OnLongClick)?.action != null }.config[SemanticsActions.OnLongClick].action!!(); turn(300)
                tap("Quote"); press("Added line 2"); turn(300)
                assertTrue("and neither does a quote: ${words()}", sees("Why one?"))
                end()
            }
        }
    }
}

/** Long lists, two computers, and the files of a thread. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeWayTest {
    private fun Phone.scroll(by: Float) {
        nodes().last { node -> node.config.getOrNull(SemanticsActions.ScrollBy)?.action != null && (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }.config[SemanticsActions.ScrollBy].action!!(0f, by)
        turn(700)
    }
    private fun Phone.rows() = nodes().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.filter { it.startsWith("sam/shop number") }.map { it.substringBefore(",") }

    @Test
    fun `a reader finds their way back`() {
        val forge = StandInForge()
        val mac = forge.mac
        val other = StandInMac("""{"pullRequests":true,"issues":true}""", id = "second")
        forge.rows = (1..80).map { forge.row(it, "Change $it") }
        other.answers["pullRequests.list"] = { json("""{"providers":[{"host":"gitlab.com","kind":"gitlab","configured":true}],"entries":[]}""") }
        other.answers["issues.list"] = { json("""{"entries":[]}""") }
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        val folders = mapOf(
            "" to listOf("src" to "directory", ".github" to "directory", ".env.example" to "file", "notes.md" to "file"),
            "src" to listOf("src/deep" to "directory"), "src/deep" to listOf("src/deep/er" to "directory"), "src/deep/er" to listOf("src/deep/er/Cart.kt" to "file"),
        )
        mac.answers["projects.listEntries"] = { asked ->
            json("""{"entries":[${folders[asked["directoryPath"].str().orEmpty()].orEmpty().joinToString { (path, kind) -> """{"path":"$path","kind":"$kind"}""" }}]}""")
        }
        mac.answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
        mac.answers["projects.readFile"] = { json("""{"relativePath":"notes.md","contents":"# Notes\n\n![a chart](100% done.png)\n\nWhat we found.","byteLength":60}""") }
        mac.use {
            other.use {
                with(Phone()) {
                    val host = join(mac)
                    join(other)
                    go("Pull requests"); until("a long list") { sees("80 open") }
                    val top = places("Change 5").first().top
                    // As far as the search can still be reached.
                    scroll(260f)
                    val before = places("Change 5").first().top
                    assertTrue("further down: $top, $before", before < top - 100)
                    tap("Search pull requests"); write("Search pull requests", "Change 7"); until("fewer") { "sam/shop number 7" in rows() }
                    tap("Cancel"); turn(700)
                    assertEquals("back where the search began", before, places("Change 5").first().top, 2f)

                    scroll(-260f)
                    other.away = true
                    var closest = Float.MAX_VALUE
                    fun watch() { closest = minOf(closest, places("Change 1").minOf { it.top } - places("Yours").first().bottom) }
                    until("which one is away") { watch(); sees("Can’t reach Studio Mac") }
                    repeat(30) { frame(); watch() }; shot("list-away")
                    assertTrue("no row lies over what stands above it, closest $closest", closest > 0f)
                    assertTrue("${words()}", sees("Can’t reach Studio Mac"))
                    assertTrue("the rest is there", rows().isNotEmpty())

                    follow("vitacode://threads/${host.id}/done/files")
                    until("the folder") { sees(".env.example") }
                    listOf("src", "deep", "er").forEach { name -> tap(name); turn(200) }
                    assertTrue("every folder opens in its place: ${words()}", sees("Cart.kt")); shot("files-deep")
                    // The app goes on when a page breaks, which must not hide that it did.
                    var broke: Throwable? = null
                    CrashLog.rescue.let { rescue -> CrashLog.rescue = { error -> broke = broke ?: error; rescue?.invoke(error) == true } }
                    CrashLog.reopen.let { reopen -> CrashLog.reopen = { broke = broke ?: IllegalStateException("The lists were opened again"); reopen?.invoke() == true } }
                    fun guards() = Class.forName("dev.mako.vita.code.thread.FeedGuard").let { type ->
                        (type.declaredFields.first { it.name == "all" }.apply { isAccessible = true }.get(null) as Map<*, *>).values.mapNotNull { guard -> type.getDeclaredField("last").apply { isAccessible = true }.get(guard) as Throwable? }
                    }
                    runCatching { tap("notes.md") }.onFailure { throw AssertionError("the page broke, guards: ${guards().map { it.stackTraceToString().take(3_000) }}", broke ?: it) }
                    until("the preview") { sees("What we found.") }; turn(700); shot("files-markdown")
                    assertTrue("a percent sign in a name is no trouble: ${words()}", sees("What we found."))
                    assertEquals("nothing broke unseen", listOf<Throwable?>(null), listOf(broke) + guards())
                    end()
                }
            }
        }
    }
}

/** A computer whose T3 Code is too old for a list is a computer all the same. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class OldComputerTest {
    @Test
    fun `nobody is asked for a computer they have`() = StandInMac().use { mac ->
        with(Phone()) {
            join(mac)
            for (place in listOf("Pull requests", "Issues")) {
                go(place); until("what to do about it") { sees("Update T3 Code on it.") }; turn(300); shot("old-$place")
                assertFalse("$place: ${words()}", sees("Add a computer"))
            }
            end()
        }
    }
}

/** A list that was read further than its first page, while others go on working. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeDeepTest {
    @Test
    fun `what was merged leaves the list, however far it was read`() = mergedLeaves("")
}

/** The same with a project that nobody can read, which every page tells of anew. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeDeepErrorTest {
    @Test
    fun `what was merged leaves the list also while another project can't be read`() = mergedLeaves("""{"projectId":"q","projectTitle":"Old","message":"No access"}""", "+")
}

private fun mergedLeaves(errors: String, more: String = "") {
    val forge = StandInForge()
    val mac = forge.mac
    forge.rows = (1..50).map { forge.row(it, "Change $it") }
    mac.answers["pullRequests.list"] = { asked ->
        val from = asked["cursors"].obj()?.get("github.com sam/shop").str()?.toInt() ?: 0
        val next = if (from + 30 < forge.rows.size) "\"github.com sam/shop\":\"${from + 30}\"" else ""
        json("""{"viewers":{"github.com":"sam"},"providers":[${forge.provider}],"entries":[${forge.rows.drop(from).take(30).joinToString()}],"errors":[$errors],"truncated":${next.isNotEmpty()},"nextCursors":{$next}}""")
    }
    mac.streams += "pullRequests.subscribeRefreshes"
    mac.answers["pullRequests.subscribeRefreshes"] = { json("{}") }
    mac.use {
        with(Phone()) {
            join(mac)
            go("Pull requests"); until("the first page") { sees("30+ open") }
            nodes().last { node -> node.config.getOrNull(SemanticsActions.ScrollBy)?.action != null && (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }.config[SemanticsActions.ScrollBy].action!!(0f, 9_000f)
            until("the rest") { mac.asked("pullRequests.list").any { "cursors" in it } }; turn(600)
            nodes().last { node -> node.config.getOrNull(SemanticsActions.ScrollBy)?.action != null && (node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f) > 0f }.config[SemanticsActions.ScrollBy].action!!(0f, -90_000f)
            until("all of them") { sees("50$more open") }
            // One of the first page and one of the second.
            forge.rows = forge.rows.filterIndexed { at, _ -> at != 2 && at != 44 }
            mac.push("pullRequests.subscribeRefreshes", json("{}"))
            until("two less", 8_000) { sees("48$more open") }
            end()
        }
    }
}

/** Trackers write the same label and the same person in their own ways. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeSpellingTest {
    @Test
    fun `a chosen label or person is the one offered now, however it is written`() {
        val forge = StandInForge()
        val mac = forge.mac
        val offered = AtomicReference("Bug" to "Sam")
        mac.answers["issues.candidates"] = { offered.get().let { (label, person) -> json("""{"labels":[{"name":"$label"},{"name":"docs"}],"assignees":[{"id":"1","login":"$person"},{"id":"2","login":"lena"}]}""") } }
        // Whatever is filtered by, the trackers have the same two.
        mac.answers["issues.list"].let { all -> mac.answers["issues.list"] = { asked -> json(all!!(asked).toString().replace("\"updatedAt\"", "\"labels\":[{\"name\":\"bug\"}],\"assignees\":[{\"login\":\"sam\"}],\"updatedAt\"")) } }
        mac.use {
            with(Phone()) {
                join(mac)
                fun close() = repeat(3) { if (sees("Search labels") || sees("Search people") || sees("Order")) back() }
                go("Issues"); until("the issues") { sees("2 open") }
                tap("Filter"); tap("Labels"); tap("Bug"); turn(400); close()
                offered.set("bug" to "sam")
                tap("Filter"); tap("Labels"); until("what is offered") { sees("docs") }; turn(400); shot("labels-spelling")
                assertEquals("one row, as for any other: ${words()}", words().count { it == "docs" }, words().count { it == "bug" || it == "Bug" })
                close()
                offered.set("bug" to "Sam")
                tap("Filter"); tap("Assignee"); tap("Sam"); turn(400); close()
                offered.set("bug" to "sam")
                tap("Filter"); tap("Assignee"); until("who is offered") { sees("lena") }; turn(400); shot("people-spelling")
                assertEquals("one row, as for any other: ${words()}", words().count { it == "lena" }, words().count { it.equals("sam", true) })
                end()
            }
        }
    }
}

/** The changes of a thread that was deleted meanwhile. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class GoneThreadTest {
    @Test
    fun `a link to the changes of a deleted thread breaks nothing`() = StandInMac().use { mac ->
        mac.gone += "gone"
        with(Phone()) {
            val host = join(mac)
            follow("vitacode://threads/${host.id}/gone/review")
            until("the page") { sees("Changes show up here once the agent has worked in this thread.") }
            turn(600)
            assertEquals("nothing broke unseen", emptyList<String>(), CrashLog.read(app).map { it.message })
            end()
        }
    }
}

/** The changes of a thread stay open while its agent goes on and nobody looks. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class UnseenChangesTest {
    @Test
    fun `changes are read again only for somebody who sees them`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        val now = java.time.Instant.now()
        mac.thread("work", """{"title":"Round prices","activeRunId":"r1","latestRunId":"r1","status":"running","activityRunStatus":"running","activityRunStartedAt":"$now","latestRunStartedAt":"$now"}""", "{${StandInMac.Running}}")
        val state = AtomicInteger(1)
        fun status() = json("""{"local":{"files":${state.get()}}}""")
        mac.answers["subscribeVcsStatus"] = { status() }
        mac.answers["review.getDiffPreview"] = {
            val patch = "diff --git a/a.kt b/a.kt\nnew file mode 100644\n--- /dev/null\n+++ b/a.kt\n@@ -0,0 +1 @@\n+val state = ${state.get()}\n"
            json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"${state.get()}"}]}""")
        }
        mac.use {
            with(Phone()) {
                val host = join(mac)
                fun edit() { state.incrementAndGet(); mac.push("subscribeVcsStatus", status()) }
                fun reads() = mac.asked("review.getDiffPreview").size
                follow("vitacode://threads/${host.id}/work/review")
                until("the changes") { sees("val state = 1") }; turn(600)
                edit(); until("what the agent did, at once") { sees("val state = 2") }; turn(600)

                val both = mac.followed("orchestration.subscribeThread/work")
                leave()
                val left = reads()
                edit(); turn(1_500); edit(); turn(1_500)
                assertEquals("nobody sees it", left, reads())
                assertTrue("nor is the conversation followed once more than by its chat", mac.followed("orchestration.subscribeThread/work") < both)
                come(); until("the newest state") { sees("val state = 4") }; turn(600)
                val seen = reads()
                leave(); come(); turn(1_500)
                assertEquals("nothing has changed since", seen, reads())
                end()
            }
        }
    }
}

/** The page is left while the computer still looks at the working copy. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LeftEarlyTest {
    @Test
    fun `whoever left before the state was known gets the newest one too`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        val state = AtomicInteger(1)
        var known = "{}"
        mac.answers["subscribeVcsStatus"] = { json(known) }
        mac.answers["review.getDiffPreview"] = {
            val patch = "diff --git a/a.kt b/a.kt\nnew file mode 100644\n--- /dev/null\n+++ b/a.kt\n@@ -0,0 +1 @@\n+val state = ${state.get()}\n"
            json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"${state.get()}"}]}""")
        }
        mac.use {
            with(Phone()) {
                val host = join(mac)
                follow("vitacode://threads/${host.id}/done/review")
                until("the changes") { sees("val state = 1") }; turn(600)
                leave()
                state.set(2); known = """{"local":{"files":2}}"""
                come(); until("the newest state") { sees("val state = 2") }
                end()
            }
        }
    }
}

/** Words that were not sent yet, after Android has ended the app. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordsKeptTest {
    @Test
    fun `what was written about an issue, a line or in a description outlives the app`() {
        val forge = StandInForge()
        val mac = forge.mac
        mac.answers["issues.detail"] = {
            json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away","url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(900)},"updatedAt":${forge.ago(5)},"writable":true,
                "capabilities":{"edit":true,"comment":true},"viewerPermissions":{"edit":true,"comment":true},"body":"The provider turns it off."}""")
        }
        val patch = "diff --git a/src/Cart.kt b/src/Cart.kt\nnew file mode 100644\n--- /dev/null\n+++ b/src/Cart.kt\n@@ -0,0 +1,2 @@\n+class Cart {\n+}\n"
        mac.answers["review.getDiffPreview"] = { json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"1"}]}""") }
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.use {
            with(Phone()) {
                fun reading() = org.robolectric.Shadows.shadowOf(app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                reading()
                var host = join(mac)
                fun issue() { follow("vitacode://issues"); press("shop #90"); until("the issue") { sees("The provider turns it off.") } }
                fun lines() { follow("vitacode://threads/${host.id}/done/review"); press("Added line 2"); until("a field for words") { sees("Tell the agent") } }
                issue(); tap("Comment"); write("Write a comment", "I take the refunds"); back()
                tap("More"); tap("Edit description"); write("Description", "The provider turns it off in March."); back()
                follow("vitacode://threads/${host.id}/done/review")
                press("Added line 2"); write("Tell the agent about these lines", "Why a class?")
                val serializer = MapSerializer(String.serializer(), SavedDraft.serializer())
                until("the review draft was persisted") { graph.vault.read("drafts", serializer)?.values?.any { it.text == "Why a class?" } == true }

                // The process ends, and another one begins with what is on the disk.
                app.onCreate()
                graph.prefs[dev.mako.vita.code.first.FirstPrefs.step] = dev.mako.vita.code.first.Step.Done
                kill(); host = join(mac)
                issue(); tap("Comment"); turn(300); shot("kept-comment")
                assertTrue("the comment: ${words()}", sees("I take the refunds")); back()
                tap("More"); tap("Edit description"); turn(300)
                assertTrue("the description: ${words()}", sees("The provider turns it off in March.")); back()
                lines()
                assertTrue("the words about a line: ${words()}", sees("Why a class?"))
                end()
            }
        }
    }
}

/** A description that was changed and put back while others go on working. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WordsPutBackTest {
    @Test
    fun `a description that was put back as it was is no change that waits`() {
        val forge = StandInForge()
        val mac = forge.mac
        val body = AtomicReference("The provider turns it off.")
        mac.answers["issues.detail"] = {
            json("""{"projectId":"p","tracker":"github","host":"github.com","scope":"sam/shop","key":"90","displayKey":"#90","title":"Old endpoint goes away","url":"https://github.com/sam/shop/issues/90","state":{"category":"open","name":"Open"},"createdAt":${forge.ago(900)},"updatedAt":${forge.ago(5)},"writable":true,
                "capabilities":{"edit":true,"comment":true},"viewerPermissions":{"edit":true,"comment":true},"body":"${body.get()}"}""")
        }
        mac.use {
            with(Phone()) {
                org.robolectric.Shadows.shadowOf(app.getSystemService(android.view.accessibility.AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                join(mac)
                fun issue() { follow("vitacode://issues"); press("shop #90"); until("the issue") { sees(body.get()) } }
                issue(); tap("More"); tap("Edit description")
                write("Description", "The provider turns it off in March."); write("Description", "The provider turns it off."); back()
                body.set("It is off since Monday.")
                issue(); tap("More"); tap("Edit description"); turn(300)
                assertTrue("the field has what it says now: ${words()}", !sees("The provider turns it off."))
                end()
            }
        }
    }
}
