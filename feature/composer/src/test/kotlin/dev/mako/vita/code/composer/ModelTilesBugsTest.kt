package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.width
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ModelSelection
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

    @Test
    fun `a long account in All models leaves its neighbors in sight`() = with(stage) {
        val names = listOf("Personal", "Shared development account for the mobile design team CLI", "Studio")
        val providers = names.mapIndexed { i, name -> StandInMac.provider("agent$i", "codex", name) }.joinToString()
        val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[$providers]}""")), null, null)
        val current = ModelSelection("agent1", catalog.providers[1].models.first().slug)
        val picked = mutableListOf<String>()
        show {
            Box(Modifier.width(320.dp)) {
                AllModels(catalog, null, null, current, null, emptyMap(), {}, {}) { picked += it.instanceId }
            }
        }
        val left = place("Personal")
        val right = place("Studio")
        assertTrue("edges visible: $left, $right", left.width > 0 && right.width > 0)
        tap("Studio")
        tap(catalog.providers.last().models.first().name, exact = false)
        assertEquals(listOf("agent2"), picked)
    }
}
