package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import dev.mako.vita.code.ui.play.Look
import dev.mako.vita.code.ui.play.Peeks
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PetTarget
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.care.CarePrefs
import dev.mako.vita.code.ui.play.room
import dev.mako.vita.protocol.play.Count
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.get
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A pet in a long conversation, fully grown and dressed. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-night-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetInChatTest {
    @After fun reset() { Haptics.listener = null }

    @Test
    fun `a tap stays in the conversation and a hold counts once`() = StandInMac().use { mac ->
        val talk = Talk(mac, "t").apply { repeat(4) { turn("Question ${it + 1}", "Answer ${it + 1}. " + "The list keeps its place while rows above it change. ".repeat(5)) } }
        talk.tell()
        with(Phone()) {
            graph.prefs[PlayPrefs.pet] = Pet.Tod
            val host = join(mac); until("Home") { sees("Smooth chats list") }; turn(600)
            follow("vitacode://threads/${host.id}/t"); until("the conversation", 12_000) { sees("Answer 4.") }
            until("the pet", 12_000) { hears("Tod") }; repeat(75) { frame(16) }
            // At the last level, in its best clothes.
            val flow = graph.growth.javaClass.getDeclaredField("_growth").apply { isAccessible = true }.get(graph.growth)
            val clothes = listOf(WearId("strawhat"), WearId("lights"))
            @Suppress("UNCHECKED_CAST")
            (flow as MutableStateFlow<Growth>).value = Growth(pets = mapOf("tod" to Kept(total = experienceOf(50), wear = clothes)))
            until("it has grown", 12_000) { graph.prefs[CarePrefs.forms] == mapOf("tod" to 3) }
            // Wait for the new form with the display clock, leaving the pet awake even on a fast test host.
            repeat(180) { frame(16) }
            val density = activity.resources.displayMetrics.density
            val left = Pet.Tod.room(Look(3, clothes.toSet())).left + PetTarget.Margin
            fun face(): Offset {
                // The nearby level announcement also says Tod's name.
                val pet = stops().single { it.says() == "Tod" }.boundsInRoot
                val peeking = pet.height / density < Peeks + PetTarget.Margin + 1f
                return Offset(pet.left + left * density, pet.bottom - (if (peeking) 5f else 12f) * density)
            }
            val hand = Hand(this)
            hand.tap(face())
            repeat(110) { frame(16) }
            assertTrue(sees("Answer 4.") && hears("Tod"))
            assertEquals(0, graph.growth.growth.value[Count.Strokes])
            val nose = face()
            val felt = mutableListOf<Feel>()
            Haptics.listener = { feel, _ -> felt += feel }
            hand.down(nose)
            // The long press runs on the coroutine clock. A fixed number of frames can end before it fires.
            until("the long press", 4_000) { Feel.Tick in felt }
            until("a purr after the hand has rested", 4_000) { Feel.Stroke in felt }
            hand.up(nose)
            until("one stroke") { graph.growth.growth.value[Count.Strokes] == 1 }
            assertTrue(sees("Answer 4.") && hears("Tod"))
            end()
        }
    }
}
