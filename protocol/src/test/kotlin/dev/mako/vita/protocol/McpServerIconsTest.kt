package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class McpServerIconsTest {
    private val icon = "data:image/png;base64,AAAA"

    @Test fun `icons are local data from configured servers with bounded retention`() {
        val sample = buildJsonObject {
            putJsonObject("icons") {
                put("unknown", icon)
                put("bad", "file:///image.png")
                repeat(100) { put("Server$it", icon) }
            }
        }
        val names = List(100) { "Server$it" }.toSet() + "bad"
        val result = mcpServerIcons(sample, names)
        assertEquals(16, result.size)
        assertEquals(icon, result["server0"])
        assertNull(result["unknown"])
        assertNull(result["bad"])
        assertNull(result["server99"])
    }

    @Test fun `a server cannot ask an automatic icon to visit an address or decode an oversized image`() {
        for (invalid in listOf(
            "https://example.test/a.png", "data:text/html;base64,AAAA", "data:image/png,AAAA",
            "data:image/png;base64,", "data:image/;base64,AAAA", "data:image/png;base64," + "A".repeat(32_772),
        )) assertNull(mcpServerIcon(JsonPrimitive(invalid)))
        assertEquals(icon, mcpServerIcon(JsonPrimitive(icon)))
    }
}
