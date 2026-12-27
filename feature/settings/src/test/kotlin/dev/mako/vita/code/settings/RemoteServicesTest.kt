package dev.mako.vita.code.settings

import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.HelperModels
import dev.mako.vita.protocol.SecretStore
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RemoteServicesTest {
    private val source = ServiceKind.Quota
    private val proxy = ServiceKind.Hub
    private val api = ServiceKind.OpenAi
    private val url = "https://quota.example.test/path"
    private val original = json("""{"kind":"http","url":"$url","managementKey":"••••••","other":{"keep":true},"enabled":false}""")
    private val saved = RemoteService("office", source, original)
    private val edit = ServiceDraft(source, address = url, previous = saved)
    private val quota = ServiceGroup.Limits
    private val writing = ServiceGroup.Writing

    @Test fun `addresses must be web endpoints without user info or fragments, and only quota endpoints accept queries`() {
        for (invalid in listOf("ftp://site.test", "https://user:pass@site.test", "http://@site.test", "http://",
            "http://one two", "https://a.test/#x", "https://a.test:99999", "http:\\\\bad", "/path", "")) {
            assertTrue(ServiceDraft(source, address = invalid).problem() != null)
        }
        assertNull(ServiceDraft(source, address = "$url?view=team").problem())
        assertEquals(R.string.service_base, ServiceDraft(api, address = "$url?view=team").problem())
        assertTrue(ServiceDraft(api, address = "http://a.test:1234").cleartext)
        assertFalse(ServiceDraft(api, address = "http://[::1]:1234").cleartext)
        assertFalse(ServiceDraft(source, address = url).cleartext)
    }

    @Test fun `editing keeps disabled state and extensions and changing a URL cannot quietly reuse a saved key`() {
        assertEquals(original, edit.settings())
        assertEquals(original + ("label" to JsonPrimitive("New")), edit.copy(name = " New ").settings())
        val changed = edit.copy(address = "https://other.example.test")
        assertEquals(R.string.service_changed, changed.problem())
        assertTrue(runCatching { changed.settings() }.isFailure)
        assertEquals("", changed.copy(forget = true).settings()["managementKey"].str())
        assertEquals("new", changed.copy(key = " new ").settings()["managementKey"].str())
        assertTrue(edit.copy(key = "••••••").problem() != null)
        assertFalse("new key" in changed.copy(key = "new key").toString())
        val legacy = RemoteService("id", source, json("""{"url":"$url","managementKey":"not-redacted"}"""))
        assertTrue(edit.copy(previous = legacy).problem() != null)
        assertFalse("not-redacted" in legacy.toString())
    }

    @Test fun `a reference keeps its provider and path, and the same reference is refused after moving`() {
        val store = SecretStore("studio", "1Password", "Team", "office")
        val secret = json("""{"provider":"1Password","reference":"op://vault/item/key"}""")
        val item = RemoteService("hub", proxy, json("""{"kind":"cliproxy","url":"$url","managementKey":$secret}"""))
        val draft = ServiceDraft(proxy, address = url, previous = item)
        assertEquals(secret, draft.settings()["managementKey"])
        val legacy = json("""{"provider":"1Password","reference":"op://vault/key"}""")
        val old = RemoteService("hub", proxy, json("""{"kind":"cliproxy","url":"$url","managementKey":$legacy}"""))
        assertEquals(old.savedKey, draft.copy(previous = old).settings()["managementKey"])
        val moved = draft.copy(address = "$url/another", key = "op://vault/item/key", store = store)
        assertEquals(R.string.service_changed, moved.problem())
        assertEquals(json("""{"provider":"1Password","reference":"op://vault/item/next"}"""), moved.copy(key = "op://vault/item/next").settings()["managementKey"])
        assertEquals(R.string.settings_key_path, moved.copy(key = "another").problem())
        assertEquals(R.string.settings_key_invalid, moved.copy(store = store.copy(id = "x/y")).problem())
        assertEquals(R.string.settings_key_invalid, moved.copy(key = "ref\npath").problem())
        assertEquals(R.string.service_required, ServiceDraft(proxy, address = url).problem())
        assertEquals(R.string.service_required, draft.copy(forget = true).problem())
    }

    @Test fun `same URL is allowed for a different protocol and a new source cannot replace an existing ID`() {
        val settings = json("""{"usageLimitSources":{"office":$original,"f":{"kind":"future","url":"$url"}}}""")
        assertFalse(edit.duplicate(settings))
        assertTrue(ServiceDraft(source, address = url).duplicate(settings))
        assertFalse(ServiceDraft(proxy, address = url).duplicate(settings))
        assertEquals(listOf("office"), settings.services(quota).map { it.id })
        assertEquals("http-quota.example.test-3", source.newId(url, setOf("http-quota.example.test", "http-quota.example.test-2")))
        assertEquals("cliproxy-quota.example.test-4100", proxy.newId("https://quota.example.test:4100/test", emptySet()))
        assertEquals("text-quota-example-test-2", api.newId(url, setOf("text-quota-example-test")))
    }

    @Test fun `only text generators use the guarded edit, and only on a capable computer`() {
        val row = ServiceDraft(api, address = url, key = "typed").settings()
        assertEquals(json("""{"textGenerators":{"one":{"update":$row}}}"""), writing.patch("one", row, true, true))
        val regular = json("""{"textGenerators":{"one":$row}}""")
        assertEquals(regular, writing.patch("one", row, false, true))
        assertEquals(regular, writing.patch("one", row, true, false))
        assertEquals(json("""{"usageLimitSources":{"office":$original}}"""), quota.patch("office", original, true, true))
        assertEquals(json("""{"usageLimitSources":{"office":null}}"""), quota.patch("office", null, true, true))
    }

    @Test fun `turning off a text service takes it out of automatic cleanup`() {
        fun selected(on: Boolean) = HelperModels.textModel(ServerConfig.of(json("""{"settings":{
            "speechPostProcessingModelSelection":{"instanceId":"writer","model":"lab/edit"},
            "textGenerators":{"writer":{"kind":"openaiCompatible","enabled":$on,"baseUrl":"$url"}}
        }}""")))
        assertEquals("writer/lab/edit", selected(true)?.key)
        assertNull(selected(false))
    }
}
