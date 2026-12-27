package dev.mako.vita.code.settings

import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.data.CrashLog
import dev.mako.vita.code.data.ShellCache
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AboutPagesTest {
    private val app = RuntimeEnvironment.getApplication()

    private fun StrandPage.words() = semantics.semanticsOwner.getAllSemanticsNodes(mergingEnabled = false).flatMap { it.config.getOrNull(SemanticsProperties.Text).orEmpty() }.map { it.text }

    private fun page(link: String, name: String, dark: Boolean = true, font: Float = 1f, then: StrandPage.() -> Unit = {}): List<String> {
        val page = StrandPage(dark, font, false, { settledMac() }) { Settings(link) }
        page.ready()
        page.turn(20)
        page.shot(name)
        page.then()
        return page.words().also { page.end() }
    }

    @Test fun `the thread lists kept on this phone can be seen and cleared`() {
        ShellCache.folder(app).mkdirs()
        File(ShellCache.folder(app), "mac.json").writeText("{}".padEnd(4_000))
        val words = page(SettingsPages.Storage, "about-storage")
        assertTrue("$words", "Tower Mac" in words)
    }

    @Test fun `a crash says where, and each step of the way down has a line of its own`() {
        CrashLog.page = { "Thread" }
        val deep = listOf("java.util.regex.Pattern.compile", "java.util.regex.Pattern.<init>", "kotlin.text.Regex.matches", "dev.mako.vita.protocol.ProjectGroupsKt.comparablePath", "dev.mako.vita.protocol.HomeProjectsKt.projectScopes", "dev.mako.vita.code.home.HomeStore.build", "kotlinx.coroutines.flow.internal.ChannelFlowTransformLatest.flowCollect")
        CrashLog.note(app, "a test", IllegalStateException("There was no room for a list of 2300 threads").apply {
            stackTrace = List(18) { deep[it % deep.size] }.mapIndexed { line, name -> StackTraceElement(name.substringBeforeLast('.'), name.substringAfterLast('.'), "File$line.kt", 100 + line) }.toTypedArray()
        })
        fun frames(words: List<String>) = words.any { it == "HomeProjectsKt.projectScopes(File4.kt:104)" }
        val words = page("diagnostics", "about-crash") {
            assertTrue("${words()}", "IllegalStateException: There was no room for a list of 2300 threads" in words())
            assertFalse("the frames wait until somebody wants them", frames(words()))
            press("Technical details"); turn(60)
        }
        assertTrue("$words", words.any { it.endsWith(" · Thread") || it == "Thread" } && frames(words))
        page("diagnostics", "about-crash-large", dark = false, font = 2f)
        val report = page("diagnostics", "about-crash-folded") { press("Preview the report"); turn(60) }
        assertTrue("$report", report.any { "at dev.mako.vita.protocol.HomeProjectsKt.projectScopes(File4.kt:104)" in it } && "Copy the report" in report)
        CrashLog.page = null
    }
}
