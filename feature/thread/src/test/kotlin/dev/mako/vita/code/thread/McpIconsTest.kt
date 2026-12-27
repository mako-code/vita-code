package dev.mako.vita.code.thread

import android.app.Application
import android.graphics.Bitmap
import java.io.ByteArrayOutputStream
import java.util.Base64
import dev.mako.vita.code.data.ThreadPhase
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Scope
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** A server name on a turn is enough. Never look up the tool's own URL on the phone. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class McpIconsTest {
    @Test fun `visible MCP rows share a single lookup and stop using the icon when read access ends`() {
        val script = Script().apply {
            turn("Check the checkout flow")
            read("app/Checkout.kt")
            read("app/Cart.kt")
        }
        val state = script.state()
        val identifying = json("""{"key":"mcp:studio","kind":"integration","name":"Studio"}""")
        val items = state.items.map { item ->
            if (item.type == "dynamic_tool") item.copy(toolSource = identifying) else item
        }
        val rows = state.rows.mapIndexed { i, row -> row.copy(item = items[i]) }
        val stage = ThreadStage()
        try {
            stage.begin(Script.shell(), state.copy(items = items, rows = rows), ThreadPhase.Live)
            val line = PlayedLine(stage.host.connection)
            val method = "mcpGateway.serverIcons"
            stage.serverConfig(ServerConfig.of(json("""{"settings":{"mcpServers":{"Local":{"transport":{"type":"stdio"}}}}}""")))
            stage.turn(450)
            assertTrue(line.asked(method).isEmpty())
            stage.serverConfig(ServerConfig.of(json("""{"settings":{"mcpServers":{"Studio":{"transport":{"type":"http"}}}}}""")))
            fun until(label: String, ready: () -> Boolean) {
                val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(6)
                while (!ready()) {
                    if (System.nanoTime() > end) error("Never saw $label. ${stage.words()}")
                    stage.turn(32)
                }
            }
            until("the icon request") { line.asked(method).isNotEmpty() }
            val request = line.asked(method).single()
            assertTrue(request.payload.isEmpty())
            val color = 0xffc729f2.toInt()
            val picture = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
            picture.eraseColor(color)
            val bytes = ByteArrayOutputStream()
            picture.compress(Bitmap.CompressFormat.PNG, 100, bytes)
            picture.recycle()
            val mark = "data:image/png;base64," + Base64.getEncoder().encodeToString(bytes.toByteArray())
            line.answer(request, json("""{"icons":{"Studio":"$mark","Other":"$mark"}}"""))
            until("only the configured server") { stage.host.serverIcons.value == mapOf("studio" to mark) }
            fun painted(): Int {
                val image = stage.seen(0.25f)
                val pixels = IntArray(image.width * image.height)
                image.getPixels(pixels, 0, image.width, 0, 0, image.width, image.height)
                image.recycle()
                return pixels.count { it == color }
            }
            until("both server icons") { painted() > 100 }
            stage.shot("server-marks")
            assertEquals(1, line.asked(method).size)
            stage.permissions(emptySet())
            until("cleared icons") { stage.host.serverIcons.value.isEmpty() && painted() == 0 }
            assertEquals(1, line.asked(method).size)

            // A response from a previous configuration must not put an icon back on screen.
            stage.permissions(setOf(Scope.OrchestrationRead.wire))
            until("new lookup") { line.asked(method).size == 2 }
            stage.serverConfig(ServerConfig())
            stage.turn(200)
            line.answer(line.asked(method).last(), json("""{"icons":{"Studio":"$mark"}}"""))
            stage.turn(400)
            assertTrue(stage.host.serverIcons.value.isEmpty())
            assertEquals(0, painted())
        } finally {
            stage.end()
        }
    }
}
