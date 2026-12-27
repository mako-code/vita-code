package dev.mako.vita.code.thread

import android.app.Application
import dev.mako.vita.protocol.ContextTransfer
import dev.mako.vita.protocol.SavedOutput
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Output that is not whole, a result that was deleted, and a fork that reported back. Each look has its own process of drawing. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
abstract class OutputLook(private val name: String, private val dark: Boolean = true, private val font: Float = 1f, private val look: String? = null) {
    @Test fun pictures() {
        assumeTrue(System.getenv("VITA_PICTURES") != null)
        look?.let { RuntimeEnvironment.setQualifiers(it) }
        val stage = ThreadStage(dark, font)
        try {
            val work = Script().apply {
                Script.question(this)
                ran("npm run build", "Build the app")
                read("${Script.Folder}/home/App.kt")
                say("The build is green.")
                done()
            }.state().let { state ->
                fun change(item: dev.mako.vita.protocol.TurnItem) = when (item.type) {
                    "command_execution" -> item.copy(output = JsonPrimitive((1..40).joinToString("\n") { "[$it/212] Compiling Module$it.swift" }), savedOutput = SavedOutput("/Users/me/logs/build.txt"))
                    "dynamic_tool" -> item.copy(toolName = "deploy_site", input = buildJsonObject { put("site", "docs") }, outputExpired = true)
                    else -> item
                }
                state.copy(items = state.items.map(::change), rows = state.rows.map { it.copy(item = change(it.item)) }, transfers = listOf(ContextTransfer("x", "merge_back", "pending", "fork", "t")))
            }
            stage.show(Script.shell(), work)
            stage.shot("merged-back-$name")
            stage.host.let { host ->
                val model = FeedModel(host)
                model.toggleRun("r1")
                work.items.filter { it.type == "command_execution" || it.type == "dynamic_tool" }.forEach { step -> model.opened.value = model.opened.value.let { it.copy(steps = it.steps + "local:t:${step.id}") } }
            }
            stage.turn(1_500)
            stage.shot("output-$name")
        } finally {
            stage.end()
        }
    }
}

class OutputDarkPictures : OutputLook("dark")
class OutputLightPictures : OutputLook("light", dark = false)
class OutputGermanPictures : OutputLook("german", look = "+de")
class OutputLargePictures : OutputLook("large", font = 2f)
