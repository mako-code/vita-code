package dev.mako.vita.code

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.settings.SettingsPages
import dev.mako.vita.code.settings.SettingsScope
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

private fun roots(view: View): List<RootForTest> =
    (if (view is RootForTest) listOf(view) else emptyList()) + if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) } else emptyList()

private fun Phone.nodes(): List<SemanticsNode> = roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false) }.filter { it.layoutInfo.isPlaced }

/** Where the capsule begins, or null when there is none. */
internal fun Phone.capsuleTop(): Float? {
    val label = activity.getString(dev.mako.vita.code.core.R.string.core_show_places)
    return stops().lastOrNull { it.config.getOrNull(SemanticsActions.OnClick)?.label == label }?.boundsInRoot?.top
}

/** The value at the end of the row called [name], as TalkBack says it. */
private fun Phone.valueAt(name: String): String? = nodes().last { it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == name } == true }
    .let { words -> generateSequence(words) { it.parent }.first { it.config.getOrNull(SemanticsActions.OnClick) != null } }.config.getOrNull(SemanticsProperties.StateDescription)

/** Every page of the settings, from every way into it, in the app itself. One phone for each class. */
abstract class SettingsDoors {
    private val pages = SettingsPages::class.java.declaredFields.filter { it.type == String::class.java }.map { it.isAccessible = true; it.get(null) as String } +
        listOf("scheduled-tasks/new", "tools/new", "usage", "usage?tab=usage", "environments", "usage-account/nobody", "general", "appearance#CodeSize", "thread-list", "threads", "maintenance", "language", "worktrees", "environments/nobody", "projects/gone", "no-such-page")

    /** The last words of the page in front, after it has been scrolled as far as it goes. */
    private fun Phone.lowest(): Pair<String, Rect>? {
        for (page in 1..40) {
            val list = nodes().lastOrNull { node -> node.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)?.let { it.value() < it.maxValue() } == true } ?: break
            if (list.config.getOrNull(SemanticsActions.ScrollBy)?.action?.invoke(0f, 1_500f) != true) break
            // ScrollBy starts an animation. Let it travel before issuing the next gesture.
            animate(160)
        }
        animate(320)
        val list = nodes().lastOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null } ?: return null
        fun under(node: SemanticsNode): List<SemanticsNode> = listOf(node) + node.children.flatMap(::under)
        return under(list).filter { !it.config.getOrNull(SemanticsProperties.Text).isNullOrEmpty() }
            .map { it.config[SemanticsProperties.Text].joinToString(" ") { text -> text.text } to it.positionInRoot.let { at -> Rect(at.x, at.y, at.x + it.size.width, at.y + it.size.height) } }.maxByOrNull { it.second.bottom }
    }

    private fun Phone.check(page: String, way: String, wrong: MutableList<String>) {
        animate(600)
        fun wrong(what: String) { wrong += "$page from $way: $what" }
        val action = settingsAction(page, stops())
        if ("New thread" !in spoken() && action == null) wrong("no capsule or page action. ${spoken().take(12)}")
        if (action != null && capsuleTop() != null) wrong("a capsule over ${action.says()}")
        if (page != "no-such-page" && sees("This page is not here")) wrong("not known")
        shot("doors-$way-${page.replace(Regex("[^a-z0-9]+"), "_")}")
        val top = action?.boundsInRoot?.top ?: capsuleTop()
        // The middle of a row must also be tappable before the user scrolls.
        val viewport = stops().lastOrNull { it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange) != null }
        if (top != null && viewport != null && viewport.boundsInRoot.bottom > top + 1) {
            wrong("list ends at ${viewport.boundsInRoot.bottom}, the bar begins at $top")
        }
        val end = lowest()
        if (top != null && end != null && end.second.bottom > top + 1) wrong("“${end.first}” ends at ${end.second.bottom}, the bar begins at $top")
        shot("doors-$way-${page.replace(Regex("[^a-z0-9]+"), "_")}-end")
    }

    protected fun links(chat: String?) = workday().use { mac ->
        val wrong = ArrayList<String>()
        with(Phone()) {
            val host = join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            fun there() = if (chat == null) on("Home") else hears("Ask anything")
            fun begin() { if (chat == null) go("Home") else { follow("vitacode://threads/${host.id}/$chat"); until("the chat", 8_000) { hears("Ask anything") } } }
            if (chat != null) begin()
            for (page in pages) {
                runCatching { follow("vitacode://settings/$page", wait = 0) }.onFailure { throw AssertionError("$page made the app start its screen again: ${dev.mako.vita.code.data.CrashLog.read(app).map { "${it.message} at ${it.frames.take(12)}" }}", it) }
                check(page, chat ?: "home", wrong)
                back(wait = 0); animate(300)
                if (!there()) { wrong += "$page: Back leads elsewhere. ${spoken().take(8)}"; repeat(3) { back() }; begin() }
            }
            // One license opens over the list of all of them.
            follow("vitacode://settings/open-source-licenses/okhttp"); until("the license", 8_000) { hears("OkHttp") && sees("Open the source") }
            back(400); assertTrue("${spoken().take(8)}", hears("Search licenses") && !sees("Open the source"))
            back(400); assertTrue("${spoken().take(8)}", there())
            end()
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsFromHomeTest : SettingsDoors() {
    @Test
    fun `every page opens from a link, and Back leads home`() = links(null)
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsOverChatTest : SettingsDoors() {
    @Test
    fun `every page opens over a chat, and Back leads to the chat`() = links("done")
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsRowsTest {
    @Test
    fun `every row of the list opens its page, and shows what was set there`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            go("Settings"); until("the list", 8_000) { on("Settings") && hears("Appearance") }
            turn(900); shot("place")
            fun row(name: String, act: () -> Unit = {}) {
                tap(name, 350)
                assertTrue("$name has a page: ${spoken().take(8)}", "Back" in spoken())
                act(); turn(100); back(400)
                assertTrue("and Back leads to the list: ${spoken().take(8)}", on("Settings") && "Back" !in spoken())
            }
            row("Appearance and language") { graph.prefs[AppearancePrefs.mode] = ThemeMode.Light }
            assertEquals("Light", valueAt("Appearance and language"))
            for (name in listOf("Computers", "Agents", "Threads", "Projects and Git", "Notifications")) row(name)
            row("Helpers") {
                assertTrue(hears("Enable helpers"))
                shot("helpers")
            }
            scroll(1_500f); animate(500)
            row("About")
            scroll(-1_500f); animate(500)
            // One level further, and back to the page it belongs to.
            tap("Chat", 400)
            scroll(1_500f); animate(500)
            for ((name, page) in listOf("Helpers" to "Helpers", "Dictation" to "Dictation", "Read aloud" to "Voices from")) {
                tap(name, 400); assertTrue("$name: ${spoken().take(8)}", hears(page)); back(400)
                assertTrue("Back from $name leads to Chat: ${spoken().take(8)}", hears("Voice and writing"))
            }
            tap("Dictation", 400); tap("Dictation", 200); back(400)
            assertEquals("Off", valueAt("Dictation"))
            back(400)
            assertTrue(on("Settings") && "Back" !in spoken())
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsSearchTest {
    @Test
    fun `a search leads to the row, and Back to what was found and then to the list`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            graph.prefs[DevicePrefs.writingHelp] = graph.prefs[DevicePrefs.writingHelp].let { help -> help.copy(on = true).with(dev.mako.vita.code.data.SmartFeature.Progress) { it.copy(on = true) } }
            go("Settings"); until("the list", 8_000) { on("Settings") && hears("Appearance") }
            type("how often"); turn(400); shot("doors-search")
            assertFalse("${spoken()}", hears("Nothing found"))
            tap("How often", 900); shot("doors-search-page")
            assertTrue("${spoken().take(8)}", "Back" in spoken() && hears("How often"))
            back(500); assertTrue("one Back leads to what was found: ${spoken()}", "Back" !in spoken() && hears("how often"))
            back(400); assertTrue("the list again: ${spoken().take(8)}", on("Settings") && hears("Appearance"))
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsFilterTest {
    @Test
    fun `a filter set in the settings is gone after a visit elsewhere`() = workday().use { mac ->
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            go("Settings"); until("the list", 8_000) { on("Settings") && hears("Appearance") }
            val scope = SettingsScope.of(graph)
            until("projects", 8_000) { scope.state.value.offered.isNotEmpty() }
            scope.selectProject(scope.state.value.offered.first().key); turn(300)
            tap("Chat", 400)
            assertTrue("a page keeps it", scope.state.value.projectSelected)
            back(400); assertTrue("and the list", scope.state.value.projectSelected)
            go("Issues"); turn(300); go("Settings"); turn(300)
            assertFalse("nobody remembers it by then", scope.state.value.projectSelected)
            end()
        }
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [32], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class SettingsHostsTest {
    @Test
    fun `hosts in use come first, the others behind one row, and commands only on a host's own page`() = workday().use { mac ->
        fun host(kind: String, label: String, more: String) = """{"kind":"$kind","label":"$label",$more}"""
        fun missing(kind: String, label: String, command: String) = host(kind, label, """"executable":"$command","status":"missing","version":{"_tag":"None"},"installHint":"Install it with `brew install $command`.","auth":{"status":"unknown"}""")
        mac.answers["server.discoverSourceControl"] = {
            json(
                """{"versionControlSystems":[],"sourceControlProviders":[${host("github", "GitHub", """"executable":"gh","status":"available","version":{"_tag":"Some","value":"2.80.0"},"installHint":"Install gh.","auth":{"status":"authenticated","account":{"_tag":"Some","value":"sam"}}""")},
                ${missing("gitlab", "GitLab", "glab")},${missing("azure-devops", "Azure DevOps", "az")}]}""",
            )
        }
        mac.answers["server.updateSettings"] = { json("{}") }
        with(Phone()) {
            join(mac)
            until("Home", 10_000) { sees("rm -rf build dist") }
            follow("vitacode://settings/code-hosts"); until("the hosts", 8_000) { hears("GitHub") }
            turn(300); shot("hosts")
            assertTrue("${spoken()}", hears("Signed in as sam") && hears("GitLab") && valueAt("Other code hosts").orEmpty().startsWith("2"))
            assertFalse("no command before a host is opened: ${spoken()}", hears("brew install"))
            tap("Other code hosts", 500); shot("hosts-others")
            tap("GitLab", 600); shot("hosts-gitlab")
            assertEquals("the command is a row of its own, to be copied", "Copy", valueAt("brew install glab"))
            tap("brew install glab", 200)
            assertEquals("brew install glab", activity.getSystemService(android.content.ClipboardManager::class.java).primaryClip?.getItemAt(0)?.text?.toString())
            tap("Offer this host", 300)
            until("it is sent") { mac.asked("server.updateSettings").isNotEmpty() }
            assertTrue("${mac.asked("server.updateSettings")}", "\"offeredSourceControlProviders\":{\"gitlab\":true}" in mac.asked("server.updateSettings").last().toString())
            end()
        }
    }
}
