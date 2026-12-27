package dev.mako.vita.code

import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.play.grow.SeenForms
import dev.mako.vita.code.ui.play.grow.of
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.play.Deed
import dev.mako.vita.protocol.play.FindId
import dev.mako.vita.protocol.play.Growth
import dev.mako.vita.protocol.play.How
import dev.mako.vita.protocol.play.Kept
import dev.mako.vita.protocol.play.WearId
import dev.mako.vita.protocol.play.experienceOf
import dev.mako.vita.protocol.play.rewarded
import java.io.File
import java.time.LocalDate
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** From the settings into the room of the pet, through everything in it and back, in the app itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PetRoomTest {
    private fun Phone.says(words: String) = words().any { words in it.replace('\u00a0', ' ') }

    @Test
    fun `the whole room, from the settings and back`() = workday().use { mac ->
        val today = LocalDate.now().toEpochDay()
        // One stroke before its first growth.
        val saved = Growth(
            pets = mapOf("soot" to Kept(experienceOf(10) - 3, today - 12, 11)), counts = mapOf("Messages" to 60),
            finds = mapOf(FindId("sock") to today - 2, FindId("acorn") to today - 1),
        ).rewarded(today).growth
        File(RuntimeEnvironment.getApplication().filesDir, "growth.json").writeText(WireJson.encodeToString(Growth.serializer(), saved))
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            go("Settings")
            type("clothes")
            until("the search finds the page") { says("Pets and celebrations") }
            tap("Pets and celebrations", wait = 800)
            assertTrue("${words()}", says("Choose a pet."))
            tap("Soot", wait = 600)
            until("its room") { says("Soot · Level 9") }
            assertEquals(Pet.Soot, graph.prefs[PlayPrefs.pet])
            assertTrue(says("3 XP") && says("To level 10") && says("Next growth spurt") && says("Today’s wishes"))
            shot("app-room")

            tap("Achievements", wait = 800)
            assertTrue(says("Next up") && says("Latest"))
            shot("app-achievements")
            back(800)

            tap("Finds", wait = 800)
            assertTrue(says("Acorn"))
            back(800)

            tap("What to wear", wait = 800)
            assertTrue("${words()}", says("Satchel") && says("When a pet reaches level 12"))
            tap("Scarf", wait = 400)
            tap("Glasses", wait = 400)
            until("it wears both") { graph.growth.growth.value.of(Pet.Soot).wear == setOf(WearId("scarf"), WearId("glasses")) }
            shot("app-clothes")
            back(800)
            assertTrue(says("Scarf, Glasses"))
            back(800)

            graph.growth.did(Deed.Care, "stroke", How.Stroke)
            until("it has grown") { graph.growth.growth.value.of(Pet.Soot).stage == 1 }
            assertFalse("nobody was there to see it", graph.prefs[SeenForms]["soot"] == 1)
            type("")
            tap("Pets and celebrations", wait = 800)
            until("the room catches up with it") { says("Soot · Level 10") && says("Level 25") }
            until("it grew before its owner's eyes") { graph.prefs[SeenForms]["soot"] == 1 }
            shot("app-grown")
            back(800)
            assertEquals("Soot · Level 10", valueOf("Pets and celebrations")?.replace('\u00a0', ' '))
            end()
        }
    }
}
