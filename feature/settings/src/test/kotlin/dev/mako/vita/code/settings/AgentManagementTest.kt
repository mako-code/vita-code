package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w360dp-h800dp-360dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AgentManagementTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private var other: StandInMac? = null
    private lateinit var screen: ToolStage
    private val write = "server.updateSettings"
    private val add = "Add an agent"
    private val manage = "Manage agents"
    private val account = "Account name"
    private val initial = json("""{"settings":{},"providers":[]}""")
    private fun configured(name: String = "Work") = json("""
        {"settings":{"providerInstances":{"agent":{"driver":"pi","displayName":"$name","enabled":true,
          "environment":[{"name":"KEY","value":"","sensitive":true,"valueRedacted":true}],
          "config":{"launchArgs":"--editor","extra":3}}},"projectSettingsOverrides":{"p":{"other":5}}},
          "environment":{"capabilities":{"projectProviderInstanceOverrides":true}},
          "providers":[{"driver":"pi","instanceId":"agent","displayName":"$name","enabled":true}]}
    """)

    private fun open(font: Float = 1f, dark: Boolean = true): ToolStage {
        mac.answers[write] = { json("{}") }
        return ToolStage("/${SettingsPages.Providers}", computer, font = font, dark = dark, more = {
            other?.let { follows(it, "Laptop", append = true) }
        }).also { screen = it }
    }

    private fun ToolStage.begin() {
        until("work account") { row(manage) != null }
        touch(manage)
        until("account list") { row("Work") != null }
        touch("Work")
        until("account") { row("Details") != null }
        touch("Details")
        until("account actions") { row("Edit") != null }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        other?.close()
        computer.close()
    }

    @Test fun `a managed ChatGPT account can be created on two computers with a shared ID, retrying just the missing one`() {
        val laptop = StandInMac(id = "laptop", label = "Laptop")
        other = laptop
        mac.config = initial
        laptop.config = initial
        laptop.answers[write] = { throw Refusal("Error", "private diagnostic") }
        with(open()) {
            until("aggregate") { row(add) != null }
            touch(add)
            until("ChatGPT") { row("ChatGPT") != null }
            page.shot("agents-choices")
            touch("ChatGPT")
            until("second host") { field(account) != null && row("Studio Mac") != null && row("Laptop") != null }
            type(account, "Personal")
            val missing = if (state("Studio Mac") == "Off") "Studio Mac" else "Laptop"
            touch(missing)
            page.shot("agents-two-hosts")
            touch("Add")
            until("partial success") { says("Couldn’t save on Laptop") && says("Saved on Studio Mac") }
            assertFalse(says("private diagnostic"))
            assertEquals(1, heard(write).size)
            val sent = heard(write).single()["providerInstanceMutation"].obj()!!
            assertEquals("create", sent["operation"].str())
            assertTrue(sent["instanceId"].str()!!.startsWith("codex_"))
            assertEquals(json("""{"displayName":"ChatGPT - Personal","driver":"codex","enabled":true,"config":{"enabled":true,"setupMode":"managed"}}"""), sent["instance"])
            laptop.answers[write] = { json("{}") }
            touch("Try again")
            until("saved") { Nowhere.raised == null }
            assertEquals(1, heard(write).size)
            assertEquals(listOf(sent, sent), laptop.asked(write).map { it["providerInstanceMutation"] })
        }
    }

    @Test fun `local commands preserve distinct arguments and are not submitted until confirmed`() {
        mac.config = initial
        with(open(dark = false)) {
            until("add") { row(add) != null }
            touch(add)
            touch("Local ACP command")
            type(account, "Sky")
            type("Command", "/bin/sky")
            touch("Add an argument")
            type("Argument 1", "two words")
            touch("Add an argument")
            type("Argument 2", "remove me")
            touch("Add an argument")
            type("Argument 3", "next\nline")
            touch("Remove argument 2")
            touch("Add an argument")
            page.shot("agents-local")
            touch("Add")
            until("warning") { says("with your permissions") }
            assertTrue(heard(write).isEmpty())
            touch("Add")
            until("saved") { Nowhere.raised == null }
            val config = heard(write).single()["providerInstanceMutation"].obj()!!["instance"].obj()!!["config"].obj()!!
            assertEquals(listOf("two words", "next\nline", ""), config["commandArgs"].arr()!!.map { it.str() })
            assertEquals("local", config["source"].str())
            assertEquals("/bin/sky", config["commandPath"].str())
        }
    }

    @Test fun `editing a name with large text retains command settings and stored secrets`() {
        mac.config = configured()
        with(open(font = 2f)) {
            begin()
            touch("Edit")
            until("form") { field(account) != null }
            type(account, "Other")
            touch("Save")
            until("warning") { says("with your permissions") }
            touch("Save")
            until("saved") { Nowhere.raised == null }
            val change = heard(write).single()["providerInstanceMutation"].obj()!!
            assertEquals("upsert", change["operation"].str())
            val before = configured()["settings"].obj()!!["providerInstances"].obj()!!["agent"].obj()!!
            val after = change["instance"].obj()!!
            assertEquals(before - "displayName", after - "displayName")
            assertEquals("Other", after["displayName"].str())
        }
    }

    @Test fun `project scope changes one setting while preserving the other project fields`() {
        mac.config = configured()
        with(open()) {
            begin()
            touch("Projects")
            until("project") { row("Shop") != null }
            touch("Shop")
            until("choices") { says("Automatic") && row("Off") != null }
            touch("Off")
            until("patched") { heard(write).isNotEmpty() }
            assertEquals(json("""{"patch":{"projectSettingsOverrides":{"p":{"other":5,"providerInstances":{"agent":{"enabled":false}}}}}}"""), heard(write).single())
        }
    }

    @Test fun `an obsolete form cannot disable the next account`() {
        mac.config = configured()
        with(open()) {
            begin()
            touch("Remove agent")
            until("ask about Work") { says("Remove Work?") }
            mac.config = configured("Other account")
            until("stale confirmation closed") { !says("Remove Work?") && says("Other account") }
            assertTrue(heard(write).isEmpty())
            touch("Active")
            until("disabled") { heard(write).isNotEmpty() }
            assertFalse(heard(write).single()["providerInstanceMutation"].obj()!!["instance"].obj()!!["enabled"].bool()!!)
        }
    }

    @Test fun `a computer without write privileges has no configuration shortcuts`() {
        mac.config = configured()
        mac.scopes = mac.scopes - Scope.SettingsWrite.wire
        with(open()) {
            until("account") { says("Work") }
            assertNull(row(add))
            assertNull(row(manage))
            assertTrue(heard(write).isEmpty())
        }
    }

    private val sourceCheck = "server.checkSecretSource"
    private val path = "op://Work/Agent/field"
    private val reference = """{"provider":"team","reference":"$path"}"""

    private fun withStore(saved: Boolean = false) = json("""
        {"featureFlags":{"secretProviders":true},"secretReferences":true,
         "settings":{"secretProviders":{"team":{"kind":"one_password","label":"Team vault","config":{"account":"office"}}},
            "providerInstances":{"agent":{"driver":"pi","displayName":"Work","enabled":true,
              "environment":[{"name":"KEY","value":${if (saved) reference else "\"\""},"sensitive":true}]}}},
         "providers":[{"driver":"pi","instanceId":"agent","displayName":"Work","enabled":true}]}
    """)

    private fun ToolStage.editKey() {
        begin()
        touch("Edit")
        until("form") { row("Advanced options") != null }
        touch("Advanced options")
        until("environment variable") { row("KEY") != null }
        touch("KEY")
    }

    @Test fun `a reference is checked explicitly and never sent as a literal key`() {
        mac.config = withStore()
        mac.answers[sourceCheck] = { json("""{"_tag":"Resolved"}""") }
        with(open()) {
            editKey()
            until("the managers on this computer") { row("Team vault") != null }
            touch("Team vault")
            until("reference input") { field("Reference to the Team vault key") != null }
            type("Reference to the Team vault key", "not a reference")
            touch("Save")
            until("bad path") { says("op://vault/item/field") }
            assertTrue(heard(write).isEmpty() && heard(sourceCheck).isEmpty())
            type("Reference to the Team vault key", path)
            until("explicit lookup") { row("Check reference") != null }
            assertTrue(heard(sourceCheck).isEmpty())
            touch("Check reference")
            until("verified") { says("Reference found") }
            if (System.getenv("VITA_PICTURES") != null) {
                val scroll = generateSequence(row("Check reference")) { it.parent }.firstNotNullOf { it.config.getOrNull(SemanticsActions.ScrollBy)?.action }
                assertTrue(scroll(0f, 600f))
                page.turn(25)
                page.shot("agent-checked")
            }
            assertEquals(json("""{"source":$reference}"""), heard(sourceCheck).single())
            touch("Save")
            until("warning") { says("with your permissions") }
            touch("Save")
            until("saved") { heard(write).isNotEmpty() }
            val instance = heard(write).single()["providerInstanceMutation"].obj()!!["instance"].obj()!!
            assertEquals(json("""{"name":"KEY","value":$reference,"sensitive":true}"""), instance["environment"].arr()!!.single())
        }
    }

    @Test fun `checking a saved reference never echoes private diagnostics or changes the stored key`() {
        mac.config = withStore(saved = true)
        mac.answers[sourceCheck] = { json("""{"_tag":"Failed","detail":"private diagnostic"}""") }
        with(open()) {
            editKey()
            until("check the saved reference") { row("Check reference") != null }
            assertTrue(heard(sourceCheck).isEmpty())
            touch("Check reference")
            until("failed check") { says("Couldn’t read this reference") }
            assertFalse(says("private diagnostic") || says(path))
            assertTrue(heard(write).isEmpty())
            mac.answers[sourceCheck] = { json("""{"_tag":"Resolved"}""") }
            touch("Check reference")
            until("new result") { says("Reference found") && !says("Couldn’t read this reference") }
            type(account, "Renamed")
            touch("Save")
            until("confirm") { says("with your permissions") }
            touch("Save")
            until("saved") { heard(write).isNotEmpty() }
            val instance = heard(write).single()["providerInstanceMutation"].obj()!!["instance"].obj()!!
            assertEquals(json(reference), instance["environment"].arr()!!.single().obj()!!["value"])
        }
    }
}
