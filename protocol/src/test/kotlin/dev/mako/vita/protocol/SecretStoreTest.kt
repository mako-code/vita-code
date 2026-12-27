package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretStoreTest {
    private val source = SecretStore("studio", "1-work", "Work", "desk.example")
    private val vault = """{"kind":"one_password","label":"Work","config":{"account":"desk.example"}}"""
    private val flag = """"featureFlags":{"secretProviders":true}"""
    private fun config(options: String = "", providers: String = """"1-work":$vault"""): ServerConfig {
        val extra = if (options.isBlank()) "" else ",$options"
        val json = """{"settings":{"secretProviders":{$providers}}$extra}"""
        return ServerConfig.of(WireJson.parseToJsonElement(json).obj()!!)
    }

    @Test fun `each operation needs its own capability and enabled driver`() {
        for ((key, use) in listOf(
            "secretReferences" to SecretUse.Settings,
            "secretRequestReferences" to SecretUse.Request,
            "pastedSecretReferences" to SecretUse.Paste,
        )) {
            val available = config("""$flag,"$key":true""")
            assertEquals(listOf(source), available.secretStores("studio", use))
            for (other in SecretUse.entries - use) assertTrue(available.secretStores("studio", other).isEmpty())
            assertTrue(config(""""$key":true""").secretStores("studio", use).isEmpty())
            assertTrue(config("""$flag,"$key":false""").secretStores("studio", use, oldPaste = true).isEmpty())
            val disabled = config(""""featureFlags":{"secretProviders":false},"$key":true""")
            assertTrue(disabled.secretStores("studio", use, oldPaste = true).isEmpty())
        }
    }

    @Test fun `only a legacy paste may use the old descriptor and a label alone`() {
        val past = config(providers = """"one":{"label":"Work"}""")
        assertTrue(past.secretStores("studio", SecretUse.Paste).isEmpty())
        assertEquals("one", past.secretStores("studio", SecretUse.Paste, oldPaste = true).single().id)
        assertTrue(past.secretStores("studio", SecretUse.Request, oldPaste = true).isEmpty())
        assertTrue(past.secretStores("studio", SecretUse.Settings, oldPaste = true).isEmpty())
        assertTrue(config(flag).secretStores("studio", SecretUse.Paste, oldPaste = true).isEmpty())
    }

    @Test fun `unknown providers and incomplete accounts never become choices`() {
        val choices = config("""$flag,"secretReferences":true""", """
            "1-work":$vault, "other":{"kind":"remote","label":"Other","config":{"account":"server"}},
            "no-label":{"kind":"one_password","label":" ","config":{"account":"name"}},
            "-leading":$vault, "${"a".repeat(65)}":$vault,
            "spaces":${vault.replace("desk.example", "a b")}, "missing":{"kind":"one_password","label":"Team"},
            "dash":${vault.replace("desk.example", "-c")}, "long":${vault.replace("desk.example", "a".repeat(254))}
        """)
        assertEquals(listOf(source), choices.secretStores("studio"))
        assertNotEquals(source, choices.secretStores("laptop").single())
        assertNotEquals(source, source.copy(account = "personal"))
        assertEquals("SecretStore", source.toString())
    }

    @Test fun `only single-line paths matching the configured driver can be encoded`() {
        for (path in listOf("op://a/b/c", "op://Work/Agent deployment/section/pass_code?attribute=otp", "op://a/b/" + "a".repeat(1015))) {
            assertTrue(source.accepts(path))
            assertEquals("1-work", source.reference(path)["provider"].str())
            assertEquals(path, source.reference("  $path ")["reference"].str())
        }
        for (bad in listOf("", "not a path", "op://a/b", "op://a//c", "op://a/b/c/d/e", "op://a/b /c",
            "op://a/ b/c", "op://a/b/c/", "op://a/a\nb/c", "op://a/b\tb/c", "op://a/b/{{path}}",
            "op://a/b/c?attribute=", "op://a/b/c?x=1&y=2", "op://a/b/" + "a".repeat(1016))) {
            assertFalse(source.accepts(bad))
            assertThrows(IllegalArgumentException::class.java) { source.reference(bad) }
        }
    }
}
