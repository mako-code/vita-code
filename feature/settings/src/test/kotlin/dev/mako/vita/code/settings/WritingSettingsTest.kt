package dev.mako.vita.code.settings

import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private const val Plain = """"sourceControlWritingStyle":{"mode":"repo_conventions","customInstructions":"","followChangeRequestTemplates":true}"""
private const val Custom = """"sourceControlWritingStyle":{"mode":"custom","customInstructions":"Be brief.","followChangeRequestTemplates":true}"""
private const val Rest = """"textGenerators":{},"sourceControlWriterModelSelection":null,"reviewGuideModelSelection":null,"reviewGuideInstructions":"","pullRequestMergeMethod":null"""

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h3200dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class WritingSettingsTest {
    private val computer = ToolMac()
    private val more = ArrayList<StandInMac>()
    private lateinit var stage: ToolStage

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        computer.close()
        more.forEach { it.close() }
    }

    private fun StandInMac.has(settings: String) = apply {
        config = json("""{"environment":{"capabilities":{}},"settings":{$settings},"providers":[
            {"driver":"claudeAgent","instanceId":"work","displayName":"Work","auth":{"status":"authenticated"},"models":[{"slug":"sonnet","name":"Sonnet"}]},
            {"driver":"opencode","instanceId":"light","displayName":"Light","auth":{"status":"authenticated"},"investigatesCheckout":false,"models":[{"slug":"tiny","name":"Tiny"}]}]}""")
        answers["server.updateSettings"] = { asked ->
            val next = applySettings(config["settings"].obj()!!, asked["patch"].obj()!!)
            config = JsonObject(config + ("settings" to next))
            next
        }
        answers["server.getConfig"] = { config }
    }

    private fun known(style: String = Plain, guides: Boolean = false, projects: String = "{}") = """$style,$Rest,"reviewGuidesEnabled":$guides,"projectSettingsOverrides":$projects"""
    private fun StandInMac.patches() = asked("server.updateSettings").map { it["patch"] }
    private val patches get() = computer.mac.patches()
    private fun open(prepare: Graph.() -> Unit = {}) = ToolStage("/${SettingsPages.Code}", computer, more = prepare).also { stage = it }
    private val scope get() = SettingsScope.of(stage.page.graph)

    private fun inProject() {
        scope.selectProject(scope.state.value.offered.single().key)
        stage.until("the project") { scope.state.value.targets.singleOrNull()?.projectId == "p" }
        stage.page.turn(30)
    }

    private fun second(settings: String): Pair<StandInMac, Graph.() -> Unit> {
        val other = StandInMac(id = "second", label = "Laptop").also(more::add).has(settings)
        val both: Graph.() -> Unit = {
            val first = environments.connections.value!!.single()
            environments.set("_connections", listOf(first, follows(other, "Laptop")))
        }
        return other to both
    }

    @Test fun `a computer is only sent the part of the style that changed`() {
        computer.mac.has(known())
        with(open()) {
            assertNull("no instructions without that style", field("Writing instructions"))
            touch("Writing style"); touch("Your instructions")
            until("the style") { patches.size == 1 && field("Writing instructions") != null }
            assertEquals(json("""{"sourceControlWritingStyle":{"mode":"custom"}}"""), patches.last())
            touch("Use pull request templates")
            until("the templates") { patches.size == 2 }
            assertEquals(json("""{"sourceControlWritingStyle":{"followChangeRequestTemplates":false}}"""), patches.last())
            type("Writing instructions", " Be brief. ")
            shown = false
            until("the instructions") { patches.size == 3 }
            assertEquals(json("""{"sourceControlWritingStyle":{"customInstructions":"Be brief."}}"""), patches.last())
        }
    }

    @Test fun `words typed before another style is chosen do not bring the old style back`() {
        computer.mac.has(known(Custom))
        with(open()) {
            type("Writing instructions", "Be brief and kind.")
            touch("Writing style"); touch("Conventional Commits")
            until("the field is gone") { field("Writing instructions") == null }
            shown = false
            page.turn(30)
            until("the words are kept") { scope.state.value.writingStyle() == WritingStyle("conventional_commits", "Be brief and kind.", true) && patches.isNotEmpty() }
            assertEquals(json("""{"mode":"conventional_commits","customInstructions":"Be brief and kind.","followChangeRequestTemplates":true}"""), computer.mac.config["settings"].obj()!!["sourceControlWritingStyle"])
        }
    }

    @Test fun `a project gets the whole style and keeps everything else it has`() {
        val kept = """"defaultRuntimeMode":"auto","fromLater":{"a":1}"""
        computer.mac.has(known(Custom, projects = """{"p":{$kept}}"""))
        with(open()) {
            inProject()
            touch("Use pull request templates")
            until("the project's own") { patches.size == 1 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{$kept,"sourceControlWritingStyle":{"mode":"custom","customInstructions":"Be brief.","followChangeRequestTemplates":false}}}}"""), patches.last())
        }
    }

    @Test fun `instructions for places with different styles are used in all of them`() {
        computer.mac.has(known())
        val (other, both) = second(known(Custom))
        with(open(both)) {
            until("both") { scope.state.value.targets.size == 2 }
            page.turn(30)
            assertEquals(WritingStyle(null, null, true), scope.state.value.writingStyle())
            type("Writing instructions (mixed)", "Be kind.")
            shown = false
            until("both have them") { patches.isNotEmpty() && other.patches().isNotEmpty() }
            val sent = json("""{"sourceControlWritingStyle":{"mode":"custom","customInstructions":"Be kind."}}""")
            assertEquals(listOf(sent), patches)
            assertEquals(listOf(sent), other.patches())
        }
    }

    @Test fun `the models follow another one until they are chosen`() {
        computer.mac.has(known(guides = true))
        with(open()) {
            touch("Writing model")
            assertNotNull("it can write", row("Tiny"))
            touch("Sonnet")
            until("the writer") { patches.size == 1 }
            assertEquals(json("""{"sourceControlWriterModelSelection":{"instanceId":"work","model":"sonnet"}}"""), patches.last())
            touch("Guide model")
            assertNull("it can't read a checkout", row("Tiny"))
            touch("Sonnet")
            until("the guide") { patches.size == 2 }
            assertEquals(json("""{"reviewGuideModelSelection":{"instanceId":"work","model":"sonnet"}}"""), patches.last())
            touch("Guide model"); touch("Sonnet"); touch("Same as the writing model")
            until("it follows again") { patches.size == 3 }
            assertEquals(json("""{"reviewGuideModelSelection":null}"""), patches.last())
        }
    }

    @Test fun `for a project the text model and the computer's choice are two things`() {
        val sonnet = """{"instanceId":"work","model":"sonnet"}"""
        computer.mac.has(known().replace(""""sourceControlWriterModelSelection":null""", """"sourceControlWriterModelSelection":$sonnet"""))
        with(open()) {
            inProject()
            touch("Writing model"); touch("Sonnet")
            assertNull("nothing of its own to give up", row("Same as the computer"))
            touch("Same as the text model")
            until("its own null") { patches.size == 1 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{"sourceControlWriterModelSelection":null}}}"""), patches.last())
            assertNull(scope.state.value.modelPlaces().single().saved(ModelSetting.Writer))
            until("nothing is on its way") { scope.reset(setOf(ModelSetting.Writer.key)) }
            until("it is given up") { patches.size == 2 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":null}}"""), patches.last())
            until("the computer's") { scope.state.value.modelPlaces().single().saved(ModelSetting.Writer) == ModelSelection("work", "sonnet") }
        }
    }

    @Test fun `guides are turned on for a computer and described for a project`() {
        computer.mac.has(known())
        with(open()) {
            assertNull(row("Guide model"))
            inProject()
            assertFalse("nothing to set while they are off", says("Review guides"))
            scope.selectProject(null)
            until("the computer") { row("Offer review guides") != null }
            touch("Offer review guides")
            until("they are on") { patches.size == 1 && row("Guide model") != null }
            assertEquals(json("""{"reviewGuidesEnabled":true}"""), patches.last())
            inProject()
            assertNull("only a computer turns them on", row("Offer review guides"))
            type("Guide instructions", "Skip tests. ")
            shown = false
            until("the instructions") { patches.size == 2 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{"reviewGuideInstructions":"Skip tests."}}}"""), patches.last())
        }
    }

    @Test fun `a merge method is set, and a project can go back to the last one used`() {
        computer.mac.has(known())
        with(open()) {
            touch("Merge method"); touch("Squash and merge")
            until("the method") { patches.size == 1 }
            assertEquals(json("""{"pullRequestMergeMethod":"squash"}"""), patches.last())
            inProject()
            touch("Last used")
            until("the project's own null") { patches.size == 2 }
            assertEquals(json("""{"projectSettingsOverrides":{"p":{"pullRequestMergeMethod":null}}}"""), patches.last())
        }
    }

    @Test fun `an old server is not offered what it would refuse`() {
        computer.mac.has(""""sourceControlWritingStyle":"Be brief.","defaultAutoPull":true""")
        with(open()) {
            val state = scope.state.value
            assertTrue(WritingSpots.none(state::offersWriting))
            assertTrue(listOf("Writing style", "Writing model", "Offer review guides", "Merge method").all { row(it) == null })
        }
    }

    @Test fun `changes that wait for each other keep every part of the style`() {
        val before = json("""{"sourceControlWritingStyle":{"mode":"custom"},"reviewGuideModelSelection":{"instanceId":"a","model":"m","options":[]}}""")
        val after = json("""{"sourceControlWritingStyle":{"customInstructions":"x"},"reviewGuideModelSelection":{"instanceId":"b","model":"n"}}""")
        assertEquals(json("""{"sourceControlWritingStyle":{"mode":"custom","customInstructions":"x"},"reviewGuideModelSelection":{"instanceId":"b","model":"n"}}"""), joined(before, after))
    }
}
