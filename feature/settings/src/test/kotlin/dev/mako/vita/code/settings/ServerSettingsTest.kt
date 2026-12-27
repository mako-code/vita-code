package dev.mako.vita.code.settings

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun json(text: String): JsonObject = WireJson.parseToJsonElement(text).obj()!!

class ServerSettingsTest {
    private val stored = json("""{"defaultRuntimeMode":"auto","defaultAutoPull":true,"projectSettingsOverrides":{"p1":{"defaultRuntimeMode":"full-access","mcpServers":{"a":{}}},"p2":{"defaultAutoPull":false}}}""")
    private fun target(project: String?, id: String = "one", settings: JsonObject = stored, policy: ManagedPolicy? = null) = SettingsTarget(id, id, project, settings, policy)

    @Test
    fun `a project reads its own values over the computer's`() {
        assertEquals(JsonPrimitive("full-access"), target("p1").effective["defaultRuntimeMode"])
        assertEquals(JsonPrimitive(true), target("p1").effective["defaultAutoPull"])
        assertNull("tools are merged by name, not replaced", target("p1").effective["mcpServers"])
        assertEquals(JsonPrimitive("auto"), target("unknown").effective["defaultRuntimeMode"])
    }

    @Test
    fun `a project change sends the whole entry of each checkout and nothing of the others`() {
        val plan = planSettings(listOf(target("p1"), target("p2"), target("p1", "two", json("{}"))), json("""{"defaultAutoPull":true}"""))
        assertEquals(listOf("one", "two"), plan.map { it.environmentId })
        assertEquals(
            json("""{"projectSettingsOverrides":{"p1":{"defaultRuntimeMode":"full-access","mcpServers":{"a":{}},"defaultAutoPull":true},"p2":{"defaultAutoPull":true}}}"""),
            plan[0].patch,
        )
        assertEquals(json("""{"projectSettingsOverrides":{"p1":{"defaultAutoPull":true}}}"""), plan[1].patch)
    }

    @Test
    fun `null is stored where it means something and removes the value elsewhere`() {
        fun entry(key: String) = planSettings(listOf(target("p1")), JsonObject(mapOf(key to JsonNull))).single().patch["projectSettingsOverrides"].obj()!!["p1"].obj()!!
        assertEquals(JsonNull, entry("sidebarAutoSettleAfterDays")["sidebarAutoSettleAfterDays"])
        assertFalse("defaultRuntimeMode" in entry("defaultRuntimeMode"))
    }

    @Test
    fun `a setting projects cannot have is never written into one`() {
        assertEquals(emptyList<SettingsWrite>(), planSettings(listOf(target("p1")), json("""{"mcpGatewayEnabled":true}""")))
    }

    @Test
    fun `resetting the last own value removes the project's entry`() {
        val plan = planSettingsReset(listOf(target("p1"), target("p2"), target(null)), setOf("defaultAutoPull"))
        val entries = plan.single().patch["projectSettingsOverrides"].obj()!!
        assertEquals(JsonNull, entries["p2"])
        assertEquals(setOf("defaultRuntimeMode", "mcpServers"), entries["p1"].obj()!!.keys)
        // The local copy forgets the entry too, instead of keeping a null.
        assertEquals(setOf("p1"), applySettings(stored, plan.single().patch)["projectSettingsOverrides"].obj()!!.keys)
    }

    @Test
    fun `an absent value and a null are the same, different ones are mixed`() {
        val a = target(null, "a", json("""{"x":null,"y":1}"""))
        val b = target(null, "b", json("""{"y":2}"""))
        assertFalse(Shared.of(listOf(a, b), "x").mixed)
        assertTrue(Shared.of(listOf(a, b), "y").mixed)
        assertTrue(Shared.of(emptyList(), "y").mixed)
    }

    @Test
    fun `a lock covers what is inside it and what contains it`() {
        val policy = ManagedPolicy("Acme", null, listOf("providers.codex", "automations"), json("{}"))
        assertTrue(policy.locks("providers"))
        assertTrue(policy.locks("providers.codex.enabled"))
        assertFalse(policy.locks("providers.claude"))
        assertFalse(policy.locks("automationsOther"))
        assertEquals("Acme", listOf(target(null), target(null, "two", policy = policy)).lockedBy("automations"))
    }

    @Test
    fun `turning an environment off keeps the offline ones, and all on means every later one too`() {
        assertEquals(setOf("b", "offline"), toggleEnvironment(null, setOf("a", "b"), setOf("a", "b", "offline"), "a"))
        assertNull(toggleEnvironment(setOf("b", "offline"), setOf("a", "b"), setOf("a", "b", "offline"), "a"))
        assertEquals(setOf("b"), toggleEnvironment(setOf("b"), setOf("b"), setOf("a", "b"), "a"))
    }
}
