package dev.mako.vita.code.ui

import android.app.Application
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.ui.motion.LocalCovered
import dev.mako.vita.code.ui.motion.Stage
import dev.mako.vita.code.ui.motion.StageHost
import dev.mako.vita.code.ui.motion.rememberStage
import dev.mako.vita.code.ui.play.Feeling
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.rememberPetLife
import dev.mako.vita.code.ui.sign.Going
import dev.mako.vita.code.ui.strand.LiveKind
import dev.mako.vita.code.ui.strand.LiveSign
import org.junit.After
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** What moves on the first page while another one lies on it. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class, qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class CoveredTest {
    private lateinit var stage: Stage<String>

    /** How often the tile on the first page was drawn. */
    private var drawn = 0
    private var shown by mutableStateOf(true)

    /** Whether the page that was opened first is covered. */
    private var under = { false }
    private lateinit var room: Showroom

    private fun room(first: @Composable (() -> Boolean) -> Unit) = Showroom {
        Stand(true) {
            stage = rememberStage()
            StageHost(stage, root = { isCovered ->
                CompositionLocalProvider(LocalTabShown provides shown) { Box(Modifier.fillMaxSize()) { first(isCovered) } }
            }) { page ->
                if (page == "low") under = LocalCovered.current
                Box(Modifier.fillMaxSize()) {
                    if (page == "chat") FaceTile(null, 40.dp, going = Going.Works, key = "somebody at work")
                }
            }
        }
    }.also { room = it }

    @After fun end() = room.end()

    @Test
    fun `the same thread at work on the page above does not have the first page drawn`() {
        room { FaceTile(null, 40.dp, Modifier.drawBehind { drawn++ }, Going.Works, "somebody at work") }
        room.millis(200)
        room.draw()
        stage.push("chat")
        room.millis(1_500)
        room.draw()
        assertTrue("the thread goes on up there", room.moves)
        val before = drawn
        repeat(20) { room.frames(2); room.draw() }
        assertTrue("drawn ${drawn - before} times", drawn - before <= 1)
        stage.pop()
        room.millis(1_500)
        val after = drawn
        repeat(20) { room.frames(2); room.draw() }
        assertTrue("and goes on once it is seen: ${drawn - after}", drawn - after > 15)
    }

    @Test
    fun `under a whole page nothing goes on, and it goes on again as soon as any of it is seen`() = rests(room {
        LiveSign(LiveKind.Works)
        FaceTile(null, 40.dp, going = Going.Works, key = "somebody at work")
    })

    @Test
    fun `a pet rests there as well`() = rests(room { WorkingPet() })

    @Test
    fun `a pet on a tab that is hidden asks for no frame`() {
        room { WorkingPet() }
        room.millis(200)
        assertTrue("it works", room.moves)
        shown = false
        room.millis(1_500)
        assertFalse("nothing asks for a frame", room.moves)
        shown = true
        room.millis(200)
        assertTrue("it works again", room.moves)
    }

    @Test
    fun `a page that lies under another one knows it, too`() {
        val covered = mutableListOf<Boolean>()
        room { isCovered ->
            val hidden = isCovered()
            SideEffect { covered.add(hidden) }
        }
        room.frames(4)
        assertFalse(covered.last())
        covered.clear()
        stage.push("low")
        room.millis(1_500)
        assertFalse("it is in front", under())
        assertTrue("the first page is covered", covered.last())
        assertTrue("opening recomposed the page ${covered.size} times", covered.size <= 4)
        stage.push("page")
        room.frames(4)
        assertFalse("it is still seen", under())
        room.millis(1_500)
        assertTrue("nothing of it is seen", under())
        stage.pop()
        room.frames(4)
        assertFalse("some of it is seen again", under())
        assertTrue("the first page is still covered", covered.last())
        room.millis(1_500)
        covered.clear()
        stage.pop()
        room.millis(1_500)
        assertFalse(covered.last())
        assertTrue("closing recomposed the page ${covered.size} times", covered.size <= 4)
    }

    /** Only its life, which is what asks for frames. */
    @Composable
    private fun WorkingPet() {
        val life = rememberPetLife(Pet.Nook)
        LaunchedEffect(life) { life.change { rise = 1f; feel(Feeling.Work) } }
    }

    private fun rests(room: Showroom) {
        room.millis(200)
        assertTrue("the first page moves", room.moves)
        stage.push("page")
        room.frames(4)
        assertTrue("it is still seen", room.moves)
        room.millis(1_500)
        assertFalse("nothing asks for a frame", room.moves)
        stage.pop()
        room.frames(4)
        assertTrue("it goes on as soon as any of it is seen", room.moves)
        room.millis(1_500)
        assertTrue("and afterwards", room.moves)
    }
}
