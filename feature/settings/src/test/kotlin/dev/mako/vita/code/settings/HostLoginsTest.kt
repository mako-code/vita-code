package dev.mako.vita.code.settings

import dev.mako.vita.code.data.attempt
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.RepositoryIdentity
import dev.mako.vita.protocol.obj
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which account a code host uses, and what is saved when somebody chooses another. */
class HostLoginsTest {
    private val none = json("{}")
    private val two = json("""{"accounts":[
        {"host":"github.com","account":"sam","active":true,"authenticated":true},
        {"host":"github.com","account":"sam-work","active":false,"authenticated":true}]}""")

    private fun project(owner: String, name: String, host: String = "github.com", provider: String = "github") =
        RepositoryIdentity("$host/${owner.lowercase()}/${name.lowercase()}", provider = provider, owner = owner, name = name)

    private fun choices(hosts: String = "{}", auth: JsonObject? = two, overrides: Boolean = true, vararg projects: RepositoryIdentity?) =
        hostChoices("github", overrides, json(hosts), auth, projects.toList())

    @Test fun `a chosen account keeps other hosts, and a host without any choice is left out`() {
        val other = json("""{"ghe.acme.test":{"enabled":false}}""")
        val pinned = nextHosts(other, "github.com") { it.withAccount("work") }
        assertEquals(json("""{"ghe.acme.test":{"enabled":false},"github.com":{"account":"work","enabled":true}}"""), pinned)
        val off = nextHosts(pinned, "github.com") { it.withEnabled(false) }
        assertEquals(json("""{"account":"work","enabled":false}"""), off["github.com"])
        assertEquals(other, nextHosts(off, "github.com") { it.withEnabled(true).withAccount(null) })
    }

    @Test fun `a disabled host can be turned back on after its last sign-out`() {
        val disabled = choices("""{"github.com":{"enabled":false}}""", auth = json("""{"accounts":[]}""")).single()
        assertFalse(disabled.enabled)
        assertEquals("github.com", disabled.login.host)
    }

    @Test fun `rules are saved in lower case, outlive other changes and go one by one`() {
        val ruled = nextHosts(none, "github.com") { it.withRule(RuleKind.Owner, "Acme", "work").withRule(RuleKind.Repository, "Acme/Handbook", "docs") }
        val pinned = nextHosts(ruled, "github.com") { it.withAccount("personal") }
        assertEquals(json("""{"github.com":{"owners":{"acme":"work"},"repositories":{"acme/handbook":"docs"},"account":"personal","enabled":true}}"""), pinned)
        val left = nextHosts(pinned, "github.com") { it.withRule(RuleKind.Owner, "acme", null) }
        assertEquals(json("""{"repositories":{"acme/handbook":"docs"},"account":"personal","enabled":true}"""), left["github.com"])
        assertEquals(none, nextHosts(left, "github.com") { it.withRule(RuleKind.Repository, "ACME/handbook", null).withAccount(null) })
    }

    @Test fun `what a newer server keeps for a host is not lost`() {
        val hosts = json("""{"github.com":{"enabled":true,"later":{"a":1}}}""")
        assertEquals(hosts, nextHosts(nextHosts(hosts, "github.com") { it.withAccount("work") }, "github.com") { it.withAccount(null) })
    }

    @Test fun `accounts are sorted into usable, broken and those of a variable`() {
        val login = loginHosts(json("""{"accounts":[
            {"host":"github.com","account":"env","active":true,"authenticated":true,"environmentVariable":"GH_TOKEN"},
            {"host":"github.com","account":"old","active":false,"authenticated":false,"error":"Token expired"},
            {"host":"github.com","account":"sam","active":false,"authenticated":true}]}""")).single()
        assertEquals("GH_TOKEN", login.variable)
        assertEquals(listOf("sam"), login.usable)
        assertEquals("without an active one, the first that works", "sam", login.active)
        assertEquals(listOf("old" to "Token expired"), login.broken.map { it.account to it.error })
    }

    @Test fun `an older server has no accounts to choose from`() {
        assertTrue(choices(auth = json("""{"status":"authenticated","account":"sam"}""")).isEmpty())
        assertTrue(choices(auth = null).isEmpty())
    }

    @Test fun `an account that is signed out gives way to the active one`() {
        val choice = choices("""{"github.com":{"account":"gone"}}""").single()
        assertTrue(choice.stale)
        assertNull(choice.pinned)
        assertTrue(choice.enabled)
        assertEquals("sam-work", choices("""{"github.com":{"account":"sam-work"}}""").single().pinned)
    }

    @Test fun `a host nobody is signed in to stays while it has rules`() {
        val hosts = """{"github.com":{"owners":{"acme":"sam"}},"ghe.acme.test":{"repositories":{"acme/web":"work"}},"ghe.other.test":{"account":"pinned"}}"""
        val all = choices(hosts)
        assertEquals(listOf("github.com", "ghe.acme.test"), all.map { it.login.host })
        assertTrue(all.last().showsRules)
    }

    @Test fun `owners and repositories come from the projects of that host`() {
        val choice = choices(
            """{"github.com":{"owners":{"acme":"sam-work"}}}""", projects = arrayOf(
                project("Acme", "Web"), project("acme", "web"), project("Sam", "Garden"), project("other", "x", host = "ghe.acme.test"), project("lab", "y", provider = "gitlab"), null,
            ),
        ).single()
        assertEquals(listOf(LoginRule(RuleKind.Owner, "Acme", "sam-work")), choice.rules)
        assertEquals(listOf(RuleKind.Owner to "Sam", RuleKind.Repository to "Acme/Web", RuleKind.Repository to "Sam/Garden"), choice.candidates)
    }

    @Test fun `overrides need a second account and a host that knows them`() {
        val one = json("""{"accounts":[{"host":"github.com","account":"sam","active":true,"authenticated":true}]}""")
        assertFalse(choices(auth = one).single().showsRules)
        assertFalse(choices(overrides = false).single().showsRules)
        assertTrue(choices().single().showsRules)
    }

    @Test fun `a new override shows the account already in use`() {
        val choice = choices("""{"github.com":{"owners":{"acme":"sam-work"}}}""").single()
        assertEquals("sam", choice.accountFor(RuleKind.Owner, "other"))
        assertEquals("its owner's rule counts", "sam-work", choice.accountFor(RuleKind.Repository, "Acme/Web"))
        assertEquals("sam-work", choices("""{"github.com":{"account":"sam-work"}}""").single().accountFor(RuleKind.Owner, "other"))
    }

    @Test fun `a change starts from what the computer has now and sends the hosts alone`() {
        val now = json("""{"settings":{"sourceControlHosts":{"github":{"tokens":{"github.com":{"redacted":true}},"hosts":{"GHE.acme.test":{"enabled":false}}}}}}""")
        val sent = ArrayList<JsonObject>()
        val call: suspend (String, JsonObject) -> JsonObject? = { method, input -> if (method == "server.getConfig") now else none.also { sent += input } }
        runBlocking {
            changeHost(call, "github", "github.com") { it.withAccount("work") }
            changeHost(call, "github", "github.com") { it.withAccount(null) }
        }
        assertEquals("nothing is sent when nothing changes", 1, sent.size)
        assertEquals(json("""{"sourceControlHosts":{"github":{"hosts":{"ghe.acme.test":{"enabled":false},"github.com":{"account":"work","enabled":true}}}}}"""), sent.single()["patch"].obj())
    }

    @Test fun `nothing is saved when the settings can't be read`() {
        val asked = ArrayList<String>()
        val result = runBlocking { attempt { changeHost({ method, _ -> asked += method; none }, "github", "github.com") { it.withAccount("work") } } }
        assertTrue(result.isFailure)
        assertEquals(listOf("server.getConfig"), asked)
    }
}
