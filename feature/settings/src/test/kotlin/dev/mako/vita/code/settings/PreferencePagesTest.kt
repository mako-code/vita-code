package dev.mako.vita.code.settings

import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Intent
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import dev.mako.vita.code.connect.AlertChannel
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.connect.PushOffer
import dev.mako.vita.code.connect.PushDelivery
import dev.mako.vita.code.connect.RelayNow
import dev.mako.vita.code.connect.RelayTrouble
import dev.mako.vita.code.data.PictureFiles
import dev.mako.vita.code.data.ShellCache
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.WaveChoice
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.serialization.json.JsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pages that say what is so before anything is changed: alerts, the relay, the wave, experiments, storage and updates. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "en-rUS-w411dp-h2600dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class PreferencePagesTest {
    private val app = RuntimeEnvironment.getApplication()
    private val manager get() = app.getSystemService(NotificationManager::class.java)
    private val relay = RelayNow("https://relay.example.com")

    // Most page fixtures deliberately disable networking. These two pages need an enabled
    // computer as well as a connection, so publish that record on the simulated line.
    private fun dev.mako.vita.code.data.Graph.alertComputer() {
        settledMac()
        environments.connections.value!!.single().run { set("_record", saved.copy(enabled = true)) }
    }

    @Test fun `the first thing in the way of alerts is the one that is told`() {
        val waiting = Delivery(alerts = true, allowed = true, push = true, relay = relay, offered = true)
        assertEquals(Reach.Waiting, waiting.reach)
        assertEquals(Reach.NoComputer, waiting.copy(computers = 0).reach)
        assertEquals(Reach.Restart, waiting.copy(delivery = PushDelivery.Restart).reach)
        assertEquals(Reach.Failed, waiting.copy(delivery = PushDelivery.Failed).reach)
        assertEquals(Reach.Away, waiting.copy(delivery = PushDelivery.Away).reach)
        assertEquals(Reach.NoComputer, waiting.copy(delivery = PushDelivery.NoComputer).reach)
        assertEquals(Reach.Partly, waiting.copy(delivery = PushDelivery.Partial).reach)
        val all = waiting.copy(delivery = PushDelivery.Ready)
        assertEquals(Reach.Pushed, all.reach)
        assertEquals(Reach.Off, all.copy(alerts = false, allowed = false).reach)
        assertEquals(Reach.Blocked, all.copy(allowed = false).reach)
        assertEquals("nobody needs a relay", Reach.Connected, all.copy(relay = null).reach)
        assertEquals(Reach.Connected, all.copy(push = false).reach)
        val restricted = all.copy(push = false, restricted = true)
        assertEquals(Reach.Restricted, restricted.reach)
        assertEquals(Reach.NoComputer, restricted.copy(computers = 0).reach)
        assertEquals(Reach.Off, restricted.copy(alerts = false).reach)
        assertEquals(Reach.Blocked, restricted.copy(allowed = false).reach)
        assertEquals(Reach.Pushed, all.copy(restricted = true).reach)
        assertEquals(Reach.Failed, all.copy(restricted = true, delivery = PushDelivery.Failed).reach)
        assertEquals(Reach.Trouble, all.copy(restricted = true, offered = false).reach)
        assertEquals(Reach.Trouble, all.copy(relay = relay.copy(trouble = RelayTrouble.TooOld)).reach)
        assertEquals(Reach.Partly, all.copy(without = listOf("Laptop")).reach)
    }

    @Test fun `the first hop that fails is found on the way from the computers to the phone`() {
        val waiting = Delivery(alerts = true, allowed = true, push = true, relay = relay, offered = true)
        assertEquals(Broken.Waiting, waiting.broken)
        assertEquals(Broken.Restart, waiting.copy(delivery = PushDelivery.Restart).broken)
        assertEquals(Broken.Failed, waiting.copy(delivery = PushDelivery.Failed).broken)
        assertNull("an offline laptop will reconnect on its own", waiting.copy(delivery = PushDelivery.Away).broken)
        assertEquals(Broken.NoComputer, waiting.copy(delivery = PushDelivery.NoComputer).broken)
        assertEquals(Broken.Partial, waiting.copy(delivery = PushDelivery.Partial).broken)
        val all = waiting.copy(delivery = PushDelivery.Ready)
        assertNull(all.broken)
        assertEquals(Broken.NoComputer, all.copy(computers = 0, alerts = false).broken)
        assertEquals(Broken.Without, all.copy(without = listOf("Laptop"), relay = relay.copy(trouble = RelayTrouble.TooOld)).broken)
        assertEquals(Broken.Relay, all.copy(relay = relay.copy(trouble = RelayTrouble.TooOld), allowed = false).broken)
        assertEquals("Google is missing on the phone, not at the relay", Broken.NoGoogle, all.copy(relay = relay.copy(trouble = RelayTrouble.NoGoogle), offered = false).broken)
        assertEquals(Broken.Blocked, all.copy(allowed = false, alerts = false).broken)
        assertEquals(Broken.AlertsOff, all.copy(alerts = false).broken)
        assertEquals(Broken.PushOff, all.copy(push = false).broken)
    }

    @Test fun `a test notification is posted once, and never into a channel that is missing`() {
        assertFalse(sendTest(app, silent = false))
        manager.createNotificationChannel(NotificationChannel(AlertChannel, "Alerts", NotificationManager.IMPORTANCE_HIGH))
        val page = StrandPage(prepare = { alertComputer(); prefs[AlertPrefs.alerts] = true }) { Settings(SettingsPages.Notifications) }
        page.ready(); page.turn(30)
        assertTrue(page.says("Alerts arrive while this phone is connected"))
        page.press("Send a test notification"); page.turn(20)
        assertTrue(page.says("Sent. Look among your notifications."))
        assertEquals(1, shadowOf(manager).size())
        page.shot("delivery")
        val activity = shadowOf(page.root.context.getSystemService(ActivityManager::class.java))
        page.away { activity.setBackgroundRestricted(true) }
        assertTrue(page.says("Android restricts Vita Code in the background"))
        assertTrue(page.says("Open Android settings"))
        page.away { activity.setBackgroundRestricted(false) }
        assertTrue(page.says("Alerts arrive while this phone is connected"))
        assertFalse(page.says("Android restricts Vita Code in the background"))
        page.graph.environments.connections.value!!.single().run { set("_record", saved.copy(enabled = false)) }
        page.ready()
        assertTrue(page.says("Add or enable a computer"))
        page.end()
    }

    @Test fun `the relay page leads to what stops a push`() {
        val page = StrandPage(prepare = {
            alertComputer(); prefs[AlertPrefs.alerts] = false; prefs[AlertPrefs.push] = true
            PushOffer.of(this).run { relay.value = this@PreferencePagesTest.relay; available.value = true }
        }) { Settings(SettingsPages.Relay) }
        page.ready(); page.turn(30)
        assertTrue(page.says("From computer to phone") && page.says("Agent alerts are off."))
        page.press("Open Notifications")
        assertEquals(SettingsPages.Notifications, (Nowhere.opened.last() as Route.Settings).page)
        page.shot("relay-way")
        page.end()
    }

    @Test fun `the wave is seen in a chat, stands still on wish, and is reset only after a question`() {
        val page = StrandPage(prepare = { settledMac(); prefs[WavePrefs.waves] = WaveSettings(WaveChoice(WaveSet.Rose, height = 16), byDay = true); prefs[WavePrefs.rate] = 30 }) { Settings(SettingsPages.Wave) }
        page.ready(); page.turn(30)
        page.shot("wave-preview-home")
        page.press("Chat"); page.turn(30)
        page.shot("wave-preview-chat")
        page.press("Show reduced motion"); page.turn(30)
        assertTrue(page.spoken().any { it.startsWith("Show reduced motion") && it.endsWith("On") })
        // The end of the page is composed once it is near.
        page.nodes().first { it.config.contains(SemanticsActions.ScrollBy) }.config[SemanticsActions.ScrollBy].action!!(0f, 20_000f)
        page.turn(60)
        page.press("Reset the wave"); page.turn(30)
        assertEquals(30, page.graph.prefs[WavePrefs.rate])
        page.press("Reset"); page.turn(30)
        assertEquals(WaveSettings(), page.graph.prefs[WavePrefs.waves])
        assertEquals(0, page.graph.prefs[WavePrefs.rate])
        page.end()
    }

    @Test fun `an experiment says its side effects and is reset only where it is on`() {
        val tool = ToolMac(more = """{"deleteOldToolCalls":true}""")
        tool.mac.config = JsonObject(tool.mac.config + json("""{"environment":{"capabilities":{"deleteOldToolCalls":true,"threadGroups":true}}}"""))
        val stage = ToolStage("/${SettingsPages.Labs}", tool)
        assertTrue(stage.says("Side effects: deleted steps can’t be restored") && stage.says("Scope: every project on the computer"))
        assertEquals("only one of them is on", 1, stage.nodes().count { node -> node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.firstOrNull()?.text == "Reset to default" })
        stage.touch("Reset to default")
        stage.until("it was sent") { stage.heard("server.updateSettings").isNotEmpty() }
        assertEquals(json("""{"patch":{"deleteOldToolCalls":false}}"""), stage.heard("server.updateSettings").single())
        stage.end(); tool.close()
    }

    @Test fun `history and pictures are cleared apart, and each says what stays`() {
        val lists = ShellCache.folder(app).apply { mkdirs() }
        for (id in listOf("mac", "laptop")) File(lists, "$id.json").writeText("{}".padEnd(4_000))
        val picture = File(PictureFiles.copies(app).apply { mkdirs() }, "one.jpg").apply { writeText("x".repeat(9_000)) }
        val page = StrandPage(prepare = { twoComputers() }) { Settings(SettingsPages.Storage) }
        page.ready(); page.turn(20)
        page.press("Clear offline history"); page.turn(30)
        assertTrue(page.says("Removes the thread lists saved from Laptop and Tower Mac. Pictures, sign-ins, drafts and settings stay."))
        page.shot("storage-history")
        // The row below it begins with the same word.
        page.nodes().single { node -> node.config.contains(SemanticsActions.OnClick) && node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.map { it.text } == listOf("Clear") }.config[SemanticsActions.OnClick].action!!()
        page.await("the lists are gone") { lists.listFiles().orEmpty().none { it.extension == "json" } }
        assertTrue("the pictures stay", picture.exists())
        page.await("its row goes") { !page.says("Clear offline history") && !page.says("Clear everything saved") }
        page.press("Pictures"); page.turn(30)
        page.press("Clear")
        page.await("the pictures are gone") { !picture.exists() }
        page.end()
    }

    @Test @Config(qualifiers = "en-rUS-w800dp-h360dp-land-420dpi") fun `on its side with large text an update has one action, and its reason comes first`() {
        val next = AppUpdateState("1.0.0", available = "1.1.0", size = 10_000, checked = true)
        val source = object : AppUpdates {
            override val state = MutableStateFlow(next)
            override fun check() = Unit
            override fun download() = Unit
            override fun install() = Unit
            override fun confirmed(intent: Intent, launched: Boolean) = Unit
            override fun seen() = Unit
        }
        val page = StrandPage(font = 2f) { CompositionLocalProvider(LocalUpdates provides source) { UpdatesPage {} } }
        for ((name, state, action) in listOf(
            Triple("permission", next.copy(stage = UpdateStage.Permission), "Open settings"),
            Triple("offline", next.copy(problem = UpdateProblem.Offline), "Download"),
        )) {
            source.state.value = state
            page.turn(80)
            page.shot("update-side-$name")
            val button = page.nodes().single { node -> node.config.contains(SemanticsActions.OnClick) && node.config.getOrElse(SemanticsProperties.Text) { emptyList() }.any { it.text == action } }
            assertTrue("$name: the action is whole", button.boundsInRoot.height >= 48 * app.resources.displayMetrics.density && button.boundsInRoot.bottom <= page.root.height)
            val list = page.nodes().first { it.config.contains(SemanticsActions.ScrollBy) }
            assertTrue("$name: the list ends above it", list.boundsInRoot.bottom <= button.boundsInRoot.top)
        }
        page.end()
    }
}
