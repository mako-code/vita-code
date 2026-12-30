package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.SoftKeyStore
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.ServerConfig
import java.io.IOException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Updating T3 Code on all computers: which can take it, the question before it, and what comes of each. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ServerUpdatesTest {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val one = StandInMac(id = "one", label = "Studio Mac").apply { config = sent() }
    private val two = StandInMac(id = "two", label = "Tower Mac").apply { config = sent() }

    @Before fun begin() = SoftKeyStore.install()

    @After fun end() {
        scope.cancel()
        one.close()
        two.close()
    }

    private fun sent(version: String = "1.0.0", can: String = """{"serverSelfUpdate":"boot-service"}""", more: String = "") =
        json("""{"settings":{},"providers":[],"environment":{"serverVersion":"$version","capabilities":$can}$more}""")

    private fun StandInMac.updates(version: String = "1.1.0") {
        answers["server.updateServer"] = { json("""{"targetVersion":"$version","method":"boot-service"}""") }
        answers["subscribeServerLifecycle"] = { json("""{"type":"ready","payload":{"environment":{"serverVersion":"$version"}}}""") }
    }

    private fun Graph.both(): Pair<EnvironmentConnection, EnvironmentConnection> = follows(one, "Studio Mac") to follows(two, "Tower Mac", append = true)
    private fun Graph.bulk() = ServerUpdates.of(this).apply { find = { version -> "1.1.0".takeIf { compareVersions(it, version) > 0 } } }

    private fun offer(bulk: ServerUpdates): BulkUpdate.Offer {
        bulk.look()
        until("an offer") { bulk.state.value is BulkUpdate.Offer }
        return bulk.state.value as BulkUpdate.Offer
    }

    private fun result(bulk: ServerUpdates): BulkUpdate.Run {
        until("all have ended") { (bulk.state.value as? BulkUpdate.Run)?.over == true }
        return bulk.state.value as BulkUpdate.Run
    }

    private fun blocked(trouble: LinkTrouble) = Link.Blocked(LinkProblem({ "No" }, LinkPart.Machine, trouble))

    @Test fun `only computers that can take the update are planned, each on its own channel`() {
        val host = Graph(RuntimeEnvironment.getApplication(), scope).follows(one)
        val all = Scope.entries.mapTo(HashSet()) { it.wire }
        fun machine(label: String, sent: kotlinx.serialization.json.JsonObject = sent(), link: Link = Link.Online, granted: Set<String>? = all) =
            Machine(host, link, ServerConfig.of(sent), granted, emptyMap(), label)
        fun managed(updates: String) = ""","managedPolicy":{"organization":"Acme","lockedSettings":[],"limits":{"updates":$updates}}"""
        val nightly = "1.2.0-nightly.20261201.1"
        val newer = "1.2.0-nightly.20261202.1"
        val desktop = """{"serverSelfUpdate":"desktop-managed","desktopAppUpdate":true}"""
        val asked = ArrayList<String>()
        val found = runBlocking {
            findServerUpdates(
                listOf(
                    machine("stable"), machine("nightly", sent(nightly)), machine("current", sent("1.1.0")),
                    machine("off", link = Link.Off), machine("away", link = Link.Connecting), machine("old", link = blocked(LinkTrouble.MachineOutdated)),
                    machine("viewer", granted = all - Scope.EnvironmentMaintain.wire), machine("unsure", granted = null),
                    machine("manual", sent(can = "{}")), machine("unknown way", sent(can = """{"serverSelfUpdate":"later"}""")),
                    machine("old desktop", sent(can = """{"serverSelfUpdate":"desktop-managed"}""")), machine("desktop", sent(can = desktop)),
                    machine("managed", sent(more = managed("""{"mode":"off"}"""))),
                    machine("stable only", sent(nightly, more = managed("""{"mode":"auto","allowNightly":false}"""))),
                    machine("desktop by policy", sent(nightly, desktop, managed("""{"mode":"auto","allowNightly":false}"""))),
                    machine("refused", sent(more = ""","refusedUpdates":[{"targetVersion":"1.1.0","reason":"It did not start"}]""")),
                    machine("no answer", sent("0.9.0")),
                ),
                busy = { false },
            ) { version ->
                synchronized(asked) { asked += version }
                when (version) { "1.0.0" -> "1.1.0"; nightly -> newer; "0.9.0" -> throw IOException("no"); else -> null }
            }
        }
        assertEquals(listOf("stable" to "1.1.0", "nightly" to newer, "desktop" to "1.1.0", "desktop by policy" to newer), found.plan.map { it.label to it.target })
        assertEquals(
            mapOf(
                "away" to UpdateSkip(UpdateSkip.Why.Away), "old" to UpdateSkip(UpdateSkip.Why.TooOld),
                "viewer" to UpdateSkip(UpdateSkip.Why.NotAllowed), "unsure" to UpdateSkip(UpdateSkip.Why.Unsure),
                "manual" to UpdateSkip(UpdateSkip.Why.ByHand), "unknown way" to UpdateSkip(UpdateSkip.Why.ByHand),
                "old desktop" to UpdateSkip(UpdateSkip.Why.ByDesktop), "managed" to UpdateSkip(UpdateSkip.Why.Managed, "Acme"),
                "stable only" to UpdateSkip(UpdateSkip.Why.StableOnly, "Acme"), "refused" to UpdateSkip(UpdateSkip.Why.Refused, "It did not start"),
                "no answer" to UpdateSkip(UpdateSkip.Why.NotFound),
            ),
            found.issues.associate { it.label to it.skip },
        )
        assertEquals("each version is looked up once", asked.distinct(), asked)
    }

    @Test fun `each computer discloses its own file protection in a mixed cleanup confirmation`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val (first, second) = graph.both()
        fun machine(connection: EnvironmentConnection, supported: Boolean) = Machine(
            connection, Link.Online, ServerConfig.of(sent(can = """{"storageCleanup":true,"storageCleanupRun":$supported}""")), null, emptyMap(),
        )
        val state = ScopeState(listOf(machine(first, true), machine(second, false)))
        assertFalse(state.offers(CleanupRule.Keep))
        val rules = CleanupRules(false, true, false, null, null, "tracked-changes")
        fun warning(rule: CleanupRules) = consequences(graph.context.resources, state, listOf(rule, rule), 0)
        val words = warning(rules)
        assertTrue(words, words.substringBefore("Tower Mac").contains("Deletes untracked and ignored files"))
        assertTrue(words, words.contains("Tower Mac") && !words.substringAfter("Tower Mac").contains("Keep if it has"))
        assertTrue(warning(rules.copy(keep = "future-rule")).contains("can’t tell which files"))
    }

    @Test fun `a removed computer or a new protocol ends the restart wait for everyone`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val (first, second) = graph.both()
        for (mac in listOf(one, two)) {
            mac.updates()
            mac.answers["subscribeServerLifecycle"] = { json("""{"type":"starting"}""") }
        }
        val bulk = graph.bulk()
        bulk.start(offer(bulk))
        until("both waiting for new versions") { listOf(first, second).all { MachineUpdates.of(graph).states.value[it.id] == UpdateState.Restarting } }
        second.set("_link", blocked(LinkTrouble.AppOutdated))
        runBlocking { graph.environments.remove(first.id) }
        val run = result(bulk)
        assertEquals(2, run.failed)
        assertEquals(UpdateEnd.Failed("Update this app."), run.ends["two"])
        assertFalse(MachineUpdates.of(graph).states.value.getValue(first.id).running)
    }

    @Test fun `one that fails does not stop the others`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        graph.both()
        one.updates()
        two.answers["server.updateServer"] = { throw Refusal("ServerSelfUpdateError", "The disk is full") }
        val bulk = graph.bulk()
        val offer = offer(bulk)
        assertTrue("looking sends nothing", one.asked("server.updateServer").isEmpty() && two.asked("server.updateServer").isEmpty())
        assertTrue(bulk.start(offer))
        assertFalse("one answer starts it once", bulk.start(offer))
        val run = result(bulk)
        assertEquals(UpdateEnd.Updated("1.1.0"), run.ends["one"])
        assertTrue("${run.ends}", (run.ends["two"] as UpdateEnd.Failed).message.orEmpty().contains("The disk is full"))
        assertEquals(1 to 1, run.updated to run.failed)
        for (mac in listOf(one, two)) assertEquals(listOf(json("""{"targetVersion":"1.1.0"}""")), mac.asked("server.updateServer"))
    }

    @Test fun `whatever changed while the question stood there is respected`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val (first, second) = graph.both()
        val bulk = graph.bulk()
        val offer = offer(bulk)
        assertEquals(2, offer.plan.size)
        one.config = sent("1.1.0")
        until("the new version is known") { first.config.value?.serverVersion == "1.1.0" }
        second.set("_scopes", second.scopes.value.orEmpty() - Scope.EnvironmentMaintain.wire)
        bulk.start(offer)
        assertEquals(mapOf("one" to UpdateEnd.Already, "two" to UpdateEnd.Skipped(UpdateSkip(UpdateSkip.Why.NotAllowed))), result(bulk).ends)
        assertTrue(one.asked("server.updateServer").isEmpty() && two.asked("server.updateServer").isEmpty())
    }

    @Test fun `a computer that is updating already is not asked twice`() {
        val graph = Graph(RuntimeEnvironment.getApplication(), scope)
        val (first) = graph.both()
        val hold = CountDownLatch(1)
        one.updates()
        val answer = one.answers.getValue("server.updateServer")
        one.answers["server.updateServer"] = { hold.await(10, TimeUnit.SECONDS); answer(it) }
        val single = MachineUpdates.of(graph)
        try {
            assertTrue(single.start(first, "1.1.0", outdated = false))
            assertFalse(single.start(first, "1.1.0", outdated = false))
            assertEquals(listOf("one" to UpdateSkip(UpdateSkip.Why.Busy)), offer(graph.bulk()).issues.map { it.id to it.skip })
        } finally {
            hold.countDown()
        }
        until("it has ended") { single.states.value["one"]?.running == false }
        assertEquals(1, one.asked("server.updateServer").size)
    }

    @Test fun `nothing is sent before the question is answered, and the result names what failed`() {
        one.updates()
        two.answers["server.updateServer"] = { throw Refusal("ServerSelfUpdateError", "The disk is full") }
        one.config = sent(can = """{"serverSelfUpdate":"desktop-managed","desktopAppUpdate":true}""")
        val page = StrandPage(prepare = { both(); bulk() }) { ComputersPage(null) }
        fun sent() = one.asked("server.updateServer").size + two.asked("server.updateServer").size
        try {
            page.ready()
            page.press("Update T3 Code on all computers")
            page.await("the offer") { page.says("Update 2 computers") }
            page.press("Update 2 computers")
            page.await("the question") { page.says("Update T3 Code on 2 computers?") }
            assertTrue("${page.spoken()}", page.says("Studio Mac and Tower Mac"))
            assertTrue("${page.spoken()}", page.says("The desktop app closes and reopens on Studio Mac."))
            assertEquals(0, sent())
            // The question, not the sheet.
            page.nodes().first { node -> node.isButton("Cancel") }.click()
            page.turn(40)
            assertFalse(page.says("Update T3 Code on 2 computers?"))
            assertEquals(0, sent())
            page.press("Update 2 computers")
            page.await("the question again") { page.says("Update T3 Code on 2 computers?") }
            page.press("Update")
            page.await("the result") { page.says("1 computer was updated.") }
            assertTrue("${page.spoken()}", page.says("1 computer wasn’t updated.") && page.says("The disk is full"))
            assertEquals(2, sent())
        } finally {
            page.end()
        }
    }

    private fun SemanticsNode.isButton(name: String) =
        config.getOrNull(SemanticsActions.OnClick) != null &&
            config.getOrNull(SemanticsProperties.Text).orEmpty().any { it.text == name }

    private fun SemanticsNode.click() = config[SemanticsActions.OnClick].action!!()

    @Test fun `without the right to update anything there is no way to it`() {
        for (mac in listOf(one, two)) mac.scopes = mac.scopes - Scope.EnvironmentMaintain.wire
        val page = StrandPage(prepare = { both(); bulk() }) { ComputersPage(null) }
        try {
            page.ready()
            assertTrue("${page.spoken()}", page.says("Studio Mac"))
            assertFalse(page.says("Update T3 Code on all computers"))
        } finally {
            page.end()
        }
    }
}
