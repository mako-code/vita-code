package dev.mako.vita.code

import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.protocol.str
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A working day on a made-up computer, for the whole app to show. */
internal fun workday() = StandInMac().apply {
    fun ago(minutes: Long) = Instant.now().minusSeconds(minutes * 60).toString()
    fun said(id: String, text: String, minutes: Long) = """"latestVisibleMessage":{"id":"$id-m","role":"assistant","text":${kotlinx.serialization.json.JsonPrimitive(text)},"updatedAt":"${ago(minutes)}"},"latestRunCompletedAt":"${ago(minutes)}","updatedAt":"${ago(minutes)}""""
    fun running(id: String, minutes: Long) = """"status":"running","activityRunStatus":"running","activeRunId":"$id-r","latestRunId":"$id-r","activityRunStartedAt":"${ago(minutes)}","latestRunStartedAt":"${ago(minutes)}","updatedAt":"${ago(0)}""""
    projects = listOf("p" to "Shop", "q" to "Website").map { (id, name) -> """{"id":"$id","title":"$name","workspaceRoot":"/Users/sam/${name.lowercase()}","createdAt":"${StandInMac.Then}","updatedAt":"${StandInMac.Then}"}""" }
    fun asking(id: String, title: String, kind: String, item: String) = thread(
        id, """{"title":"$title",${running(id, 6)},"pendingRuntimeRequest":{"id":"$id-q","kind":"$kind","createdAt":"${ago(2)}"}}""",
        """{"runs":[{"id":"$id-r","ordinal":1,"status":"running","userMessageId":"u1","requestedAt":"${ago(6)}","startedAt":"${ago(6)}"}],"runtimeRequests":[{"id":"$id-q","kind":"$kind","status":"pending","createdAt":"${ago(2)}","responseCapability":{"type":"live"}}],"visibleTurnItems":[{"visibility":"local","sourceThreadId":"$id","sourceItemId":"$id-i","item":{"id":"$id-i","threadId":"$id","runId":"$id-r","ordinal":2,"status":"in_progress","updatedAt":"${ago(2)}","requestId":"$id-q",$item}}]}""",
    )
    asking("allow", "Clean up the build folder", "command", """"type":"approval_request","requestKind":"command","prompt":"rm -rf build dist && npm run build"""")
    asking("ask", "Move payments to the new API", "user_input", """"type":"user_input_request","questions":[{"id":"w","header":"Rollout","question":"Should old orders keep the old API until they are paid?","options":[{"label":"Yes, move new orders only"},{"label":"No, move all of them"}]}]""")
    thread("work", """{"title":"Write tests for refunds","projectId":"q",${running("work", 14)},"runningSubagentCount":2}""")
    thread(
        "done", """{"title":"Fix the double charge on slow networks","status":"completed",${said("done", "Fixed. A second tap no longer sends a second payment, and all 42 tests pass.", 25)},"pullRequests":[{"projectId":"p","repository":"sam/shop","number":218,"url":"https://github.com/sam/shop/pull/218","snapshot":{"state":"open","title":"Fix the double charge","headBranch":"fix/double","baseBranch":"main","additions":84,"deletions":12,"changedFiles":5,"checksState":"passing"}}]}""",
    )
    thread("done2", """{"title":"Round prices the same way everywhere","status":"completed",${said("done2", "Prices now round half up in the cart, the invoice and the emails.", 180)}}""")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WholeAppTest {
    @Test
    fun `Home says what is needed and takes the answer`() = workday().use { mac ->
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            val host = join(mac)
            until("what is asked") { sees("rm -rf build dist") && sees("Move payments to the new API") }
            turn(1_500)
            shot("whole-home")
            println("home: ${words()}")
            tap("Allow once")
            until("the answer is sent") { mac.asked("runtime-request.respond").isNotEmpty() }
            val answer = mac.asked("runtime-request.respond").single()
            assertEquals(listOf("allow", "allow-q", "accept"), listOf("threadId", "requestId", "decision").map { answer[it].str() })

            // Once nothing is asked, what works and what is done come up.
            mac.remove("allow"); mac.remove("ask")
            until("the rest of the day") { sees("Write tests for refunds") && sees("Fix the double charge on slow networks") }
            turn(1_500)
            shot("whole-home-rest")
            println("rest: ${words()}")

            // The place in the bar, the thread from its row, and Back to where it came from.
            places(); shot("whole-places")
            tap("Issues")
            until("the list") { on("Issues") }
            shot("whole-issues")
            back()
            until("Home again") { on("Home") }
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Light
            turn(1_000)
            shot("whole-home-light")
            follow("vitacode://threads/${host.id}/done")
            until("the thread") { app.watch.openThread == host.id to "done" }
            back()
            until("closed") { app.watch.openThread == null }
            println("asked of the computer: ${mac.calls.map { it.method }.distinct()}")
            end()
        }
    }
}

/** The same day where there is much room, and where there is little. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w1100dp-h800dp-land-mdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WholeTabletTest {
    @Test
    fun `Home gives room to what is opened from it, and takes it back`() = workday().use { mac ->
        with(Phone()) {
            graph.prefs[AppearancePrefs.mode] = ThemeMode.Dark
            val host = join(mac)
            until("what is asked") { sees("rm -rf build dist") }
            turn(1_500)
            shot("tablet-home")
            tap("Move payments to the new API")
            until("the waiting question expands in place") { sees("Should old orders") && !sees("rm -rf build dist") }
            tap("Move payments to the new API")
            until("the thread beside it") { app.watch.openThread == host.id to "ask" }
            turn(1_500)
            shot("tablet-home-thread")
            back()
            until("all of Home again") { app.watch.openThread == null }
            tap("Gallery")
            until("gallery beside the rail") { on("Gallery") && hears("No pictures yet") }
            assertTrue("Gallery has the full width", workspace.listAlone)
            shot("tablet-gallery")
            tap("Usage")
            until("usage") { on("Usage") }
            follow("vitacode://threads/${host.id}/done")
            until("the thread is not behind it") { on("Home") && app.watch.openThread == host.id to "done" }
            follow("vitacode://threads")
            until("the list") { on("Home") && app.watch.openThread == null }
            shot("tablet-threads")
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "de-w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WholeSmallTest {
    @Test
    fun `German on a small phone with large text`() = workday().use { mac ->
        RuntimeEnvironment.setFontScale(2f)
        (RuntimeEnvironment.getApplication() as VitaApp).graph.prefs.let {
            it[DevicePrefs.language] = "de"
            it[DevicePrefs.hiddenTabs] = setOf(HomeTab.Issues, HomeTab.Gallery)
        }
        with(Phone()) {
            join(mac)
            until("what is asked") { sees("rm -rf build dist") }
            turn(1_500)
            shot("small-home-de")
            places(); shot("small-places-de")
            val gallery = activity.getString(dev.mako.vita.code.core.R.string.core_gallery)
            assertFalse("hidden places stay out of the menu", "Issues" in spoken() || gallery in spoken())
            back()
            follow("vitacode://issues")
            until("a hidden tab opens for a link") { on("Issues") }
            turn(500)
            shot("small-issues-de")
            back()
            until("back at Home") { on("Home") }
            follow("vitacode://gallery")
            until("a direct link reaches the hidden gallery") { on(gallery) }
            back()
            until("and it is hidden again afterwards") { on("Home") }
            places()
            assertFalse("Issues" in spoken() || gallery in spoken())
            end()
        }
    }
}
