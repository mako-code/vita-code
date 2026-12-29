package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

/** `refusedUpdates` of `ServerConfig` and `discoveryUpdated` in `packages/contracts/src/server.ts`. */
class RefusedUpdatesTest {
    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()!!
    private val refusal = """{"targetVersion":"1.1.0","reason":"It did not start"}"""

    @Test fun `refused versions are read, and an old server names none`() {
        assertEquals(listOf(UpdateRefusal("1.1.0", "It did not start")), ServerConfig.of(json("""{"refusedUpdates":[$refusal,{"targetVersion":"1.2.0"}]}""")).refusedUpdates)
        assertEquals(emptyList<UpdateRefusal>(), ServerConfig.of(json("{}")).refusedUpdates)
    }

    @Test fun `a discovery event changes them only when it names them`() {
        fun event(payload: String) = json("""{"version":1,"type":"discoveryUpdated","payload":$payload}""")
        val told = applyConfigEvent(ServerConfig(), event("""{"refusedUpdates":[$refusal]}"""))
        assertEquals("1.1.0", told?.refusedUpdates?.single()?.targetVersion)
        assertEquals(told, applyConfigEvent(told, event("""{"availableEditors":[]}""")))
        assertEquals(emptyList<UpdateRefusal>(), applyConfigEvent(told, event("""{"refusedUpdates":[]}"""))?.refusedUpdates)
    }
}
