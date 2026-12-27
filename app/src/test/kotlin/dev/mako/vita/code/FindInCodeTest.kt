package dev.mako.vita.code

import dev.mako.vita.code.testing.StandInMac
import kotlinx.serialization.json.JsonPrimitive
import mockwebserver3.MockResponse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A thread's changes are looked through, with the files that are folded. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindInChangesTest {
    @Test
    fun `next and previous go through every file and open a folded one`() {
        fun lines(name: String, vararg hits: Int) = (1..120).joinToString("\n") { if (it in hits) "val price$it = 1" else "$name line $it" }
        val copy = WorkingCopy(StandInMac("""{"attachmentUploads":true}"""), "a.kt" to lines("a", 3, 90), "b.kt" to lines("b", 60))
        copy.mac.use {
            with(Phone()) {
                eachLine()
                val host = join(copy.mac)
                changesOf(host); until("the changes") { sees("a line 1") }; turn(600)
                tap("Read: a.kt"); tap("Read: b.kt"); turn(500)
                tap("More"); tap("Find")
                write("Find in these changes", "PRICE"); until("the first") { sees("1 of 3") && sees("val price3 = 1") }; turn(400); shot("find-changes")
                tap("Next"); until("further down") { sees("2 of 3") && sees("val price90 = 1") }
                tap("Next"); until("in the next file, which was folded") { sees("3 of 3") && sees("val price60 = 1") }
                tap("Next"); until("round to the first") { sees("1 of 3") && sees("val price3 = 1") }
                tap("Previous"); until("and back") { sees("3 of 3") && sees("val price60 = 1") }
                write("Find in these changes", "nowhere"); until("nothing") { sees("Nothing matches") }
                back(); turn(400)
                assertTrue("Back closes the search and not the page: ${words()}", sees("Changes on the branch") && !sees("Find in these changes"))
                end()
            }
        }
    }
}

/** A pull request of which only the first page is there. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FindInPartTest {
    @Test
    fun `a search says when it could not look everywhere`() {
        val forge = StandInForge()
        val mac = forge.mac
        val patch = "diff --git a/src/Total.kt b/src/Total.kt\nnew file mode 100644\n--- /dev/null\n+++ b/src/Total.kt\n@@ -0,0 +1,2 @@\n+val price = 1\n+val total = price\n"
        val large = "diff --git a/src/Large.kt b/src/Large.kt\n--- a/src/Large.kt\n+++ b/src/Large.kt\n"
        mac.pages["/api/pull-requests/diff"] = { MockResponse.Builder().code(200).setHeader("Content-Type", "application/json").body("""{"patch":${JsonPrimitive(patch + large)},"omittedFileStats":[{"path":"src/Large.kt","additions":90000,"deletions":0}],"withheldFilesReadable":true}""").build() }
        mac.use {
            with(Phone()) {
                eachLine()
                join(mac)
                go("Pull requests"); press("sam/shop number 1"); until("the pull request") { sees("Rounds once.") }; turn(500)
                tap("Review"); until("the changes") { sees("val price = 1") }; turn(500)
                tap("More"); tap("Find"); write("Find in these changes", "price"); until("both") { sees("1 of 2") }; turn(400); shot("find-part")
                assertTrue("${words()}", sees("Only what has loaded is searched."))
                end()
            }
        }
    }
}
