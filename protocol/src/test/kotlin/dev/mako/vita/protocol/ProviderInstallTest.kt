package dev.mako.vita.protocol

import dev.mako.vita.protocol.ProgramChange.Kind
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ProviderInstallTest {
    private fun json(raw: String) = WireJson.parseToJsonElement(raw).obj()!!
    private val codex = ServerProvider("work", "codex", installed = false, setup = ServerProvider.Setup(true, null, canInstall = true))
    private val idle = ProviderInstall(ProviderInstall.Phase.Idle, null, 0, 0, "2", null, false, false, null)
    private val managed = json("""{"setupMode":"managed"}""")

    @Test fun `old hosts cannot install and a new host can advertise each capability separately`() {
        fun read(fields: String) = ServerConfig.of(json("""{"providers":[{"driver":"codex","instanceId":"work",$fields}]}""")).providers.single()
        val old = read(""""setup":{"canAuthenticate":true}""")
        assertTrue(old.programChanges(idle, null).isEmpty())
        assertNull(old.nativeSessions)
        val new = read(""""setup":{"canAuthenticate":false,"canInstall":true},"installed":false,"runtimePaths":{"homePath":"/home/test"},
            "nativeSessions":{"canList":true,"canResume":true,"canLoad":false},"configurableProviders":true""")
        assertTrue(new.hasRuntimePaths)
        assertTrue(new.configurableProviders)
        assertEquals(ServerProvider.NativeSessions(true, false, true, false), new.nativeSessions)
        assertEquals(Kind.Install, new.programChanges(idle, null).single().kind)
        assertTrue(new.programChanges(null, null).isEmpty())
        assertTrue(new.programChanges(idle, json("""{"binaryPath":"/custom"}""")).isEmpty())
        assertTrue(new.copy(enabled = false).programChanges(idle, null).isEmpty())
    }

    @Test fun `cancel identifies exactly the operation being shown and progress is bounded even for huge counts`() {
        val raw = json("""{"driver":"codex","operationId":"one","phase":"downloading","downloadedBytes":9223372036854775807,
            "totalBytes":7000000000000000000,"version":"2","canRemove":true,"source":"managed","executablePath":"/bin/codex"}""")
        assertNull(ProviderInstall.read("claudeAgent", raw))
        val now = checkNotNull(ProviderInstall.read("codex", raw))
        assertEquals(100, now.percent)
        assertEquals(33, now.copy(downloaded = 1, total = 3).percent)
        assertNull(now.copy(total = 0).percent)
        assertNull(now.copy(phase = ProviderInstall.Phase.Extracting).percent)
        val cancel = codex.programChanges(now, null).single()
        assertEquals("provider.install.cancel", cancel.method)
        assertEquals(json("""{"instanceId":"work","operationId":"one"}"""), cancel.input(codex))
        assertTrue(codex.programChanges(now.copy(operation = null), null).isEmpty())
        for (invalid in listOf(""""phase":"future"""", """"source":"unknown"""", """"source":true""", """"downloadedBytes":-1""")) {
            assertNull(ProviderInstall.read("codex", JsonObject(raw + json("{$invalid}"))))
        }
    }

    @Test fun `local commands are never offered for removal and managed Codex updates without changing the user installation`() {
        val found = codex.copy(installed = true)
        val state = idle.copy(installed = "1", removable = true)
        val actions = found.programChanges(state, managed)
        assertEquals(listOf(Kind.Replace, Kind.Remove), actions.map { it.kind })
        assertEquals(listOf("provider.install.start", "provider.install.remove"), actions.map { it.method })
        for (action in actions) assertEquals(json("""{"instanceId":"work"}"""), action.input(found))
        assertTrue(found.programChanges(state.copy(local = true), managed).isEmpty())
        assertTrue(found.programChanges(state.copy(removable = false), null).isEmpty())
        assertEquals(Kind.Retry, codex.programChanges(idle.copy(phase = ProviderInstall.Phase.Failed), null).single().kind)
    }

    @Test fun `a compatible recommendation wins over an unsafe latest version but cannot authorize a different install`() {
        val advice = ServerProvider.Compatibility("unsupported", "broken", "Use 3.1", "3.1")
        val version = ServerProvider.Newer("behind_latest", "4", true, true)
        val found = codex.copy(installed = true, version = "2", compatibility = advice, newer = version)
        val pin = found.programChanges(idle, managed).single()
        assertEquals("server.updateProvider", pin.method)
        assertEquals(json("""{"provider":"codex","instanceId":"work","targetVersion":"3.1"}"""), pin.input(found))
        assertNull(found.copy(newer = version.copy(canInstallVersion = false)).versionChange())
        assertNull(found.copy(compatibility = advice.copy(recommended = null)).versionChange())
        assertNull(found.copy(compatibility = advice.copy(message = null)).versionChange())
        assertNull(found.copy(update = ServerProvider.Update("queued", null)).versionChange())
        val latest = found.copy(compatibility = null)
        assertEquals(json("""{"provider":"codex","instanceId":"work"}"""), latest.versionChange()!!.input(latest))
    }

    @Test fun `bulk updates run once per driver and avoid conflicting commands, manual installs and active updates`() {
        val version = ServerProvider.Newer("behind_latest", "2", true, command = "upgrade")
        val work = codex.copy(installed = true, newer = version)
        val home = work.copy(instanceId = "codex")
        val other = work.copy(instanceId = "pi", driver = "pi")
        assertEquals(listOf(home, other), listOf(work, home, other).programUpdates())
        for (blocked in listOf(
            home.copy(newer = version.copy(canUpdate = false)),
            home.copy(newer = version.copy(latest = "3")),
            home.copy(newer = version.copy(command = null)),
            home.copy(update = ServerProvider.Update("running", "still going")),
        )) assertEquals(listOf(other), listOf(work, blocked, other).programUpdates())
        assertEquals(listOf(work), listOf(work, home.copy(enabled = false), other.copy(installed = false)).programUpdates())
        val update = work.versionChange()!!
        fun status(id: String) = update.updateStatus(WireJson.parseToJsonElement("""{"providers":[{"instanceId":"$id","updateState":{"status":"succeeded"}}]}"""), work)
        assertNull(status("codex"))
        assertEquals("succeeded", status("work"))
    }
}
