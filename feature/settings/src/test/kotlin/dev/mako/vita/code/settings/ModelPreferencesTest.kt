package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.ServerModel
import dev.mako.vita.protocol.ServerProvider
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelPreferencesTest {
    private val first = ServerModel("new", aliases = listOf("old"))
    private val provider = ServerProvider("work", "codex", models = listOf(first, ServerModel("x"), ServerModel("y"), ServerModel("z")))
    private val settings = json("""{
        "favorites":[{"provider":"work","model":"old"},{"provider":"work","model":"gone"},{"provider":"other","model":"z"}],
        "providerModelPreferences":{"work":{"hiddenModels":["x","own"],"modelOrder":["y","x","own","not-offered-now"]}},
        "providerInstances":{"work":{"driver":"codex","config":{"customModels":[{"slug":"own","name":"Special","capabilities":{"optionDescriptors":[{"id":"effort"}]}},"two"],"other":"kept"}}}
    }""")
    private val editable = ModelAccess(lists = true, favorites = true, custom = true)
    private val list = ProviderModels(provider, settings, editable)
    private fun ProviderModels.row(slug: String) = rows.single { it.model.slug == slug }

    @Test fun `show favorites first and keep unreported stars reachable for removal`() {
        assertEquals(listOf("new", "gone", "y", "own", "z", "two", "x"), list.rows.map { it.model.slug })
        assertTrue(list.row("new").favorite)
        assertFalse(list.row("own").hidden)
        assertTrue(list.row("gone").missing)
        assertEquals(json("""{"patch":{"setModelFavorites":[{"provider":"work","model":"new","favorite":false},{"provider":"work","model":"old","favorite":false}]}}"""), list.favorite(list.row("new")))
        assertNull(list.visibility(list.row("gone")))
        assertNull(list.visibility(list.row("own")))
        assertNull(list.move(list.row("x"), -1))
        assertEquals(listOf("new", "gone", "own", "y", "z", "two", "x", "not-offered-now"),
            list.move(list.row("own"), -1)!!["patch"].obj()!!["setProviderModelOrder"].obj()!!["modelOrder"].arr()!!.map { it.str() })
    }

    @Test fun `editing a custom name preserves its controls and removing it repairs order in the same request`() {
        val own = list.row("own")
        val edited = list.save("own", "Renamed", own)!!["providerInstanceMutation"].obj()!!["instance"].obj()!!["config"].obj()!!
        assertEquals(json("""{"customModels":[{"slug":"own","name":"Renamed","capabilities":{"optionDescriptors":[{"id":"effort"}]}},"two"],"other":"kept"}"""), edited)
        assertEquals(json("""{"patch":{"setProviderModelOrder":{"provider":"work","modelOrder":["y","x","not-offered-now"]}},
            "providerInstanceMutation":{"operation":"upsert","instanceId":"work","instance":{"driver":"codex","config":{"customModels":["two"],"other":"kept"}}}}"""), list.remove(own))
        assertNull(list.save("new", "Custom", null))
        assertNull(list.save("two", "Duplicate", null))
        assertNull(list.save("bad\nname", "", null))
        assertNull(list.save("x".repeat(257), "", null))
        assertNull(list.remove(list.row("x")))
    }

    @Test fun `an explicitly empty custom list wins over a provider report that predates removal`() {
        val cached = provider.copy(models = provider.models + ServerModel("removed", "Old", isCustom = true))
        val cleared = json("""{"providerInstances":{"work":{"driver":"codex","config":{"customModels":[]}}}}""")
        val fresh = ProviderModels(cached, cleared, editable)
        assertFalse(fresh.rows.any { it.model.slug == "removed" })
        assertTrue(fresh.canAdd("removed"))
        val earlier = ProviderModels(cached, json("{}"), editable)
        assertEquals("Old", earlier.row("removed").model.name)
    }

    @Test fun `policy or account changes invalidate a menu even when the visible names are the same`() {
        val locked = ProviderModels(provider, settings, ModelAccess(false, false, false))
        assertFalse(list.stillMatches(locked))
        assertFalse(list.stillMatches(ProviderModels(provider.copy(auth = ServerProvider.Auth(email = "new@example.org")), settings, editable)))
        assertTrue(list.stillMatches(ProviderModels(provider.copy(version = "new"), settings, editable)))
        assertNull(locked.visibility(locked.row("x")))
        assertNull(locked.favorite(locked.row("new")))
        assertNull(locked.resetOrder())
        assertNull(locked.move(locked.row("y"), 1))
        assertNull(locked.save("more", "", null))
        assertNull(locked.remove(locked.row("own")))
    }
}
