package dev.mako.vita.code

import android.view.View
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import java.time.Instant
import mockwebserver3.MockResponse
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Two agents at work and two results, as in the drawing. */
class Day(val mac: StandInMac = StandInMac()) : AutoCloseable {
    private fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()

    init {
        mac.projects = listOf("s" to "Settings", "w" to "Website", "p" to "Print").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/${name.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
    }

    /** With so many [steps] in its own list, and so many of them [done]. The one it is at says what it [does]. */
    fun works(id: String, title: String, project: String, minutes: Long, does: String, steps: Int = 1, done: Int = 0) {
        val run = """{"id":"$id-r","ordinal":1,"status":"running","requestedAt":"${ago(minutes)}","startedAt":"${ago(minutes)}"}"""
        val items = (0..<steps).joinToString(",") { """{"id":"s$it","text":"${if (it == done) does else "Step $it"}","status":"${if (it < done) "completed" else if (it == done) "running" else "pending"}"}""" }
        val list = """{"id":"todo","threadId":"$id","runId":"$id-r","ordinal":2,"status":"running","updatedAt":"${ago(0)}","type":"todo_list","steps":[$items]}"""
        mac.thread(id, """{"title":"$title","projectId":"$project","status":"running","activityRunStatus":"running","activeRunId":"$id-r","latestRunId":"$id-r","activityRunStartedAt":"${ago(minutes)}","latestRunStartedAt":"${ago(minutes)}","updatedAt":"${ago(0)}"}""", """{"runs":[$run]}""")
        mac.pages["/api/orchestration/threads/$id/bounded"] = { MockResponse.Builder().code(200).body("""{"snapshotSequence":1,"projection":{"thread":{"id":"$id"},"runs":[$run],"messages":[],"turnItems":[$list]}}""").build() }
        lists[id] = list
        mac.answers["orchestration.getTurnItem"] = { asked -> json("""{"item":${lists[asked.toString().substringAfter("\"threadId\":\"").substringBefore('"')]}}""") }
    }

    private val lists = HashMap<String, String>()

    fun asks(id: String, title: String, project: String, minutes: Long, prompt: String) = mac.thread(
        id, """{"title":"$title","projectId":"$project","status":"running","activityRunStatus":"running","activeRunId":"$id-r","latestRunId":"$id-r","activityRunStartedAt":"${ago(minutes)}","latestRunStartedAt":"${ago(minutes)}","updatedAt":"${ago(0)}","pendingRuntimeRequest":{"id":"$id-q","kind":"command","createdAt":"${ago(1)}"}}""",
        """{"runs":[{"id":"$id-r","ordinal":1,"status":"running","userMessageId":"u1","requestedAt":"${ago(minutes)}","startedAt":"${ago(minutes)}"}],"runtimeRequests":[{"id":"$id-q","kind":"command","status":"pending","createdAt":"${ago(1)}","responseCapability":{"type":"live"}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"$id","sourceItemId":"$id-i","item":{"id":"$id-i","threadId":"$id","runId":"$id-r","ordinal":2,"status":"in_progress","updatedAt":"${ago(1)}","requestId":"$id-q","type":"approval_request","requestKind":"command","prompt":"$prompt"}}]}""",
    )

    fun rests(id: String, title: String, project: String, minutes: Long, said: String, read: Boolean = true) =
        mac.thread(id, """{"title":"$title","projectId":"$project","status":"completed","latestRunId":"$id-r","latestRunRequestedAt":"${ago(minutes + 9)}","latestRunStartedAt":"${ago(minutes + 9)}","latestRunCompletedAt":"${ago(minutes)}","latestUserMessageAt":"${ago(minutes + 9)}","updatedAt":"${ago(minutes)}","lastVisitedAt":"${ago(if (read) 0 else minutes + 5)}","latestVisibleMessage":{"id":"$id-m","role":"assistant","text":"$said","updatedAt":"${ago(minutes)}"}}""")

    fun first() = works("one", "Faster settings page", "s", 14, "Running the tests of the settings", 5, 3)
    fun second() = works("two", "New start page", "w", 3, "Comparing the two pictures")
    fun results(read: Boolean = true) {
        rests("three", "Receipt as PDF", "p", 125, "Printing works on A4 and Letter now", read)
        rests("four", "Round the tax once", "s", 245, "All 31 tests pass")
    }

    override fun close() = mac.close()
}

/** Draws the card of those who work, and what lies below it, into VITA_PICTURES. */
abstract class WorkingPictures(private val name: String, private val light: Boolean = false, private val font: Float = 1f, private val more: Phone.(Day) -> Unit = {}, private val set: Day.() -> Unit) {
    @Before fun wanted() = assumeTrue(System.getenv("VITA_PICTURES") != null)

    @Test
    fun picture() = Day().use { day ->
        day.set()
        RuntimeEnvironment.setFontScale(font)
        withTestPhone {
            graph.prefs[AppearancePrefs.mode] = if (light) ThemeMode.Light else ThemeMode.Dark
            join(day.mac)
            val receipt = "Receipt as PDF"
            until("Home shows the sample threads") { sees("Faster settings page") || sees(receipt) }
            turn(3_000)
            shot(name)
            more(day)

            // With large text the first finished thread can be below the lazy list's viewport.
            if (places(receipt).isEmpty()) {
                scroll(activity.window.decorView.height * 0.5f)
                until("the first finished thread after scrolling") { places(receipt).isNotEmpty() }
                turn(600)
                shot("$name-results")
            }
        }
    }
}

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingTwoPictures : WorkingPictures("two", more = { day ->
    day.asks("two", "New start page", "w", 3, "cp new.png old.png")
    until("it waits") { sees("cp new.png old.png") }
    turn(1_500)
    shot("waits")
}, set = { first(); second(); results() })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingSixPictures : WorkingPictures("six", set = {
    first(); second(); results(read = false)
    works("a", "Search by colour", "w", 48, "Building the app", 20, 13)
    works("b", "Move payments to the new API", "s", 71, "Reading PaymentForm.kt", 8, 2)
    works("c", "Shipping for islands", "p", 1, "Reading the price list")
    works("d", "Emails in dark mode", "w", 0, "Drawing the header again", 1)
})

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingOnePictures : WorkingPictures("one", set = { first(); results() })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingNonePictures : WorkingPictures("none", set = { results(read = false) })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingLightPictures : WorkingPictures("light", light = true, set = { first(); second(); results() })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "de-w320dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingLargePictures : WorkingPictures("german-320-200", font = 2f, set = { first(); second(); results() })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingMirroredPictures : WorkingPictures("rtl", more = {
    // The app has no language of its own that runs from the right.
    activity.window.decorView.layoutDirection = View.LAYOUT_DIRECTION_RTL
    turn(1_000)
    shot("rtl")
}, set = { first(); second(); results() })

@RunWith(PicturesOnRequest::class)
@Config(sdk = [35], qualifiers = "w1280dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorkingTabletPictures : WorkingPictures("tablet", set = { first(); second(); results() })
