package dev.mako.vita.code.ui.play

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.Showroom
import dev.mako.vita.code.ui.Stand
import dev.mako.vita.code.ui.light.lit
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Below
import dev.mako.vita.code.ui.motion.Beneath
import dev.mako.vita.code.ui.motion.Drifter
import dev.mako.vita.code.ui.motion.LocalBelow
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.Wave
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WithWave
import dev.mako.vita.code.ui.theme.waveLook
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A wave that goes on under the window, and what else moves on the same page. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w412dp-h400dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetBelowTest {
    private var time = 1_000_000_000L
    private var opened = 0
    private lateinit var below: Below
    private lateinit var room: Showroom
    private lateinit var life: PetLife
    private lateinit var stage: Stage<String>
    private var ring by mutableStateOf(false)

    private val easel = object : Beneath {
        override val ready = true
        override fun open(all: List<Drifter>): Boolean { opened++; return true }
        override fun show(all: List<Drifter>, at: Long) = Unit
        override fun close() = Unit
        override fun end() = Unit
    }

    private fun room(page: @Composable () -> Unit) {
        room = Showroom {
            Stand(true) {
                val here = LocalView.current
                val own = remember { Below(here, { time }) { easel }.also { below = it; it.follow() } }
                val look = waveLook(LocalContext.current, WaveChoice(WaveSet.Mako), true)
                CompositionLocalProvider(LocalBelow provides own) { WithWave(look) {
                    stage = rememberStage(scene = { it == "scene" })
                    StageHost(stage, root = { Box(Modifier.fillMaxSize()) { Wave(look, 0.5f, Modifier.fillMaxWidth().height(206.dp), on = Vita.colors.ground); page() } }) { Box(Modifier.fillMaxSize()) }
                } }
            }
        }
    }

    /** Lets it all go on, and says in how many of these frames the wave was under the window. */
    private fun under(seconds: Float): Float {
        var held = 0
        val all = (seconds * 120).toInt()
        repeat(all) { time += 8_333_333; room.frames(1); if (it % 30 == 0) room.picture(); if (below.shown) held++ }
        return held / all.toFloat()
    }

    @Composable
    private fun PetHere() {
        life = rememberPetLife(Pet.Nook)
        Spacer(Modifier.offset(y = 300.dp).size(60.dp).drawBehind { life.frame })
    }

    @After fun end() { room.end(); Beat.of.moved = null }

    @Test
    fun `a pet has the wave in the window only while it can be seen to move`() {
        room { PetHere() }
        life.change { rise = 1f; feel(Feeling.Sleep) }
        under(10f)
        assertEquals("one that sleeps leaves it under the window", 1f, under(20f), 0f)

        life.change { feel(Feeling.Work) }
        under(0.1f)
        assertFalse("one at work draws in the window, and the window all of it", below.shown)
        val before = opened
        assertEquals(0f, under(6f), 0f)
        assertEquals("nothing is tried in vain meanwhile", before, opened)

        // Words have come where it sat, and it is behind the edge now.
        life.change { rise = 0f }
        under(4f)
        assertEquals("whatever it does there", 1f, under(20f), 0f)
        assertFalse("and moves no more", life.frame.let { was -> under(2f); life.frame != was })

        life.change { rise = 1f }
        under(0.2f)
        assertFalse("it comes up again at once, and works", below.shown)
        assertTrue(life.mood.out > 0f)
    }

    @Test
    fun `an idle pet that stirs now and then lets it go under again in between`() {
        room { PetHere() }
        life.change { rise = 1f; feel(Feeling.Idle) }
        under(6f)
        val share = under(60f)
        assertTrue("under the window for $share of the time", share in 0.15f..0.95f)
    }

    @Test
    fun `the light round a part of the page draws in the window for as long as it runs`() {
        room { if (ring) Box(Modifier.offset(y = 250.dp).size(100.dp).lit(20.dp)) }
        under(4f)
        assertEquals(1f, under(3f), 0f)
        ring = true
        under(0.3f)
        val before = opened
        assertEquals(0f, under(5f), 0f)
        assertEquals(before, opened)
        ring = false
        under(3f)
        assertEquals(1f, under(3f), 0f)
    }

    @Test
    fun `a page that gives way to a scene is see-through, and has its wave in the window`() {
        room { }
        under(4f)
        assertTrue(below.shown)
        stage.push("scene")
        room.frames(12); time += 100_000_000
        assertTrue("on its way", stage.layers.single().progress.value in 0.01f..0.99f)
        assertFalse(below.shown)
    }
}
