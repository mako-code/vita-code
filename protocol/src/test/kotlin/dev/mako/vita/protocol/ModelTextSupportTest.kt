package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class ModelTextSupportTest {
    @Test
    fun `only a model that says so cannot write texts`() {
        val config = ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[{"instanceId":"a","models":[
            {"slug":"old"},{"slug":"yes","supportsTextGeneration":true},{"slug":"no","supportsTextGeneration":false}]}]}""").obj()!!)
        assertEquals(listOf("old", "yes"), config.providers.single().models.filter { it.writesText }.map { it.slug })
    }
}
