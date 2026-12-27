package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ModelCatalog
import dev.mako.vita.protocol.ServerConfig
import org.junit.Assert.assertEquals
import org.junit.Test

internal class AllModelsBugsTest : StandInTest() {
    @Test
    fun `a provider repeating a model still lets it be chosen`() = with(stage) {
        val model = """{"slug":"opus","name":"Claude Opus","subProvider":"opus"}"""
        val provider = StandInMac.provider("backend", "claudeAgent", "Claude", """"models":[$model,$model]""")
        val catalog = ModelCatalog.of(ServerConfig.of(json("""{"settings":{},"providers":[$provider]}""")), null, null)
        var picked: String? = null
        show { AllModels(catalog, null, null, null, null, emptyMap(), {}, {}) { picked = it.slug } }
        tap("Opus")
        assertEquals("opus", picked)
    }
}
