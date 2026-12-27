package dev.mako.vita.code

import android.view.accessibility.AccessibilityManager
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.io.File
import java.util.concurrent.atomic.AtomicInteger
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

/** The working copy of a thread, whose files an agent goes on changing. */
internal class WorkingCopy(val mac: StandInMac, vararg first: Pair<String, String>) {
    val files = LinkedHashMap(first.toMap())
    private val round = AtomicInteger(1)
    /** What the computer's prints begin with. It names the same change anew once that is committed. */
    var prints = "wt"
    /** The changes are too many to come at once. */
    var large = false

    private fun patch(path: String) = "diff --git a/$path b/$path\nnew file mode 100644\n--- /dev/null\n+++ b/$path\n@@ -0,0 +1,${files.getValue(path).lines().size} @@\n" + files.getValue(path).lines().joinToString("") { "+$it\n" }
    private fun status() = json("""{"local":{"files":${round.get()}}}""")

    init {
        mac.answers["subscribeVcsStatus"] = { status() }
        mac.answers["review.getDiffPreview"] = { asked ->
            val wanted = (asked["files"].arr().orEmpty().map { it.obj()?.get("path").str() } + asked["file"].obj()?.get("path").str()).filterNotNull()
            val shown = if (wanted.isEmpty()) files.keys.toList() else wanted
            val stats = shown.joinToString { """{"path":"$it","changeType":"new","additions":${files.getValue(it).lines().size},"deletions":0,"fingerprint":"$prints-${files.getValue(it).hashCode()}"}""" }
            val cut = large && wanted.isEmpty()
            json("""{"cwd":"/Users/sam/shop","sources":[{"id":"b","kind":"branch-range","title":"Branch","baseRef":"main","diff":${JsonPrimitive(if (cut) "" else shown.joinToString("", transform = ::patch))},"diffHash":"$prints ${files.hashCode()}","truncated":$cut,"files":[$stats]}]}""")
        }
        mac.thread("work", """{"title":"Round prices","status":"completed"}""", "{${StandInMac.Finished}}")
    }

    /** The agent does something, and the computer says so. */
    fun change(what: () -> Unit) { what(); round.incrementAndGet(); mac.push("subscribeVcsStatus", status()) }
}

internal fun Phone.eachLine() = shadowOf(app.getSystemService(AccessibilityManager::class.java)).setTouchExplorationEnabled(true)
internal fun Phone.changesOf(host: EnvironmentConnection, thread: String = "work") = follow("vitacode://threads/${host.id}/$thread/review")

/** A file somebody has read is read only as long as it stays as it was. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangedSinceReviewTest {
    @Test
    fun `a file that the agent changes again is open again and says so`() {
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to "val a = 1", "b.kt" to "val b = 1")
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val host = join(copy.mac)
                changesOf(host); until("the changes") { sees("val a = 1") && sees("val b = 1") }; turn(600)
                tap("Read: a.kt"); tap("Read: b.kt"); turn(600)
                assertFalse("what was read is folded: ${words()}", sees("val a = 1") || sees("val b = 1"))

                copy.change { copy.files["b.kt"] = "val b = 2" }
                until("the new lines, without a touch") { sees("val b = 2") }; turn(500); shot("changed-since")
                assertEquals("only that one: ${words()}", 1, words().count { it == "Changed since review" })
                assertEquals("On" to "Off", valueOf("Read: a.kt") to valueOf("Read: b.kt"))
                assertFalse("the other one stays folded: ${words()}", sees("val a = 1"))

                tap("Read: b.kt"); turn(500)
                assertFalse("read once more: ${words()}", sees("Changed since review") || sees("val b = 2"))

                // The same change has another print once it is committed.
                val before = copy.mac.asked("review.getDiffPreview").size
                copy.change { copy.prints = "blob" }
                until("it is read again") { copy.mac.asked("review.getDiffPreview").size > before }; turn(1_200)
                assertEquals("a commit changes no line: ${words()}", "On" to "On", valueOf("Read: a.kt") to valueOf("Read: b.kt"))
                assertFalse("${words()}", sees("Changed since review"))
                end()
            }
        }
    }
}

/** The same where the changes are so many that the lines of each file come on their own. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ChangedInLargeReviewTest {
    @Test
    fun `the lines are asked for before anybody says that a file has changed`() {
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to "val a = 1", "b.kt" to "val b = 1").apply { large = true }
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val host = join(copy.mac)
                changesOf(host); until("the changes") { sees("val a = 1") && sees("val b = 1") }; turn(600)
                tap("Read: a.kt"); tap("Read: b.kt"); turn(600)
                copy.change { copy.prints = "blob"; copy.files["b.kt"] = "val b = 2" }
                until("the new lines") { sees("val b = 2") }; turn(900)
                assertTrue("${words()}", sees("Changed since review"))
                assertEquals("only one has changed: ${words()}", "On" to "Off", valueOf("Read: a.kt") to valueOf("Read: b.kt"))
                end()
            }
        }
    }
}

/** Ticks are there again after the app was ended, for as long as their computer is. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class TicksKeptTest {
    @Test
    fun `what was read outlives the app and goes with its computer`() {
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to "val a = 1", "b.kt" to "val b = 1", "c.kt" to "val c = 1")
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val saved = File(app.filesDir, "read-files.json")
                var host = join(copy.mac)
                changesOf(host); until("the changes") { sees("val a = 1") && sees("val b = 1") }; turn(600)
                tap("Read: a.kt"); tap("Read: b.kt")
                until("it is on the disk") { saved.exists() && "b.kt" in saved.readText() }

                // The process ends, and the agent goes on before another one begins. The page is left before: the computer of a test is
                // not among the saved ones, and what was read there would go with it before it is joined again.
                back(); back(); turn(300)
                app.onCreate()
                graph.prefs[FirstPrefs.step] = Step.Done
                copy.files["b.kt"] = "val b = 2"
                kill(); host = join(copy.mac)
                changesOf(host); until("the changes") { sees("val c = 1") && sees("val b = 2") }; turn(900); shot("ticks-kept")
                assertEquals("${words()}", listOf("On", "Off", "Off"), listOf("a", "b", "c").map { valueOf("Read: $it.kt") })
                assertFalse("folded, as it was left: ${words()}", sees("val a = 1"))
                assertTrue("changed while the app was away: ${words()}", sees("Changed since review"))

                wait { graph.environments.remove(host.id) }
                until("nothing of that computer is left") { "a.kt" !in saved.readText() }
                end()
            }
        }
    }
}

/** Files that were read can be left out of a thread's changes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HideReadFilesTest {
    @Test
    fun `read files are hidden and counted, and come back when they change`() {
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to "val a = 1", "b.kt" to "val b = 1", "c.kt" to "val c = 1")
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val host = join(copy.mac)
                changesOf(host); until("the changes") { sees("val a = 1") && sees("val c = 1") }; turn(600)
                tap("Read: a.kt"); tap("Read: b.kt")
                tap("More"); tap("Hide read files"); turn(900); shot("hide-read")
                assertFalse("${words()}", sees("a.kt") || sees("b.kt"))
                assertTrue("how many there are: ${words()}", sees("3 files  ·  2 hidden") && sees("Show 2 read files"))

                tap("Read: c.kt"); turn(500)
                assertTrue("what is ticked now stays under the finger: ${words()}", sees("c.kt"))

                copy.change { copy.files["b.kt"] = "val b = 2" }
                until("a changed file is back") { sees("val b = 2") }; turn(500)
                assertTrue("${words()}", sees("Changed since review") && sees("1 hidden"))
                tap("Read: b.kt"); back(); turn(500)

                changesOf(host); until("nothing is left to read") { sees("You have read every file.") }; shot("hide-read-all")
                tap("Show them again"); turn(900)
                assertTrue("${words()}", listOf("a.kt", "b.kt", "c.kt").all(::sees) && !sees("hidden"))
                end()
            }
        }
    }
}
