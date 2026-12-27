package dev.mako.vita.code

import android.Manifest
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.Keep
import dev.mako.vita.code.data.Alertness
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val News = "pullRequests.subscribeRefreshes"

/** The user chose to stay connected. Out of sight the computer is still heard, but nothing is read for pages nobody sees. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PullsOutOfSightTest {
    /** News about something else, so that beginning to listen is no reason to read a page again. */
    private val elsewhere = json("""{"scope":{"reference":{"repository":"sam/other","number":9}}}""")

    private fun listening(forge: StandInForge, test: Phone.(StandInMac, EnvironmentConnection) -> Unit) {
        forge.mac.streams += News
        forge.mac.answers[News] = { elsewhere }
        forge.mac.use { mac ->
            withTestPhone {
                shadowOf(app).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
                graph.prefs[AlertPrefs.alerts] = true
                graph.prefs[AlertPrefs.keep] = Keep.Always
                test(mac, join(mac))
            }
        }
    }

    private fun Phone.hide(mac: StandInMac, host: EnvironmentConnection) {
        leave()
        until("the computer is only listened to") { host.alertness == Alertness.Listening }
        until("nobody follows pull requests") { mac.followed(News) == 0 }
        assertEquals("it is still connected", Link.Online, host.link.value)
    }

    @Test
    fun `the list rests out of sight and is read on return, but goes on beside another place`() {
        val forge = StandInForge()
        listening(forge) { mac, host ->
            fun reads() = mac.asked("pullRequests.list").size
            go("Pull requests"); until("the list") { sees("Round prices half up") && mac.followed(News) == 1 }; turn(1_000)

            // The bar tells how many there are, wherever the user is.
            go("Issues"); turn(600)
            assertEquals("the bar still needs it", 1, mac.followed(News))
            val beside = reads()
            mac.push(News, json("{}")); until("the list is read for the bar") { reads() > beside }
            go("Pull requests"); turn(1_000)

            hide(mac, host)
            assertTrue("what was known stays: ${words()}", sees("Round prices half up"))
            val left = reads()
            forge.rows = listOf(forge.row(4, "Refund in full")) + forge.rows
            mac.push(News, json("{}")); turn(1_500)
            assertEquals("nobody sees it", left, reads())
            come(); until("what came meanwhile") { sees("Refund in full") && mac.followed(News) == 1 }
        }
    }

    @Test
    fun `a pull request rests out of sight, and all that may have changed is read once on return`() {
        val forge = StandInForge()
        val mac = forge.mac
        val capabilities = """{"pullRequests":true,"attachmentUploads":true,"pullRequestChecks":true,"threadPullRequestLinkMode":"multiple"}"""
        mac.descriptor = json(mac.descriptor.toString().replace(mac.descriptor["capabilities"].toString(), capabilities))
        mac.answers["pullRequests.linkedThreads"] = { json("""{"threads":[]}""") }
        mac.answers["pullRequests.checks"] = { json("""{"state":"open","checks":[]}""") }
        listening(forge) { _, host ->
            val parts = listOf("detail", "activity", "linkedThreads")
            fun reads() = parts.map { mac.asked("pullRequests.$it").size }
            fun checks() = mac.asked("pullRequests.checks").size
            go("Pull requests"); press("sam/shop number 1")
            until("the pull request") { sees("Rounds once.") && reads().all { it > 0 } }; turn(1_000)

            hide(mac, host)
            val left = reads()
            val checked = checks()
            mac.push(News, json("{}"))
            // Longer than it waits between two looks at the checks.
            idle(61_000); turn(600)
            assertEquals("nobody sees it", left, reads())
            assertEquals("nor its checks", checked, checks())

            val pull = forge.pull().toString().replace("Rounds once.", "Rounds twice.")
            mac.answers["pullRequests.detail"] = { json(pull) }
            come(); until("what came meanwhile") { sees("Rounds twice.") }; turn(1_000)
            assertEquals("each part once more", left.map { it + 1 }, reads())
            idle(61_000); until("the checks are looked at again") { checks() > checked }
        }
    }
}
