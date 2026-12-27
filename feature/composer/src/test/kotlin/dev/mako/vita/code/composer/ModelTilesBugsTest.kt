package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ServerConfig
import org.junit.Assert.assertTrue
import org.junit.Test

internal class ModelTilesBugsTest : StandInTest() {
    @Test
    fun `accounts that differ only at the end have room for the difference`() = with(stage) {
        fun height(prefix: String): Float {
            val providers = (1..2).joinToString { StandInMac.provider("agent$it", "codex", "$prefix $it") }
            val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[$providers]}""")), null, null)
            val tiles = tilesOf(catalog.providers.flatMap { it.models }, catalog, 0)
            show { ModelTiles(tiles, null, onWhy = {}) {} }
            return place("$prefix 1").height
        }
        val short = height("Account")
        assertTrue(height("Shared development account for the mobile application team") > short)
    }
}
