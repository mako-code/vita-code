package dev.mako.vita.code.home

import dev.mako.vita.code.data.Drafts
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Scope
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun HomeStage.top(words: String) = places(Regex("^" + Regex.escape(words))).values.first()

/** What waits for the user: one question open, the others as rows that say where they are. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1580dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeRequestsTest {
    private fun StandInMac.asks(id: String, title: String, secondsAgo: Long) {
        val at = Instant.now().minusSeconds(secondsAgo)
        thread(id, """{"title":"$title","status":"running","activityRunStatus":"running","latestRunId":"r","activeRunId":"r","activityRunStartedAt":"$at","pendingRuntimeRequest":{"id":"q-$id","kind":"command","createdAt":"$at"}}""")
    }

    private fun StandInMac.works(id: String, title: String) {
        val at = Instant.now()
        thread(id, """{"title":"$title","status":"running","activityRunStatus":"running","latestRunId":"r","activeRunId":"r","activityRunStartedAt":"$at"}""")
    }

    @Test
    fun `one request stands open, a touch opens another, and an answer leads to the next`() = StandInMac().use { mac ->
        mac.asks("one", "Clean the build", 90)
        mac.asks("two", "Drop the old table", 60)
        mac.asks("three", "Publish the site", 30)
        mac.works("busy", "Round the totals")
        HomeStage(mac) { HomePane(it) }.use { stage ->
            fun open() = listOf("one", "two", "three").filter { stage.sees("Allow $it") }
            stage.until("the first") { open() == listOf("one") }
            stage.watch(700)
            stage.shot("requests-first")
            assertTrue("the others are in sight", stage.sees("Drop the old table") && stage.sees("Publish the site"))
            assertTrue("and counted among those that work", stage.sees("3 waiting"))
            stage.press("Drop the old table")
            stage.until("the second instead") { open() == listOf("two") }
            assertEquals("no chat was opened for it", emptyList<String>(), stage.opened)
            mac.asks("four", "Sign the release", 300)
            stage.until("another one asks") { stage.sees("Sign the release") }
            stage.watch(700)
            assertEquals("which leaves the open one alone", listOf("two"), open())
            assertFalse(stage.sees("Allow four"))
            mac.works("two", "Drop the old table")
            stage.until("exactly one of the others is next") { !stage.sees("Allow two") && listOf("one", "three", "four").count { stage.sees("Allow $it") } == 1 }
        }
    }

    @Test
    fun `with several computers a request names its project and its computer`() = StandInMac().use { mac ->
        StandInMac(id = "second").use { other ->
            other.projects = listOf("""{"id":"w","title":"Website","workspaceRoot":"/Users/sam/website","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""")
            mac.asks("one", "Clean the build", 90)
            other.thread("web", """{"title":"Publish the site","projectId":"w","status":"running","activityRunStatus":"running","latestRunId":"r","activeRunId":"r","activityRunStartedAt":"${Instant.now()}","pendingRuntimeRequest":{"id":"q","kind":"command","createdAt":"${Instant.now()}"}}""")
            HomeStage(mac, other) { HomePane(it) }.use { stage ->
                stage.until("both") { stage.sees("Clean the build") && stage.sees("Publish the site") }
                stage.watch(600)
                stage.font = 2f
                stage.watch(600)
                stage.shot("requests-large")
                for (project in listOf("Shop", "Website")) assertTrue("$project in ${stage.words()}", stage.words().any { (project + Between + StandInMac.Label) in it })
            }
        }
    }

    @Test
    fun `what only some of the chosen threads allow is said before they are deleted`() = StandInMac().use { mac ->
        StandInMac(id = "second").use { guest ->
            guest.scopes = guest.scopes - Scope.OrchestrationOperate.wire
            mac.thread("mine", """{"title":"Fix the cart"}""")
            guest.thread("theirs", """{"title":"Read the logs"}""")
            HomeStage(mac, guest) { HomePane(it) }.use { stage ->
                stage.until("both") { stage.sees("Fix the cart") && stage.sees("Read the logs") }
                stage.press("Filter and more"); stage.watch(600)
                val menu = listOf("Reset filters", "Select threads", "Arrange threads", "Gallery", "Archive").filter { stage.sees(it) }
                assertEquals("the pages it leads to come last", listOf("Select threads", "Arrange threads", "Gallery", "Archive"), menu)
                assertTrue("${stage.top("Arrange threads")}", stage.top("Arrange threads") < stage.top("Archive"))
                stage.press("Select threads"); stage.watch(600)
                stage.press("Select visible")
                stage.until("two") { stage.sees("2 selected") }
                stage.press("More actions"); stage.watch(600)
                stage.press("Delete (1)"); stage.watch(500)
                assertTrue("${stage.words()}", stage.sees("Delete 1 thread for good? 1 can’t be deleted from here and stays."))
                stage.shot("delete-some")
                assertTrue("nothing is gone before the yes", mac.asked("thread.delete").isEmpty())
            }
        }
    }
}

/** Home with nothing on it leads on. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeLeadsOnTest {
    @Test
    fun `a connected computer without threads offers to start one, once`() = StandInMac().use { mac ->
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.until("the offer") { stage.sees("No threads yet") && stage.sees("Start a new thread") }
            stage.watch(600)
            stage.shot("empty-start")
            assertEquals("the only project has no second way", 1, stage.words().count { it == "Start a new thread" })
            stage.press("Start a new thread")
            assertEquals(listOf(Route.NewThread(mac.id, "p").toString()), stage.opened)
        }
    }

    @Test
    fun `a computer out of reach comes before the drafts on this phone, with the way back to it`() = StandInMac().use { mac ->
        HomeStage(mac) { HomePane(it) }.use { stage ->
            stage.graph.drafts.open(Drafts.task()).setText("Write release notes")
            stage.until("the draft") { stage.sees("Write release notes") }
            assertFalse("Reconnect" in stage.words())
            mac.away = true
            // A status line can say “Reconnecting” before the button arrives.
            stage.until("the way back", 40_000) { "Reconnect" in stage.words() }
            stage.watch(600)
            stage.shot("offline-draft")
            assertTrue(stage.sees("Threads show up here once ${StandInMac.Label} is connected."))
            assertTrue("above the draft", stage.top("Reconnect") < stage.top("Write release notes"))
            mac.away = false
            stage.press("Reconnect")
            stage.until("connected", 40_000) { stage.online && "Reconnect" !in stage.words() }
            assertTrue(stage.sees("Write release notes"))
        }
    }
}
