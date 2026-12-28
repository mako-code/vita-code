package dev.mako.vita.code

import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.ByteArrayOutputStream
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What was true once and is not now, or not known. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ForgeNowTest {
    @Test
    fun `old approvals and blocked checks look like what they are`() {
        val forge = StandInForge()
        val mac = forge.mac
        forge.detail = """"state":"open","checks":[{"name":"lint","status":"success"},{"name":"CI","status":"action-required"}],"workflowApprovalsRequired":1"""
        mac.answers["pullRequests.detail"] = { json(forge.pull().toString().replace("\"provider\":\"github\"", "\"provider\":\"gitlab\"")) }
        val reactions = AtomicReference("""[{"content":"heart","count":2}]""")
        mac.answers["pullRequests.activity"] = {
            json("""{"comments":[
                {"id":"1","kind":"review","author":{"login":"ivy"},"body":"","createdAt":${forge.ago(80)},"reviewState":"APPROVED","approvalConfirmed":false},
                {"id":"2","kind":"review","author":{"login":"ivy"},"body":"","createdAt":${forge.ago(70)},"reviewState":"DISMISSED"},
                {"id":"3","kind":"review","author":{"login":"omar"},"body":"","createdAt":${forge.ago(60)},"reviewState":"APPROVED","approvalConfirmed":false},
                {"id":"4","kind":"review","author":{"login":"lena"},"body":"","createdAt":${forge.ago(50)},"reviewState":"APPROVED","approvalConfirmed":true}
            ],"commits":[],"reactions":${reactions.get()}}""")
        }
        mac.use {
            with(Phone()) {
                join(mac)
                go("Pull requests"); press("sam/shop number 1")
                until("the pull request") { sees("Rounds once.") }; turn(500); shot("now-blocked")
                assertTrue("they wait for somebody: ${words()}", sees("Checks blocked") && sees("1 of 2"))
                assertFalse(sees("Checks running") || sees("Checks passed"))
                tap("Approved"); turn(300); shot("now-reviews")
                assertTrue("one approval is left: ${words()}", sees("Approved by lena"))
                assertFalse("${words()}", sees("ivy") || sees("omar"))
                back()

                // Two quick taps show at once. The host hears of the second only after it has answered the first.
                val answered = List(2) { CountDownLatch(1) }
                mac.answers["pullRequests.setReaction"] = { asked -> answered[if (asked["reacted"].bool() == true) 0 else 1].await(20, TimeUnit.SECONDS); json("{}") }
                fun heart() = tap("heart")
                press("2 reactions: heart"); heart(); press("3 reactions: heart"); heart()
                fun taps() = mac.asked("pullRequests.setReaction").map { it["reacted"].bool() }
                until("the first") { taps().isNotEmpty() }; elapsed(500)
                assertEquals("the second waits for its turn", listOf(true), taps())
                assertTrue("and shows already: ${words()}", words().any { it.startsWith("2 reactions: heart") })
                answered[0].countDown(); until("the second") { taps().size == 2 }
                assertEquals(listOf(true, false), taps())
                answered[1].countDown(); turn(900)
                // Then the user reacts on the web, and the computer tells of it.
                reactions.set("""[{"content":"heart","count":3,"viewerHasReacted":true}]""")
                tap("Activity"); turn(400); shot("now-activity")
                for (word in listOf("Previously approved", "Approval withdrawn", "Approved")) assertTrue("$word: ${words()}", sees(word))
                back(); refreshPage()
                until("what the host says now") { words().any { it.startsWith("3 reactions: heart") } }
                end()
            }
        }
    }
}

/** A list that could not be read, and is tried again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FailedListTest {
    @Test
    fun `a list that failed stays failed until it has an answer`() {
        val forge = StandInForge()
        val mac = forge.mac
        val rows = mac.answers.getValue("pullRequests.list")
        mac.answers["pullRequests.list"] = { throw Refusal("PullRequestOperationError", "The host is down.") }
        mac.use {
            with(Phone()) {
                val host = join(mac)
                go("Pull requests"); until("that it failed") { sees("The host is down.") }; turn(400); shot("now-failed")
                val asked = mac.asked("pullRequests.list").size
                val held = CountDownLatch(1)
                mac.answers["pullRequests.list"] = { held.await(30, TimeUnit.SECONDS); rows(it) }
                fun still() = assertTrue("neither gone nor looking: ${words()}", (sees("The host is down.") || sees("The connection was lost.")) && !sees("Looking"))
                refreshPage(); repeat(30) { still(); turn() }
                // The connection is lost and made again while it is tried.
                mac.away = true; until("the loss") { still(); host.link.value != Link.Online }
                mac.away = false; until("it is back") { still(); host.link.value == Link.Online && mac.asked("pullRequests.list").size > asked + 1 }
                repeat(20) { still(); turn() }
                held.countDown(); until("the list") { sees("3 open") }
                assertFalse("${words()}", sees("The host is down.") || sees("The connection was lost."))
                end()
            }
        }
    }
}

/** What is open stays open when the computer goes out of reach, comes back, and goes again. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FileStaysTest {
    @Test
    fun `a lost connection closes no file`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.answers["projects.listEntries"] = { json("""{"entries":[{"path":"Cart.kt","kind":"file"},{"path":"shop.zip","kind":"file"},{"path":"page.html","kind":"file"}]}""") }
        mac.answers["filesystem.getMetadata"] = { json("""{"entries":[{"kind":"file"}]}""") }
        val source = json("""{"relativePath":"Cart.kt","contents":"class Cart {\n    fun total() = 1\n}\n","byteLength":36}""")
        mac.answers["projects.readFile"] = { source }
        mac.answers["assets.createUrl"] = { asked -> json("""{"relativeUrl":"/api/assets/${asked["resource"].obj()!!["path"].str()!!.substringAfterLast('.')}","expiresAt":${System.currentTimeMillis() + 600_000}}""") }
        val packed = ByteArrayOutputStream().also { ZipOutputStream(it).use { zip -> listOf("readme.txt", "src/a.kt").forEach { name -> zip.putNextEntry(ZipEntry(name)); zip.write("What is in $name".toByteArray()); zip.closeEntry() } } }.toByteArray()
        mac.stored["zip"] = StandInMac.Stored("shop.zip", packed)
        mac.use {
            with(Phone()) {
                val host = join(mac)
                fun lose() { mac.away = true; until("the loss") { host.link.value != Link.Online }; turn(300) }
                fun find() { mac.away = false; until("the way back", 40_000) { host.link.value == Link.Online } }
                fun open(name: String) { follow("vitacode://threads/${host.id}/done/files"); until("the folder") { sees(name) }; tap(name) }

                open("Cart.kt"); until("the code") { sees("fun total() = 1") }
                lose(); assertTrue("offline: ${words()}", sees("fun total() = 1"))
                // It is read once more when the computer is back, and that gets lost as well. For five seconds the first read would do.
                turn(5_200)
                val stuck = CountDownLatch(1)
                mac.answers["projects.readFile"] = { stuck.await(30, TimeUnit.SECONDS); source }
                val reads = mac.asked("projects.readFile").size
                find(); until("another read") { mac.asked("projects.readFile").size > reads }
                lose(); stuck.countDown(); assertTrue("cut off while reading: ${words()}", sees("fun total() = 1"))
                find(); turn(600); assertTrue("back: ${words()}", sees("fun total() = 1"))
                back()

                open("shop.zip"); until("what is in it") { sees("readme.txt") }
                lose(); assertTrue("an archive that is on the phone: ${words()}", sees("readme.txt")); shot("stays-zip")
                tap("readme.txt"); until("its text") { sees("What is in readme.txt") }
                find(); turn(600); assertTrue("${words()}", sees("What is in readme.txt"))
                end()
            }
        }
    }
}

/** Going back and forth between what a thread changed on its branch and what is not committed yet. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ReviewReturnTest {
    private fun Phone.parts(): List<SemanticsNode> {
        fun roots(view: View): List<RootForTest> = (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()
        return roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }
    }

    @Test
    fun `a part of the review keeps its place`() {
        val mac = StandInMac("""{"attachmentUploads":true}""")
        mac.thread("done", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
        mac.answers["review.getDiffPreview"] = {
            val sources = listOf("branch-range" to "Cart", "working-tree" to "Till").joinToString { (kind, name) ->
                val patch = "diff --git a/src/$name.kt b/src/$name.kt\nnew file mode 100644\n--- /dev/null\n+++ b/src/$name.kt\n@@ -0,0 +1,400 @@\n" + (1..400).joinToString("") { "+val row$it = $it\n" }
                """{"id":"$kind","kind":"$kind","title":"$kind","baseRef":"main","diff":${JsonPrimitive(patch)},"diffHash":"$name"}"""
            }
            json("""{"cwd":"/Users/sam/shop","sources":[$sources]}""")
        }
        mac.use {
            with(Phone()) {
                shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
                val host = join(mac)
                follow("vitacode://threads/${host.id}/done/review")
                fun top() = parts().flatMap { it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() }.firstNotNullOfOrNull { Regex("""^Added line (\d+)""").find(it)?.groupValues?.get(1)?.toInt() } ?: 0
                until("the changes") { sees("Cart.kt") && top() == 1 }
                fun length(node: SemanticsNode) = node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.maxValue?.invoke() ?: 0f
                // The code lies on top of everything else that scrolls.
                val code = parts().last { "Added line 1" in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty().joinToString().substringBefore(":") }
                generateSequence(code) { it.parent }.first { length(it) > 0f }.config[SemanticsActions.ScrollBy].action!!(0f, 6_000f)
                var place = 0
                until("it rests") { place = top(); turn(300); place > 1 && top() == place }
                assertTrue("further down: $place", place > 20)
                tap("Changes on the branch"); tap("Not committed"); until("the other part") { sees("Till.kt") }; turn(400)
                assertEquals("which begins at its top", 1, top())
                tap("Not committed"); tap("Changes on the branch"); until("the first part") { sees("Cart.kt") }; turn(400)
                assertEquals("where the reader was", place, top())
                end()
            }
        }
    }
}
