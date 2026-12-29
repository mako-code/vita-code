package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Nothing that could delete more goes out before somebody has read what it does and where. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WorktreesPageTest {
    private val tool = ToolMac()
    private val mac get() = tool.mac
    private lateinit var stage: ToolStage
    private val update = "server.updateSettings"
    private val everything = """{"storageCleanup":true,"projectWorktreeCleanup":true,"settledWorktreeCleanup":true,"storageCleanupRun":true,"worktreesDirectory":true}"""

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        tool.close()
    }

    private fun open(settings: String = "{}", capabilities: String = everything, project: Boolean = false, write: Boolean = true): ToolStage {
        if (!write) mac.scopes = mac.scopes - Scope.SettingsWrite.wire
        mac.config = JsonObject(mac.config + json("""{"settings":$settings,"environment":{"capabilities":$capabilities}}"""))
        mac.answers[update] = { asked ->
            val next = applySettings(mac.config["settings"].obj()!!, asked["patch"].obj()!!)
            mac.config = JsonObject(mac.config + ("settings" to next))
            next
        }
        stage = ToolStage("/${SettingsPages.Worktrees}", tool)
        if (project) {
            val scope = SettingsScope.of(stage.page.graph)
            stage.until("the project is known") { scope.state.value.groups.isNotEmpty() }
            scope.selectProject(scope.state.value.groups.single().key)
            stage.until("it is chosen") { scope.state.value.projectSelected && stage.field("Location") == null }
            stage.page.turn(30)
        }
        return stage
    }

    private fun ToolStage.patches() = heard(update).map { it["patch"] }

    @Test fun `deletion is turned on only after its place and rules were confirmed`() = with(open("""{"projectSettingsOverrides":{"p":{"worktreeCleanup":{"mode":"off"}}}}""")) {
        assertTrue(says("No worktrees are deleted automatically."))
        touch("With deleted threads")
        assertTrue(patches().isEmpty())
        assertTrue(says("Delete worktrees automatically?") && says("Studio Mac") && says("This can’t be undone"))
        assertTrue("projects apart are counted", says("1 project has its own rules"))
        touch("Cancel")
        assertTrue(patches().isEmpty())
        touch("With deleted threads")
        touch("Apply rules")
        until("it was sent") { patches().isNotEmpty() }
        assertEquals(listOf(json("""{"storageCleanup":{"worktreeOnDelete":true}}""")), patches())
    }

    @Test fun `deleting less needs no question`() = with(open("""{"storageCleanup":{"worktreeOnDelete":true,"worktreeOnMerge":true}}""")) {
        touch("After merging")
        assertFalse(says("Delete worktrees automatically?"))
        until("it was sent") { patches().isNotEmpty() }
        assertEquals(listOf(json("""{"storageCleanup":{"worktreeOnMerge":false}}""")), patches())
    }

    @Test fun `a confirmation is void once the rules have changed elsewhere`() = with(open()) {
        touch("With deleted threads")
        mac.config = JsonObject(mac.config + ("settings" to json("""{"storageCleanup":{"worktreeAfterDays":1}}""")))
        val scope = SettingsScope.of(page.graph)
        until("the news") { scope.state.value.targets.single().cleanupRules.inactiveDays == 1 }
        touch("Apply rules")
        assertTrue(Nowhere.said.toString(), Nowhere.said.any { "settings changed" in it })
        assertTrue(patches().isEmpty())
    }

    @Test fun `use defaults asks when the computer deletes more than the project`() =
        with(open("""{"storageCleanup":{"worktreeOnMerge":true},"projectSettingsOverrides":{"p":{"defaultAutoPull":true,"worktreeCleanup":{"mode":"off"}}}}""", project = true)) {
            assertNull("rules that are off are not offered", row("After merging"))
            touch("Use defaults")
            assertTrue(patches().isEmpty())
            assertTrue(says("Delete worktrees automatically?") && says("Shop on Studio Mac"))
            touch("Apply rules")
            until("it was sent") { patches().isNotEmpty() }
            assertEquals(listOf(json("""{"projectSettingsOverrides":{"p":{"defaultAutoPull":true}}}""")), patches())
        }

    @Test fun `an older computer is told nothing and says what it lacks`() = with(open(capabilities = "{}")) {
        assertTrue(says("Not available with the T3 Code version on Studio Mac."))
        assertNull(row("With deleted threads"))
        assertNull(field("Location"))
        assertTrue(patches().isEmpty())
    }

    @Test fun `later rules are hidden where they are unknown`() = with(open(capabilities = """{"storageCleanup":true}""")) {
        assertTrue(row("With deleted threads") != null && row("Thread inactive") != null)
        assertNull(row("Thread settled"))
        assertNull(row("Keep if it has"))
        assertNull("no folder of its own either", field("Location"))
    }

    @Test fun `a project needs a computer that knows project rules`() = with(open(capabilities = """{"storageCleanup":true}""", project = true)) {
        assertTrue(says("Not available with the T3 Code version on Studio Mac."))
        assertNull(row("With deleted threads"))
    }

    @Test fun `without the permission nothing can be touched`() = with(open(write = false)) {
        assertTrue(row("With deleted threads")!!.config.contains(SemanticsProperties.Disabled))
        assertNull(field("Location"))
    }

    @Test fun `a new folder is sent alone when the page is left`() = with(open("""{"worktreesDirectory":"/old"}""")) {
        type("Location", " ~/worktrees ")
        shown = false
        page.turn(10)
        until("it was sent") { patches().isNotEmpty() }
        assertEquals(listOf(json("""{"worktreesDirectory":"~/worktrees"}""")), patches())
    }
}
