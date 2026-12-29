package dev.mako.vita.code

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.ReturnKey
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.first.FirstPrefs
import dev.mako.vita.code.first.Step
import dev.mako.vita.code.settings.PhoneSection
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.ThemeMode
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PhoneSetupTest {
    private fun Phone.touch(label: String) {
        val at = places(label).lastOrNull()?.center ?: error("No $label in ${spoken()}")
        Hand(this).swipe(at, at + Offset(3f, 2f), steps = 2)
        turn(800)
    }

    private fun Phone.startSetup() {
        until("the welcome") { hears("Set up Vita Code") }
        turn(600)
        shot("setup-0")
        touch("Set up Vita Code")
        assertTrue("appearance in ${spoken()}", hears("Appearance") && hears("1 of 6"))
    }

    @Test fun `configure the phone before pairing, resume after restart and edit a choice from review`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            shot("setup-1")
            touch("Dark")
            assertEquals(ThemeMode.Dark, graph.prefs[AppearancePrefs.mode])
            shot("setup-1-dark")
            touch("Next")
            shot("setup-style")
            touch("Orchid")
            touch("Kelp")
            assertEquals(WaveSet.Orchid, graph.prefs[WavePrefs.waves].all.set)
            assertEquals(Pet.Kelp, graph.prefs[PlayPrefs.pet])
            shot("setup-style-chosen")
            touch("Next")
            shot("setup-2")
            touch("Manual")
            assertFalse(graph.prefs[DevicePrefs.workingSection])
            touch("By project")
            assertTrue(graph.prefs[DevicePrefs.groupByProject])
            assertFalse(graph.prefs[DevicePrefs.workingSection])
            touch("Newest first")
            assertTrue(graph.prefs[DevicePrefs.workingSection])
            assertFalse(graph.prefs[DevicePrefs.groupByProject])
            touch("Gallery")
            assertTrue(HomeTab.Gallery in graph.prefs[DevicePrefs.hiddenTabs])
            touch("Next")
            assertTrue(hears("4 of 6"))
            shot("setup-3")
            touch("Chat bubbles")
            assertFalse(graph.prefs[DevicePrefs.chatBubbles])
            touch("Next")
            shot("setup-4")
            touch("Queue")
            assertEquals(FollowUp.Queue, graph.prefs[DevicePrefs.followUp])
            assertEquals(PhoneSection.Writing, graph.prefs[FirstPrefs.setup]?.section)
            kill()
            until("back at the writing choices") { hears("5 of 6") }
            turn(700)
            assertFalse(graph.prefs[DevicePrefs.chatBubbles])
            assertEquals(FollowUp.Queue, graph.prefs[DevicePrefs.followUp])
            touch("Next")
            shot("setup-5")
            val choices = graph.prefs[DevicePrefs.writingHelp]
            touch("Enable helpers")
            assertEquals(choices.copy(on = false), graph.prefs[DevicePrefs.writingHelp])
            touch("Review")
            shot("setup-6")
            assertTrue(hears("Your preferences") && hears("Connect a computer"))
            assertTrue(hears("Newest first · Gallery hidden"))
            touch("Chat")
            touch("Chat bubbles")
            touch("Done")
            assertTrue(hears("Your preferences") && graph.prefs[DevicePrefs.chatBubbles])
            touch("Helpers")
            touch("Enable helpers")
            assertEquals(choices, graph.prefs[DevicePrefs.writingHelp])
            touch("Done")
            touch("Connect a computer")
            assertTrue(hears("Sharing & access"))
            back(900)
            assertTrue(hears("Your preferences"))
            assertTrue(graph.environments.connections.value.orEmpty().isEmpty())
            assertFalse(graph.prefs[AlertPrefs.alerts])
            assertEquals(Step.Welcome, graph.prefs[FirstPrefs.step])
        }
    }

    @Test fun `style choices extend to the full pickers without connecting or dropping setup`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            touch("Next")
            touch("All colors and motion settings")
            assertTrue("wave settings ${spoken()}", hears("Colors of the wave"))
            assertEquals(Step.Welcome, graph.prefs[FirstPrefs.step])
            tap("Midnight", wait = 500)
            back(900)
            assertTrue(hears("2 of 6") && hears("Midnight"))
            assertEquals(WaveSet.Midnight, graph.prefs[WavePrefs.waves].all.set)
            scroll(1_500f)
            turn(700)
            touch("All pets and celebrations")
            assertTrue("pet settings ${spoken()}", hears("Pets and celebrations"))
            tap("Soot", wait = 600)
            back(900)
            assertTrue(hears("2 of 6") && hears("Soot"))
            assertEquals(Pet.Soot, graph.prefs[PlayPrefs.pet])
            touch("Review")
            touch("Wave and pet")
            kill()
            until("editing after restart") { hears("Wave and pet") && hears("Done") }
            back(900)
            assertTrue(hears("Midnight · Soot"))
            assertTrue(graph.environments.connections.value.orEmpty().isEmpty())
        }
    }

    @Test fun `a local voice and keyboard settings work without a paired computer`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            touch("Review")
            touch("Voice and writing")
            touch("New line")
            assertEquals(ReturnKey.NewLine, graph.prefs[DevicePrefs.returnKey])
            tap("Read aloud", wait = 500)
            tap("This phone", wait = 700)
            assertEquals("system", graph.prefs[DevicePrefs.readAloud].provider)
            tap("Skip code blocks")
            tap("Voice and speed", wait = 900)
            assertTrue("the full voice page ${spoken()}", hears("Speed") && hears("Voices from"))
            back(900)
            touch("Done")
            assertTrue(hears("Enter for a new line"))
            assertFalse(graph.prefs[DevicePrefs.readAloud].skipCodeBlocks)
            assertFalse(graph.prefs[AlertPrefs.alerts])
        }
    }

    @Test fun `a split window with large type can still advance through setup and pair`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            fold("w350dp-h260dp-land-xhdpi")
            text(1.7f)
            fun reach(label: String) {
                views().flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }
                    .firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }(0f, 20_000f)
                turn(900)
                val rect = places(label).last()
                val height = activity.window.decorView.height
                assertTrue("reach $label at $rect within $height", rect.top >= 0 && rect.bottom <= height && rect.height > 0)
                touch(label)
            }
            reach("Next")
            assertTrue(hears("2 of 6"))
            touch("Review")
            assertTrue(hears("Your preferences"))
            reach("Connect a computer")
            assertTrue(hears("Connect your computer"))
            back(900)
            assertTrue(hears("Your preferences"))
        }
    }

    @Test fun `the setup follows a change of language and never starts pairing on rotation`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            touch("Language")
            // Choosing a locale intentionally recreates the activity on Android 12.
            remakes = true
            tap("Deutsch", wait = 900)
            remakes = false
            assertEquals("de", graph.prefs[DevicePrefs.language])
            until("settings switched to German") { hears("Darstellung") }
            touch("Weiter")
            fold("de-w891dp-h411dp-land-xhdpi")
            turn(800)
            assertTrue("still on the wave ${spoken()}", hears("Welle und Haustier"))
            shot("setup-de-rotated")
            back(800)
            assertTrue(hears("Darstellung"))
            tap("Sprache", wait = 700)
            remakes = true
            tap("English", wait = 900)
            remakes = false
            until("English again") { hears("Appearance") }
            assertEquals(Step.Welcome, graph.prefs[FirstPrefs.step])
        }
    }

    @Test fun `the setup shortcut reviews defaults and Android back returns to the selected step`() = Phone(fresh = true).use { phone ->
        with(phone) {
            startSetup()
            val choices = graph.prefs[DevicePrefs.writingHelp]
            touch("Review")
            touch("Helpers")
            touch("Live progress")
            assertEquals(!choices.chosen(SmartFeature.Progress), graph.prefs[DevicePrefs.writingHelp].chosen(SmartFeature.Progress))
            back(800)
            assertTrue(hears("Your preferences"))
            back(800)
            assertTrue(hears("1 of 6"))
            back(800)
            assertTrue(hears("Set up Vita Code"))
            assertEquals(null, graph.prefs[FirstPrefs.setup])
            assertEquals(Step.Welcome, graph.prefs[FirstPrefs.step])
        }
    }
}
