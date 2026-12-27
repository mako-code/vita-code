package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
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
class ProgramSheetTest {
    private val computer = ToolMac()
    private val mac get() = computer.mac
    private lateinit var screen: ToolStage
    private val watch = "provider.install.subscribe"
    private val login = "provider.auth.subscribe"
    private val start = "provider.install.start"
    private val cancel = "provider.install.cancel"
    private val remove = "provider.install.remove"
    private val idle = json("""{"phase":"idle","driver":"codex","downloadedBytes":0,"totalBytes":200,"version":"2","canRemove":false}""")
    private val running = json("""{"phase":"downloading","driver":"codex","operationId":"first","downloadedBytes":50,"totalBytes":200,"canRemove":true}""")
    private fun config(name: String = "Work", installed: Boolean = false, extra: String = "") = json("""
        {"settings":{},"providers":[{"driver":"codex","instanceId":"work","displayName":"$name","installed":$installed,
          "auth":{"status":"unauthenticated"},"setup":{"canAuthenticate":true,"canInstall":true}$extra}]}
    """)

    private fun ToolStage.buttonInSheet(label: String) = nodes().count {
        it.config.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text == label &&
            it.config.getOrNull(androidx.compose.ui.semantics.SemanticsActions.OnClick) != null
    } > 1

    private fun ToolStage.reports(value: String) = nodes().any {
        it.config.getOrNull(SemanticsProperties.StateDescription)?.contains(value) == true
    }

    private fun open(font: Float = 1f): ToolStage {
        mac.streams += setOf(watch, login)
        mac.answers[login] = { json("""{"instanceId":"work","phase":"idle"}""") }
        return ToolStage("/${SettingsPages.Providers}", computer, font = font).also { screen = it }
    }

    @After fun close() {
        if (::screen.isInitialized) screen.end()
        computer.close()
    }

    @Test fun `install requires confirmation, reports progress, cancels the right operation and leaves the stream on dismissal`() {
        mac.config = config()
        mac.answers[watch] = { idle }
        mac.answers[start] = { mac.push(watch, running); running }
        mac.answers[cancel] = { mac.push(watch, idle); idle }
        with(open()) {
            until("program launcher") { row("Work") != null }
            assertTrue(heard(watch).isEmpty())
            touch("Work")
            until("offer") { buttonInSheet("Install") }
            touch("Install")
            until("names computer and warns about shell changes") { says("shell profile") && says("Studio Mac") }
            page.shot("program-confirm")
            assertTrue(heard(start).isEmpty())
            touch("Install")
            until("progress") { reports("25%") && row("Cancel installation") != null }
            assertEquals(json("""{"instanceId":"work"}"""), heard(start).single())
            assertNull(row("Remove downloaded copy"))
            page.shot("program-progress")
            touch("Cancel installation")
            until("finished") { buttonInSheet("Install") }
            assertEquals(json("""{"instanceId":"work","operationId":"first"}"""), heard(cancel).single())
            Nowhere.raised = null
            until("released subscription") { mac.followed(watch) == 0 }
        }
    }

    @Test fun `a different account or active sign-in invalidates pending changes without sending them`() {
        mac.config = config()
        mac.answers[watch] = { idle }
        with(open(font = 2f)) {
            until("program launcher") { row("Work") != null }
            touch("Work")
            until("install") { buttonInSheet("Install") }
            touch("Install")
            until("warning") { says("shell profile") }
            page.shot("program-large")
            mac.push(login, json("""{"instanceId":"work","phase":"waiting"}"""))
            until("busy") { !buttonInSheet("Install") && reports("Signing in") }
            mac.push(login, json("""{"instanceId":"work","phase":"idle"}"""))
            until("idle") { buttonInSheet("Install") }
            assertFalse(says("shell profile"))
            touch("Install")
            mac.config = config("Other")
            until("changed") { says("Other") && !says("shell profile") }
            assertTrue(heard(start).isEmpty())
        }
    }

    @Test fun `failed discovery can be retried without exposing details and only a managed copy can be removed`() {
        mac.config = config(installed = true)
        mac.answers[watch] = { throw Refusal("Error", "private diagnostic") }
        with(open()) {
            until("program launcher") { row("Work") != null }
            mac.streams.remove(watch)
            touch("Work")
            until("retry") { row("Try again") != null }
            assertFalse(says("private diagnostic"))
            assertNull(row("Remove downloaded copy"))
            mac.answers[watch] = { json("""{"phase":"idle","driver":"codex","downloadedBytes":0,"installedVersion":"1","source":"managed","canRemove":true}""") }
            mac.streams += watch
            mac.answers[remove] = { idle }
            touch("Try again")
            until("allowed") { row("Remove downloaded copy") != null }
            touch("Remove downloaded copy")
            assertTrue(heard(remove).isEmpty())
            until("confirmation") { says("thread history") }
            touch("Remove downloaded copy")
            until("sent") { heard(remove).isNotEmpty() }
            assertEquals("work", heard(remove).single()["instanceId"].str())
        }
    }

    @Test fun `the update takes the version recommended by the computer even when latest is broken`() {
        mac.config = config(installed = true, extra = ""","version":"1",
            "versionAdvisory":{"status":"behind_latest","latestVersion":"3","canUpdate":true,"canInstallVersion":true},
            "compatibilityAdvisory":{"status":"unsupported","latestVersionStatus":"broken","message":"Choose the supported version","recommendedVersion":"2"}""")
        mac.answers[watch] = { idle }
        mac.answers["server.updateProvider"] = { json("""{"providers":[]}""") }
        with(open()) {
            until("program launcher") { row("Work") != null }
            touch("Work")
            until("version") { row("Install 2") != null }
            touch("Install 2")
            assertTrue(heard("server.updateProvider").isEmpty())
            touch("Install 2")
            until("requested") { heard("server.updateProvider").isNotEmpty() }
            assertEquals(json("""{"instanceId":"work","provider":"codex","targetVersion":"2"}"""), heard("server.updateProvider").single())
        }
    }

    @Test fun `a read-only connection never subscribes to installation or authentication`() {
        mac.config = config()
        mac.scopes = mac.scopes - Scope.ProvidersManage.wire
        with(open()) {
            until("limited") { says("Limited access") }
            assertNull(row("Work"))
            assertTrue(heard(watch).isEmpty())
            assertTrue(heard(login).isEmpty())
        }
    }

    @Test fun `update all previews one installation per driver, skips busy accounts and reports partial failure`() {
        fun candidate(id: String, driver: String, authentication: Boolean = false) =
            """{"instanceId":"$id","driver":"$driver","displayName":"$id","setup":{"canAuthenticate":$authentication},"installed":true,
                "version":"1","versionAdvisory":{"status":"behind_latest","latestVersion":"2","canUpdate":true}}"""
        mac.config = json("""{"settings":{},"providers":[${candidate("other", "codex")},${candidate("codex", "codex")},
            ${candidate("busy", "pi", true)},${candidate("custom", "opencode")}]}""")
        val update = "server.updateProvider"
        mac.answers[update] = {
            val id = it["instanceId"].str()
            val status = if (id == "codex") "succeeded" else "failed"
            json("""{"providers":[{"instanceId":"$id","updateState":{"status":"$status"}}]}""")
        }
        with(open()) {
            mac.answers[login] = { json("""{"instanceId":"busy","phase":"waiting"}""") }
            until("aggregate") { row("Update all agents") != null }
            touch("Update all agents")
            until("preview") { says("Studio Mac") && row("Start updates") != null }
            assertTrue(heard(update).isEmpty())
            page.shot("agents-update-all")
            touch("Start updates")
            until("summary") { says("Updated") && says("Nothing changed") && says("The update failed") && row("Done") != null }
            assertEquals(listOf("codex", "custom"), heard(update).map { it["instanceId"].str() })
            assertNull(row("Start updates"))
        }
    }

    @Test fun `update all leaves a renamed installation alone`() {
        val upgrade = ""","versionAdvisory":{"status":"behind_latest","latestVersion":"2","canUpdate":true}"""
        mac.config = config(installed = true, extra = upgrade)
        mac.answers[watch] = { idle }
        with(open(font = 2f)) {
            until("aggregate") { row("Update all agents") != null }
            touch("Update all agents")
            until("preview") { row("Start updates") != null }
            mac.config = config("Other", installed = true, extra = upgrade)
            until("new label") { says("Other") }
            touch("Start updates")
            until("skipped") { says("account or its settings changed") && row("Done") != null }
            assertTrue(heard("server.updateProvider").isEmpty())
        }
    }
}
