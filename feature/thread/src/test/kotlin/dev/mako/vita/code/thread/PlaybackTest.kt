package dev.mako.vita.code.thread

import android.app.Application
import java.io.File
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
class PlaybackTest {
    /** How often the place is told anew in ten seconds of a sound that is [length] ms long, on a screen with 120 frames a second. */
    private fun ThreadStage.told(length: Long): Int {
        val playback = Playback(host)
        val player = PlayedPlayer(playback, length)
        playback.toggle(Clip("sound $length", MediaTarget("a.wav", "audio/wav", file = File("/nowhere/a.wav")), video = false))
        turn(100)
        player.begins()
        var before = playback.positionMs
        var told = 0
        for (frame in 1..1_200) {
            player.at = frame * 1_000L / 120
            playback.tick()
            assertTrue("it is never far behind", abs(player.at - playback.positionMs) <= 100)
            if (frame == 1) assertEquals("the first picture gives way at once", player.at, playback.positionMs)
            if (playback.positionMs != before) told++
            before = playback.positionMs
        }
        return told
    }

    @Test
    fun `a long sound does not draw a frame for a step nobody can see`() {
        val stage = ThreadStage()
        try {
            stage.show(Script.shell(), Script.working().state())
            assertTrue("smooth in a short one", stage.told(5_000) > 1_100)
            val long = stage.told(600_000)
            assertTrue("told $long times in ten seconds", long in 90..130)
        } finally {
            stage.end()
        }
    }
}
