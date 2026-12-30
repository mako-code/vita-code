package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelSelection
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

private const val Known = """"projectSettingsFolded":true,"defaultModelSelection":null,"fallbackModelSelection":null,"textGenerators":{},
    "textGenerationModelSelection":{"instanceId":"codex","model":"gpt-6-luna","options":[{"id":"reasoningEffort","value":"low"}]},
    "threadTitleInstructions":"","addProjectBaseDirectory":"","sidebarAutoSettleOnMerge":true,"sidebarAutoSettleAfterDays":7,"sidebarAutoSettleKeepPullRequests":false"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2400dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class DefaultSettingsTest {
    private val computer = ToolMac()
    private val more = ArrayList<StandInMac>()
    private lateinit var stage: ToolStage
    private val sonnet = json("""{"instanceId":"work","model":"sonnet"}""")

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        computer.close()
        more.forEach { it.close() }
    }

    private fun StandInMac.has(settings: String, models: String = """{"slug":"sonnet","name":"Sonnet"},{"slug":"voice","name":"Threads only","supportsTextGeneration":false}""", capabilities: String = """{"threadAutoSettlementScope":true}""") = apply {
        config = json("""{"environment":{"capabilities":$capabilities},"settings":{$settings},"providers":[
            {"driver":"claudeAgent","instanceId":"work","displayName":"Work","auth":{"status":"authenticated"},"models":[$models]},
            {"driver":"codex","instanceId":"codex","displayName":"Codex","auth":{"status":"authenticated"},"models":[{"slug":"gpt-6-luna","name":"Luna"}]}]}""")
        answers["server.updateSettings"] = { asked ->
            val next = applySettings(config["settings"].obj()!!, asked["patch"].obj()!!)
            config = JsonObject(config + ("settings" to next))
            next
        }
        answers["server.getConfig"] = { config }
    }

    private fun StandInMac.patches() = asked("server.updateSettings").map { it["patch"] }
    private val patches get() = computer.mac.patches()
    private fun open(link: String, prepare: dev.mako.vita.code.data.Graph.() -> Unit = {}) = ToolStage("/$link", computer, more = prepare).also { stage = it }
    private val scope get() = SettingsScope.of(stage.page.graph)

    private fun inProject() {
        scope.selectProject(scope.state.value.offered.single().key)
        stage.until("the project") { scope.state.value.targets.singleOrNull()?.projectId == "p" }
        stage.page.turn(30)
    }

    @Test fun `the models of a computer are chosen and given up again`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(SettingsPages.Agents)) {
            touch("Default model"); touch("Sonnet")
            until("the default") { patches.size == 1 }
            assertEquals(JsonObject(mapOf("defaultModelSelection" to sonnet)), patches.last())
            touch("Fallback model"); touch("Sonnet")
            until("the fallback") { patches.size == 2 }
            assertEquals(JsonObject(mapOf("fallbackModelSelection" to sonnet)), patches.last())
            // The sheet opens at the options of the chosen model. Its name leads back to the list.
            touch("Fallback model"); touch("Sonnet"); touch("None")
            until("no fallback") { patches.size == 3 }
            assertEquals(json("""{"fallbackModelSelection":null}"""), patches.last())
        }
    }

    @Test fun `titles are written by a model that can, and automatic is the server's own default`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(SettingsPages.Agents)) {
            touch("Text model")
            assertFalse("it can't write titles", says("Threads only"))
            touch("Sonnet")
            until("the text model") { patches.size == 1 }
            assertEquals(JsonObject(mapOf("textGenerationModelSelection" to sonnet)), patches.last())
            touch("Text model"); touch("Sonnet"); touch("Automatic")
            until("the default") { patches.size == 2 }
            assertEquals(JsonObject(mapOf("textGenerationModelSelection" to AutomaticText)), patches.last())
        }
    }

    @Test fun `a project keeps everything else it has, and can go back to the computer`() {
        val kept = """"defaultRuntimeMode":"auto","providerInstances":{"codex":{"enabled":true}},"fromLater":{"a":1}"""
        computer.mac.has("""$Known,"projectSettingsOverrides":{"p":{$kept},"other":{"defaultAutoPull":true}}""")
        with(open(SettingsPages.Agents)) {
            inProject()
            assertNull("only a computer has one", row("Fallback model"))
            touch("Default model")
            assertNull("nothing of its own to give up", row("Same as the computer"))
            touch("Sonnet")
            until("the project's own") { patches.size == 1 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{$kept,"defaultModelSelection":$sonnet}}}"""), patches.last())
            val own = scope.state.value.modelPlaces().single()
            assertEquals(ModelSelection("work", "sonnet"), own.saved(ModelSetting.Default))
            touch("Text model"); touch("Sonnet")
            until("the text model") { patches.size == 2 }
            touch("Text model"); touch("Sonnet"); touch("Same as the computer")
            until("it inherits") { patches.size == 3 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{$kept,"defaultModelSelection":$sonnet}}}"""), patches.last())
            until("nothing is on its way") { scope.reset(setOf(ModelSetting.Default.key)) }
            until("the default is given up") { patches.size == 4 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{$kept}}}"""), patches.last())
        }
    }

    @Test fun `a server that never moved project defaults still shows the old one`() {
        computer.mac.projects = listOf(computer.mac.projects.single().replaceFirst("{", """{"defaultModelSelection":{"instanceId":"work","model":"sonnet"},"""))
        computer.mac.has("""${Known.replace("\"projectSettingsFolded\":true", "\"projectSettingsFolded\":false")},"projectSettingsOverrides":{}""")
        with(open(SettingsPages.Agents)) {
            assertNull(scope.state.value.modelPlaces().single().saved(ModelSetting.Default))
            inProject()
            assertEquals(ModelSelection("work", "sonnet"), scope.state.value.modelPlaces().single().saved(ModelSetting.Default))
        }
    }

    @Test fun `an old server is not offered what it would drop`() {
        computer.mac.has(""""sidebarAutoSettleAfterDays":7""", capabilities = "{}")
        with(open(SettingsPages.Agents)) {
            for (name in listOf("Default model", "Fallback model", "Text model")) assertNull(name, row(name))
            assertNull(field("Title instructions"))
            assertFalse(scope.state.value.offersKeepPulls())
            assertFalse(scope.state.value.know(BaseFolderKey))
        }
    }

    @Test fun `a computer without the model keeps its own choice`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        val other = StandInMac(id = "second", label = "Laptop").also(more::add).has("""$Known,"projectSettingsOverrides":{}""", models = """{"slug":"opus","name":"Opus"}""")
        with(open(SettingsPages.Agents) {
            val first = environments.connections.value!!.single()
            environments.set("_connections", listOf(first, follows(other, "Laptop")))
        }) {
            until("both") { scope.state.value.targets.size == 2 }
            page.turn(30)
            touch("Default model"); touch("Sonnet")
            until("the one that has it") { patches.size == 1 }
            assertTrue(other.patches().isEmpty())
            assertTrue(Nowhere.said.toString(), Nowhere.said.any { "Laptop" in it })
            until("they differ") { scope.state.value.modelPlaces().map { it.saved(ModelSetting.Default) } == listOf(ModelSelection("work", "sonnet"), null) }
        }
    }

    @Test fun `title instructions are saved trimmed when the page closes`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(SettingsPages.Agents)) {
            type("Title instructions", "  Lead with the subject. ")
            shown = false
            until("the instructions") { patches.isNotEmpty() }
            assertEquals(listOf(json("""{"threadTitleInstructions":"Lead with the subject."}""")), patches)
        }
    }

    @Test fun `the base folder belongs to a computer`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(Spot.BaseFolder.link)) {
            type("Base folder for projects", "~/code ")
            shown = false
            until("the folder") { patches.isNotEmpty() }
            assertEquals(listOf(json("""{"addProjectBaseDirectory":"~/code"}""")), patches)
        }
    }

    @Test fun `threads with an open pull request can be kept from settling by age`() {
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(SettingsPages.ThreadList)) {
            touch("Keep threads with an open pull request")
            until("it is on") { patches.isNotEmpty() }
            assertEquals(listOf(json("""{"sidebarAutoSettleKeepPullRequests":true}""")), patches)
            touch("After days without activity")
            until("nothing settles by age") { !scope.state.value.offersKeepPulls() }
        }
    }

    @Test fun `without the right to change settings the model is only shown`() {
        computer.mac.scopes = computer.mac.scopes - Scope.SettingsWrite.wire
        computer.mac.has("""$Known,"projectSettingsOverrides":{}""")
        with(open(SettingsPages.Agents)) { assertTrue(row("Default model")!!.config.contains(SemanticsProperties.Disabled)) }
    }

    @Test fun `options of the last model do not stay with the next`() {
        val before = json("""{"defaultModelSelection":{"instanceId":"codex","model":"a","options":[{"id":"reasoningEffort","value":"high"}]}}""")
        val next = JsonObject(mapOf("defaultModelSelection" to sonnet))
        assertEquals(next, applySettings(before, next))
    }

    @Test fun `options are the same in either form a server writes them`() {
        val list = json("""{"o":[{"id":"effort","value":"low"}]}""")["o"]
        assertTrue(sameModel(ModelSelection("a", "m", list), ModelSelection("a", "m", json("""{"effort":"low"}"""))))
        assertFalse(sameModel(ModelSelection("a", "m", list), ModelSelection("a", "m")))
        assertFalse(sameModel(ModelSelection("a", "m"), null))
    }
}
