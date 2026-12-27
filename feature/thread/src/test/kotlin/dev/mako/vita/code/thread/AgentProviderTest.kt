package dev.mako.vita.code.thread

import android.app.Application
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w360dp-h800dp-420dpi", application = Application::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentProviderTest {
    @Test fun `the provider is identified in the agent row and a failed website step still has its label`() {
        val script = Script().apply {
            turn("Check the checkout flow")
            read("app/Checkout.kt", status = "failed")
            agent("Cart tests", "Checking the empty state")
            agent("Receipt", "Reviewing the totals")
        }
        val state = script.state()
        val items = state.items.map { item ->
            if (item.type != "dynamic_tool") item else item.copy(
                toolSurface = JsonPrimitive("browser"),
                toolIcon = buildJsonObject {
                    put("_tag", "website")
                    put("pageUrl", "https://shop.example/cart")
                    put("faviconUrl", "https://shop.example/favicon.png")
                },
            )
        }
        val agents = state.subagents.mapIndexed { i, agent -> agent.copy(driver = if (i == 0) "codex" else "claudeAgent") }
        val stage = ThreadStage()
        try {
            val rows = state.rows.mapIndexed { i, row -> row.copy(item = items[i]) }
            stage.show(Script.shell(), state.copy(items = items, rows = rows, subagents = agents))
            val shown = stage.words()
            stage.shot("agents-providers")
            assertTrue(shown.toString(), shown.any { "Cart tests" in it && "Codex" in it })
            assertTrue(shown.toString(), shown.any { "Receipt" in it && "Claude" in it })
            assertTrue(shown.toString(), shown.any { "Checkout.kt" in it })
        } finally {
            stage.end()
        }
    }
}
