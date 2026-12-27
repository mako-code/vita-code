package dev.mako.vita.code.composer.play

import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.ui.play.Celebrations
import dev.mako.vita.code.ui.play.Moment
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.PullRequestLink
import dev.mako.vita.protocol.PullRequestSnapshot
import dev.mako.vita.protocol.ThreadShell
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What is celebrated, and that nothing is celebrated twice. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class MomentsTest {
    private val quiet = ThreadShell("t", "p", "Rounding", ModelSelection("claude", "opus"), createdAt = 0)
    private fun pull(state: String = "open", checks: String? = null) = PullRequestLink(repository = "sam/shop", number = 48, url = "https://example.com/48", snapshot = snapshot(state, checks))
    private fun snapshot(state: String, checks: String?) = PullRequestSnapshot(title = "Round once", state = state, checksState = checks)
    private fun Moments.sees(shell: ThreadShell, alone: Boolean = false, open: Int = 3) = next(shell, 20_000, { alone }, { open })
    private fun run(minutes: Long, id: String = "r") = quiet.copy(latestRunId = id, latestRunStartedAt = 1_000, latestRunCompletedAt = 1_000 + minutes * 60_000)

    @Test
    fun `a merge is news only when it is seen`() {
        val moments = Moments()
        assertNull("merged long ago", moments.sees(quiet.copy(linkedPullRequest = pull("merged"))))
        val other = Moments()
        assertNull(other.sees(quiet.copy(linkedPullRequest = pull())))
        assertEquals(Moment.Merged, other.sees(quiet.copy(linkedPullRequest = pull("merged")))?.moment)
        assertNull("the same picture again", other.sees(quiet.copy(linkedPullRequest = pull("merged"))))
    }

    @Test
    fun `checks count only after they had failed`() {
        val moments = Moments()
        for (checks in listOf("pending", "passing", "pending", "passing")) assertNull(checks, moments.sees(quiet.copy(linkedPullRequest = pull(checks = checks))))
        assertNull(moments.sees(quiet.copy(linkedPullRequest = pull(checks = "failing"))))
        assertNull(moments.sees(quiet.copy(linkedPullRequest = pull(checks = "pending"))))
        assertEquals(Moment.Green, moments.sees(quiet.copy(linkedPullRequest = pull(checks = "passing")))?.moment)
        assertNull("once", moments.sees(quiet.copy(linkedPullRequest = pull(checks = "passing"))))
    }

    @Test
    fun `an ordinary turn is no reason to celebrate`() {
        assertNull(Moments().apply { sees(quiet) }.sees(run(3)))
        assertEquals(Moment.Long, Moments().apply { sees(quiet) }.sees(run(24))?.moment)
        assertNull("stopped by the user", Moments().apply { sees(quiet) }.sees(run(24).copy(latestRunStopRequested = true)))
        assertNull("failed", Moments().apply { sees(quiet) }.sees(run(24).copy(status = "failed")))
        assertEquals("the very first one is", "first", Moments().apply { sees(quiet) }.sees(run(3), alone = true)?.key)
    }

    @Test
    fun `settling the last open thread is the end of the day`() {
        val settled = quiet.copy(settledOverride = "settled")
        assertNull(Moments().apply { sees(quiet) }.sees(settled, open = 1))
        assertEquals(Happened(Moment.Clear, "clear/20000"), Moments().apply { sees(quiet) }.sees(settled, open = 0))
        assertNull("it was settled before", Moments().sees(settled, open = 0))
    }

    @Test
    fun `each event is shown once, and in full at most once an hour`() {
        val prefs = Prefs(File.createTempFile("play", ".json").also { it.delete() }, CoroutineScope(Dispatchers.Default))
        val merge = Happened(Moment.Merged, "merged/1")
        assertNull("off until chosen", prefs.celebrate(merge, 0))
        prefs[PlayPrefs.celebrations] = Celebrations.Full
        val now = 10_000_000_000L
        assertEquals(Celebrations.Full, prefs.celebrate(merge, now))
        assertNull("the same one from another screen", prefs.celebrate(merge, now + 1))
        assertEquals(Celebrations.Subtle, prefs.celebrate(merge.copy(key = "merged/2"), now + 60_000))
        assertEquals(Celebrations.Full, prefs.celebrate(merge.copy(key = "merged/3"), now + 3_700_000))
        prefs[PlayPrefs.celebrations] = Celebrations.Subtle
        assertEquals(Celebrations.Subtle, prefs.celebrate(merge.copy(key = "merged/4"), now + 90_000_000))
    }

    @Test
    fun `tasks are counted by day`() {
        val prefs = Prefs(File.createTempFile("play", ".json").also { it.delete() }, CoroutineScope(Dispatchers.Default))
        repeat(3) { prefs.countDone(20_000) }
        assertEquals(3, prefs.doneOn(20_000))
        assertEquals(0, prefs.doneOn(20_001))
        prefs.countDone(20_001)
        assertEquals(1, prefs.doneOn(20_001))
    }
}
