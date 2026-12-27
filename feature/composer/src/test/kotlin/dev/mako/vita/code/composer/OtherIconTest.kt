package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.size
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.AssetRef
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.AssetImage
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Test

/** A row that shows another project than before. */
internal class OtherIconTest : WritingTest() {
    @Test
    fun `another project brings its own picture`() = with(stage) {
        val asked = { mac.asked("assets.createUrl").map { it["resource"].obj()!!["cwd"].str() } }
        // A missing file would trigger an independent URL renewal.
        mac.pages["/icons/shop.svg"] = {
            mockwebserver3.MockResponse.Builder().code(200).setHeader("Content-Type", "image/svg+xml")
                .body("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 24 24"><circle cx="12" cy="12" r="9" fill="#e03050"/></svg>""").build()
        }
        mac.answers["assets.createUrl"] = { json("""{"relativeUrl":"/icons/shop.svg","expiresAt":${System.currentTimeMillis() + 600_000}}""") }
        var folder by mutableStateOf("/work/shop")
        show { AssetImage(AssetRef.projectIcon(host.id, folder, null), null, Modifier.size(24.dp)) }
        until("the first") { asked().isNotEmpty() }
        turn(300)
        assertEquals(listOf("/work/shop"), asked())
        folder = "/work/garden"
        until("the picture of the other one") { asked() == listOf("/work/shop", "/work/garden") }
    }
}
