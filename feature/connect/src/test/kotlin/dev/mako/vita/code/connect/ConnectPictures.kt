package dev.mako.vita.code.connect

import android.content.ComponentName
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.LinkPart
import dev.mako.vita.code.data.LinkProblem
import dev.mako.vita.code.data.LinkTrouble
import dev.mako.vita.code.testing.setTestContent
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator
import dev.mako.vita.code.ui.Navigator
import dev.mako.vita.code.ui.Route
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.VitaTheme
import dev.mako.vita.protocol.ConnectAccount
import dev.mako.vita.protocol.HostRequest
import java.io.File
import java.time.Duration
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** Draws the Connect screens into VITA_PICTURES, to look at them without a phone or an account. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ConnectPictures {
    private val folder = System.getenv("VITA_PICTURES")?.let(::File)

    @Before fun wanted() = assumeTrue(folder != null)

    private object Nowhere : Navigator {
        override fun open(route: Route, origin: Rect?, originRadius: Float) = Unit
        override fun back() = Unit
        override fun sheet(content: @Composable (close: () -> Unit) -> Unit) = Unit
        override fun toast(message: String, action: String?, onAction: () -> Unit) = Unit
    }

    internal fun shoot(name: String, dark: Boolean = true, font: Float = 1f, prepare: Graph.() -> Unit = {}, verify: () -> Unit = {}, content: @Composable () -> Unit) {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val app = RuntimeEnvironment.getApplication()
        shadowOf(app.packageManager).addActivityIfNotPresent(ComponentName(app, ComponentActivity::class.java))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val activity = controller.get()
        val graph = Graph(activity, CoroutineScope(SupervisorJob() + Dispatchers.Default + CoroutineExceptionHandler { _, _ -> }))
        activity.actionBar?.hide()
        prepare(graph)
        activity.setTestContent {
            val density = LocalDensity.current
            CompositionLocalProvider(LocalGraph provides graph, LocalNavigator provides Nowhere, dev.mako.vita.code.ui.menu.LocalMenus provides dev.mako.vita.code.ui.menu.Menus(), LocalDensity provides Density(density.density, font)) {
                VitaTheme(dark) { Box(Modifier.fillMaxSize().background(Vita.colors.ground)) { content() } }
            }
        }
        repeat(70) {
            Snapshot.sendApplyNotifications()
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(16))
            // The key of a request is worked out beside the main thread, which only the pictures show.
            if (folder != null) Thread.sleep(8)
        }
        try {
            if (folder != null) {
                val root = activity.window.decorView
                val picture = Bitmap.createBitmap(root.width, root.height, Bitmap.Config.ARGB_8888)
                root.draw(Canvas(picture))
                folder.mkdirs()
                File(folder, "$name.png").outputStream().use { picture.compress(Bitmap.CompressFormat.PNG, 90, it) }
            }
            verify()
        } finally {
            controller.pause().stop().destroy()
            graph.scope.cancel()
        }
    }

    /** English with accents and 40 % more length, which is what a translation can do to a layout. */
    @Test @Config(sdk = [35], qualifiers = "en-rXA-w411dp-h891dp-420dpi")
    fun longerWords() {
        val text = RuntimeEnvironment.getApplication().resources
        shoot("long-email") { EmailStep("sam@example.com", {}, false, text.getString(R.string.connect_no_account)) {} }
        shoot("long-code") { CodeStep(text.getString(R.string.connect_check_email), text.getString(R.string.connect_code_sent, "sam@example.com"), "", false, null, 0, now, {}) { Resend(now, false) {} } }
        val lines = listOf(machineLine(null, dev.mako.vita.code.data.Link.Online, text), MachineLine(text.getString(R.string.connect_state_approval), Mood.Waiting, "7KQ2-M9XD"), MachineLine(text.getString(R.string.connect_state_long_offline), Mood.Quiet))
        shoot("long-account", dark = false) { AccountScreen(AccountView(account, machines.zip(lines) { machine, line -> machine.copy(line = line) }, requests = listOf(request(thumb))), {}) }
        for ((name, font) in listOf("segments" to 1f, "segments-large" to 2f)) shoot("long-$name", font = font) {
            androidx.compose.foundation.layout.Column(Modifier.padding(24.dp), verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(24.dp)) {
                dev.mako.vita.code.ui.kit.Segments(listOf("7 d", "30 d", "90 d"), 1) {}
                dev.mako.vita.code.ui.kit.Segments(listOf("[Ŝýšţéɱ one two]", "[Ļîĝĥţ one]", "[Ðåŕķ one]"), 0) {}
                dev.mako.vita.code.ui.Button("[Çļöñé åñð ɱöVé ţĥé ţĥŕéåð one two three]", Modifier.fillMaxWidth()) {}
                dev.mako.vita.code.ui.Empty("[Ñö çöɱþûţéŕš ýéţ åñýŵĥéŕé one two three]", "[Åðð öñé one two]", action = "[Åðð one]")
            }
        }
        shoot("long-notifications", prepare = { prefs[AlertPrefs.alerts] = true }) { NotificationSettings({}) }
    }

    private val account = ConnectAccount("u", "sam@example.com", "Sam Example")
    private val machines = listOf(
        MachineState("a", "Studio Mac", MachineLine("Connected", Mood.Good), used = true, usable = true),
        MachineState("b", "Workstation in the back office with a long name", MachineLine("Waiting for approval there", Mood.Waiting, "7KQ2-M9XD"), used = true, usable = true),
        MachineState("c", "Laptop", MachineLine("Offline for a while. Start and update T3 Code there to reconnect", Mood.Quiet), used = false, usable = true),
        MachineState("d", "Build box", MachineLine("Shares its activity only", Mood.Quiet), used = false, usable = false),
    )
    private val now = System.currentTimeMillis()
    private val pem = "-----BEGIN PUBLIC KEY-----\nMCowBQYDK2VwAyEAGb9ECWmEzf6FQbrBZ9w7lshQhqowtrbLDFw4rXAxZuE=\n-----END PUBLIC KEY-----"
    private val thumb = java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(
        java.security.MessageDigest.getInstance("SHA-256").digest(java.util.Base64.getDecoder().decode("MCowBQYDK2VwAyEAGb9ECWmEzf6FQbrBZ9w7lshQhqowtrbLDFw4rXAxZuE=")),
    )
    private fun request(thumbprint: String) = HostRequest(
        "hr_aaaaaaaaaaaaaaaa", "pending", "e", pem, thumbprint, HostRequest.Reported("render-node-3", "linux", "x64", "2.6.2"),
        HostRequest.Observed("DE", "Berlin", "Hetzner"), now - 180_000, now + 600_000,
    )

    @Test
    fun pictures() {
        shoot("email") { EmailStep("", {}, false, null) {} }
        shoot("email-problem", dark = false) { EmailStep("sam@example.com", {}, false, "No account uses this address. Create one at app.t3.codes, then come back.") {} }
        shoot("code") { CodeStep("Check your email", "We sent a code to sam@example.com.", "Six-digit code", false, null, 0, now, {}) { Resend(now, false) {} } }
        shoot("code-large", dark = false, font = 2f) { CodeStep("Check your email", "We sent a code to sam@example.com.", "Six-digit code", false, "That code isn’t right.", 0, now, {}) { Resend(0, false) {} } }
        shoot("account") { AccountScreen(AccountView(account, machines, requests = listOf(request(thumb))), {}) }
        shoot("account-light", dark = false) { AccountScreen(AccountView(account, machines), {}) }
        shoot("account-large", font = 2f) { AccountScreen(AccountView(account, machines, requests = listOf(request(thumb))), {}) }
        shoot("account-empty", dark = false) { AccountScreen(AccountView(account), {}) }
        shoot("account-problem") { AccountScreen(AccountView(account, listed = false, problem = LinkProblem({ accountUnreachable() }, LinkPart.Relay, LinkTrouble.Network, traceId = "t")), {}) }
        shoot("account-bad-key") { AccountScreen(AccountView(account, machines.take(1), requests = listOf(request("wrong"))), {}) }
        shoot("notifications") { NotificationSettings({}) }
        shoot("notifications-on", dark = false, prepare = { prefs[AlertPrefs.alerts] = true }) { NotificationSettings({}) }
        shoot("notifications-quiet", prepare = { prefs[AlertPrefs.alerts] = true; prefs[AlertPrefs.quiet] = true }) { NotificationSettings({}) }
        shoot("notifications-on-large", font = 2f, prepare = { prefs[AlertPrefs.alerts] = true }) { NotificationSettings({}) }
        val pushes: dev.mako.vita.code.data.Graph.() -> Unit = { prefs[AlertPrefs.alerts] = true; prefs[AlertPrefs.push] = true; PushOffer.of(this).available.value = true }
        shoot("notifications-push", prepare = pushes) { NotificationSettings({}) }
        shoot("notifications-push-without", dark = false, prepare = { pushes(); PushOffer.of(this).without.value = listOf("Studio Mac", "Workstation in the back office with a long name") }) { NotificationSettings({}) }
        shoot("notifications-push-large", font = 2f, prepare = pushes) { NotificationSettings({}) }
    }
}
