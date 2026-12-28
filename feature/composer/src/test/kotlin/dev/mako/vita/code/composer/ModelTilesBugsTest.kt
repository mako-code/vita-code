package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ServerConfig
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ModelTilesBugsTest : StandInTest() {
    @Test
    fun `accounts that differ only at the end have room for the difference`() = with(stage) {
        val prefix = "Shared development account for the mobile application team"
        val providers = (1..2).joinToString { StandInMac.provider("agent$it", "codex", "$prefix $it") }
        val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[$providers]}""")), null, null)
        val tiles = tilesOf(catalog.providers.flatMap { it.models }, catalog, 0)
        val picked = mutableListOf<String>()
        show { ModelTiles(tiles, null, onWhy = { error(it) }) { picked += it.instanceId } }
        val first = place("$prefix 1")
        val second = place("$prefix 2")
        assertTrue("each account has its own row", first.height > 0 && first.bottom <= second.top)
        tap("$prefix 1", exact = false)
        tap("$prefix 2", exact = false)
        assertEquals(listOf("agent1", "agent2"), picked)
    }
}
