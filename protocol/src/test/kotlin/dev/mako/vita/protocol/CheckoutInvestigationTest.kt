package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class CheckoutInvestigationTest {
    @Test
    fun `only an agent that says so cannot read a checkout`() {
        val config = ServerConfig.of(WireJson.parseToJsonElement("""{"providers":[{"instanceId":"old","models":[]},
            {"instanceId":"yes","investigatesCheckout":true,"models":[]},{"instanceId":"no","investigatesCheckout":false,"models":[]}]}""").obj()!!)
        assertEquals(listOf("old", "yes"), config.providers.filter { it.investigatesCheckout }.map { it.instanceId })
    }
}
