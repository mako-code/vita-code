package dev.mako.vita.code.home

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.state.ToggleableState
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.protocol.str
import java.time.Instant
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h1290dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class HomeGroupTest {
    @Test
    fun `a heading selects and deselects even the hidden members without changing the saved fold`() = Shop().use { shop ->
        val now = Instant.now()
        shop.works("works", "Rounding of totals", "q", ""","pinnedAt":"$now"""", now.minusSeconds(4_200))
        val week = now.minusSeconds(10 * 86_400L)
        for (i in 1..2) shop.rests("group$i", "Design $i", week, more = ""","group":{"id":"g","name":"Designs"}""")
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.workingSection] = false
            stage.until("both") { stage.sees("Design 2") && stage.sees("Recent") }
            stage.watch(600)
            stage.press("Designs")
            stage.watch(650)
            stage.press("Needs you")
            stage.watch(650)
            stage.press("Filter and more")
            stage.watch(550)
            stage.press("Select threads")
            stage.watch(600)
            fun state(name: String) = stage.heading(name).config[SemanticsProperties.ToggleableState]
            assertEquals(ToggleableState.Off, state("Designs"))
            stage.press("Designs")
            stage.until("both hidden threads chosen") { stage.sees("2 selected") && state("Designs") == ToggleableState.On }
            assertEquals(ToggleableState.Indeterminate, state("Recent"))
            assertFalse(stage.sees("Design 1"))
            stage.press("Pinned")
            stage.until("both groups") { stage.sees("4 selected") }
            stage.triage("selection")
            stage.press("Pinned")
            stage.until("just the two") { stage.sees("2 selected") && state("Pinned") == ToggleableState.Off }
            stage.press("Settle")
            stage.until("the right threads") { shop.mac.asked("thread.settle").size == 2 }
            assertEquals(setOf("group1", "group2"), shop.mac.asked("thread.settle").map { it["threadId"].str() }.toSet())
            stage.watch(600)
            assertTrue(SemanticsActions.Collapse in stage.heading("Pinned").config)
        }
    }

    @Test
    fun `a whole project includes the part beyond the preview`() = Shop(more = 9).use { shop ->
        HomeStage(shop.mac) { HomePane(it) }.use { stage ->
            stage.graph.prefs[DevicePrefs.groupByProject] = true
            stage.until("folders") { stage.sees("Website") && stage.sees("Errand 0") }
            stage.watch(600)
            assertFalse(stage.sees("Errand 8"))
            stage.press("Filter and more")
            stage.watch(600)
            stage.press("Select threads")
            stage.watch(600)
            val heading = stage.heading("Shop")
            val count = HomeStore.of(stage.graph).state.value.members.filterKeys { it.startsWith("folder:") }.values.maxOf { it.size }
            assertTrue(count > 9)
            assertTrue(heading.config[SemanticsActions.OnClick].action!!())
            stage.until("the whole project") { stage.sees("$count selected") }
            stage.back.onBackPressed()
            stage.watch(600)
            assertTrue(SemanticsActions.Collapse in stage.heading("Shop").config)
        }
    }
}
