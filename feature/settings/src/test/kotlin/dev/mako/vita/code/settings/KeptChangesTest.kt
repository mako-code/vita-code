package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Instructions = "Naming instructions"

/** What was typed or turned is saved, whatever happens to the page or the connection a moment later. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class KeptChangesTest {
    private val macs = ArrayList<AutoCloseable>()
    private lateinit var stage: ToolStage

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        macs.forEach { it.close() }
    }

    private val settings = """{"branchNamingMode":"custom","branchNameInstructions":"Old words","sidebarAutoSettleAfterDays":14}"""

    /** Takes every change, as a computer does. */
    private fun StandInMac.takes() = apply {
        macs += this
        answers["server.updateSettings"] = { asked ->
            val next = applySettings(config["settings"].obj()!!, asked["patch"].obj()!!)
            config = JsonObject(config + ("settings" to next))
            next
        }
        answers["server.getConfig"] = { config }
    }

    private fun tool() = ToolMac(more = settings).also { it.mac.takes() }
    private fun StandInMac.patches() = asked("server.updateSettings").map { it["patch"] }
    private val words = json("""{"branchNameInstructions":"New words"}""")

    @Test fun `words typed while the connection drops arrive once it is back`() {
        val tool = tool()
        stage = ToolStage("/${SettingsPages.Code}", tool)
        val host = stage.page.graph.environments.connections.value!!.single()
        stage.type(Instructions, "New words")
        tool.mac.away = true
        stage.until("the field is gone") { stage.field(Instructions) == null }
        tool.mac.away = false
        stage.until("it is back") { host.wake(); host.link.value == Link.Online && stage.field(Instructions) != null }
        stage.until("they were sent") { tool.mac.patches().isNotEmpty() }
        assertEquals(listOf(words), tool.mac.patches())
        stage.until("they are in the field") { stage.field(Instructions)?.config?.getOrNull(SemanticsProperties.EditableText)?.text == "New words" }
    }

    @Test fun `what was changed on the computer while it was away stays`() {
        val tool = tool()
        stage = ToolStage("/${SettingsPages.Code}", tool)
        val host = stage.page.graph.environments.connections.value!!.single()
        stage.type(Instructions, "New words")
        tool.mac.away = true
        stage.until("the field is gone") { stage.field(Instructions) == null }
        // The news of it is still on its way when the computer counts as back.
        val changed = JsonObject(tool.mac.config + ("settings" to json(settings.replace("Old words", "Words from elsewhere"))))
        tool.mac.answers["server.getConfig"] = { changed }
        tool.mac.away = false
        stage.until("it was asked") { host.wake(); tool.mac.asked("server.getConfig").isNotEmpty() }
        repeat(20) { stage.page.turn(2); Thread.sleep(5) }
        assertTrue("${tool.mac.patches()}", tool.mac.patches().isEmpty())
    }

    @Test fun `words typed for two computers are saved on both when one is switched off for the page`() {
        val tool = tool()
        val other = StandInMac(id = "second", label = "Laptop").takes().apply { config = JsonObject(config + ("settings" to json(settings))) }
        stage = ToolStage("/${SettingsPages.Code}", tool, more = {
            val first = environments.connections.value!!.single()
            environments.set("_connections", listOf(first, follows(other)))
        })
        stage.until("both are there") { SettingsScope.of(stage.page.graph).state.value.targets.size == 2 }
        stage.type(Instructions, "New words")
        SettingsScope.of(stage.page.graph).toggle("second")
        stage.until("both have them") { tool.mac.patches().isNotEmpty() && other.patches().isNotEmpty() }
        assertEquals(listOf(words), tool.mac.patches())
        assertEquals(listOf(words), other.patches())
    }

    @Test fun `a computer that is away keeps none of the others from the words, and gets them later`() {
        val tool = tool()
        val other = StandInMac(id = "second", label = "Laptop").takes().apply { config = JsonObject(config + ("settings" to json(settings))) }
        stage = ToolStage("/${SettingsPages.Code}", tool, more = {
            val first = environments.connections.value!!.single()
            environments.set("_connections", listOf(first, follows(other)))
        })
        stage.until("both are there") { SettingsScope.of(stage.page.graph).state.value.targets.size == 2 }
        stage.type(Instructions, "New words")
        other.away = true
        stage.until("the one that is there has them") { tool.mac.patches().isNotEmpty() }
        assertTrue(other.patches().isEmpty())
        other.away = false
        stage.until("the other has them, too") { stage.page.graph.environments.connections.value!!.last().wake(); other.patches().isNotEmpty() }
        assertEquals(listOf(words), tool.mac.patches())
        assertEquals(listOf(words), other.patches())
    }

    @Test fun `who goes on typing while a computer is away has all of it on both in the end`() {
        val tool = tool()
        val other = StandInMac(id = "second", label = "Laptop").takes().apply { config = JsonObject(config + ("settings" to json(settings))) }
        stage = ToolStage("/${SettingsPages.Code}", tool, more = {
            val first = environments.connections.value!!.single()
            environments.set("_connections", listOf(first, follows(other)))
        })
        stage.until("both are there") { SettingsScope.of(stage.page.graph).state.value.targets.size == 2 }
        stage.type(Instructions, "New words")
        other.away = true
        fun shown() = stage.field(Instructions)?.config?.getOrNull(SemanticsProperties.EditableText)?.text
        stage.until("the one that is there has them") { tool.mac.patches().isNotEmpty() && shown() == "New words" }
        stage.type(Instructions, "New words and more")
        other.away = false
        stage.until("the other has some, too") { stage.page.graph.environments.connections.value!!.last().wake(); other.patches().isNotEmpty() }
        stage.until("the field has all of them") { shown() == "New words and more" }
        val all = json("""{"branchNameInstructions":"New words and more"}""")
        assertEquals(all, tool.mac.patches().last())
        assertEquals(listOf(all), other.patches())
    }

    private fun ruler(name: String) = stage.nodes().first { name in it.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty() && it.config.getOrNull(SemanticsActions.SetProgress) != null }

    @Test fun `the days that stand there when the page is left are saved`() {
        val tool = tool()
        stage = ToolStage("/${SettingsPages.ThreadList}", tool)
        ruler("Days without activity").config[SemanticsActions.SetProgress].action!!(29f)
        stage.page.turn(20)
        val shown = ruler("Days without activity").config[SemanticsProperties.StateDescription].filter { it.isDigit() }.toLong()
        assertTrue("$shown", shown > 14)
        assertTrue("it still runs", tool.mac.patches().isEmpty())
        stage.shown = false
        stage.until("saved") { tool.mac.patches().isNotEmpty() }
        assertEquals(listOf(shown), tool.mac.patches().map { it.obj()!!["sidebarAutoSettleAfterDays"].long() })
    }

    @Test fun `the days that stand there when the connection drops arrive once it is back`() {
        val tool = tool()
        stage = ToolStage("/${SettingsPages.ThreadList}", tool)
        val host = stage.page.graph.environments.connections.value!!.single()
        ruler("Days without activity").config[SemanticsActions.SetProgress].action!!(29f)
        stage.page.turn(20)
        assertTrue("it still runs", tool.mac.patches().isEmpty())
        tool.mac.away = true
        stage.until("it is gone") { host.link.value != Link.Online }
        tool.mac.away = false
        stage.until("saved") { host.wake(); tool.mac.patches().isNotEmpty() }
        assertTrue(tool.mac.patches().single().obj()!!["sidebarAutoSettleAfterDays"].long()!! > 14)
    }

    @Test fun `the size of code stays one when the terminal is touched while the ruler runs`() {
        stage = ToolStage("/${Spot.CodeSize.link}", tool())
        val prefs = stage.page.graph.prefs
        ruler("Code size").config[SemanticsActions.SetProgress].action!!(14f)
        stage.page.turn(12)
        assertNull("it still runs", prefs[AppearancePrefs.codeSize])
        stage.touch("Terminal")
        assertNull("the terminal follows the text as before", prefs[AppearancePrefs.terminalSize])
        assertNotNull(prefs[AppearancePrefs.codeSize])
    }

    @Test fun `with no computer chosen it does not say that none is connected`() {
        stage = ToolStage("/${SettingsPages.Code}", tool())
        SettingsScope.of(stage.page.graph).toggle(StandInMac.Id)
        stage.page.ready()
        assertEquals("No computer chosen", stage.state("Applies to"))
    }
}
