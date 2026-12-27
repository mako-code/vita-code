package dev.mako.vita.code.home

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import mockwebserver3.MockResponse
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What two computers have put away. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveTest {
    private fun thread(id: String, title: String, more: String = "") =
        """{"id":"$id","projectId":"p","title":"$title","modelSelection":{"instanceId":"codex","model":"m"},"providerInstanceId":"codex","runtimeMode":"full-access","interactionMode":"default","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","archivedAt":"${StandInMac.Then}"$more}"""

    private fun StandInMac.keeps(vararg threads: String) {
        answers["orchestration.getArchivedShellSnapshot"] = { json("""{"projects":[${projects[0]}],"threads":[${threads.joinToString()}]}""") }
    }

    @Test
    fun `a tap opens an archived thread directly and keeps it archived`() = StandInMac().use { mac ->
        mac.keeps(thread("draft", "Review the draft"), thread("other", "Sort the photos"))
        HomeStage(mac) { ArchiveScreen(Route.Archive(query = "draft")) }.use { stage ->
            stage.until("archive") { stage.sees("Review the draft") }
            stage.rest(500)
            assertFalse(stage.sees("Sort the photos"))
            stage.triage("archive")
            stage.press("Review the draft")
            assertEquals(listOf("draft"), stage.opened)
            assertTrue(mac.asked("thread.unarchive").isEmpty())
        }
    }

    @Test
    fun `a search can continue in the archive with the same words`() = StandInMac().use { mac ->
        mac.thread("a", """{"title":"Choose a photo"}""")
        mac.answers["orchestration.searchThreads"] = { json("""{"matches":[]}""") }
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.press("Search threads")
            stage.type("annual report")
            stage.until("archive offered") { stage.sees("Search archive") }
            stage.triage("search-archive")
            stage.press("Search archive")
            assertEquals(listOf(Route.Archive(query = "annual report").toString()), stage.opened)
        }
    }

    @Test
    fun `rows leave out what their heading says, and the search can be cleared`() = StandInMac().use { one ->
        StandInMac(id = "second", label = "Attic Mac").use { two ->
            one.keeps(
                thread("a", "Polish the prompt", ""","latestVisibleMessage":{"id":"m","role":"assistant","text":"The greeting is shorter now, and the examples are gone.","updatedAt":"${StandInMac.Then}"}"""),
                thread("b", "Polish the prompt", ""","branch":"t3/shorter-prompt""""), thread("c", "Draft a reply"),
            )
            two.keeps(thread("d", "Sort the photos"))
            HomeStage(one, two) { ArchiveScreen(Route.Archive()) }.use { stage ->
                stage.until("both") { stage.sees("Draft a reply") && stage.sees("Sort the photos") }
                stage.rest(400)
                stage.shot("archive")
                val words = stage.words()
                for (mac in listOf("Studio Mac", "Attic Mac")) assertEquals("$mac stands in its heading and nowhere else: $words", 1, words.count { mac in it })
                assertTrue("what tells two of the same name apart: $words", stage.sees("The greeting is shorter now") && stage.sees("shorter-prompt"))

                assertFalse(stage.sees("Clear search"))
                stage.type("ask across")
                stage.until("nothing") { stage.sees("No archived thread matches “ask across”.") }
                stage.watch(200)
                stage.shot("archive-nothing")
                stage.press("Clear search")
                stage.until("all of them again") { stage.sees("Draft a reply") }
                stage.dark = false
                stage.font = 2f
                stage.rest(400)
                stage.shot("archive-large-light")
            }
        }
    }
}

/** The long swipe is the same friendly movement as on Home. Deleting is the button behind it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ArchiveSwipeTest {
    @Test
    fun `a full swipe brings a thread back and deletes nothing`() = StandInMac().use { mac ->
        val row = """{"id":"a","projectId":"p","title":"Draft a reply","modelSelection":{"instanceId":"codex","model":"m"},"providerInstanceId":"codex","runtimeMode":"full-access","interactionMode":"default","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}","archivedAt":"${StandInMac.Then}"}"""
        mac.answers["orchestration.getArchivedShellSnapshot"] = { json("""{"projects":[${mac.projects[0]}],"threads":[$row]}""") }
        // A snapshot can arrive before Android has learned what this phone can do.
        mac.pages["/api/auth/session"] = { MockResponse.Builder().code(503).build() }
        HomeStage(mac, waitForPermissions = false) { ArchiveScreen(Route.Archive()) }.use { stage ->
            val connection = stage.graph.environments.connections.value!!.single()
            stage.until("the archive while permissions are unavailable") {
                connection.permissionCheck.value == EnvironmentConnection.PermissionCheck.Failed && stage.sees("Draft a reply")
            }
            assertFalse("Unarchive" in stage.offers("Draft a reply"))
            mac.pages.remove("/api/auth/session")
            connection.retryPermissions()
            stage.until("actions on the same row") { "Unarchive" in stage.offers("Draft a reply") }
            stage.rest(600)
            stage.pull("Draft a reply", 385f, 35f)
            stage.until("it comes back") { mac.asked("thread.unarchive").isNotEmpty() }
            assertTrue(mac.asked("thread.delete").isEmpty())
        }
    }
}
