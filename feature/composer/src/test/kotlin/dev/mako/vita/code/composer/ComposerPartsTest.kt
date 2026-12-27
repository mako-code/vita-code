package dev.mako.vita.code.composer

import android.app.Application
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.protocol.ServerConfig
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Before
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import dev.mako.vita.protocol.ProjectShell
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = Application::class)
class ComposerPartsTest {
    private val folder = java.nio.file.Files.createTempDirectory("words").toFile()

    @Before
    fun language() = Language.start(RuntimeEnvironment.getApplication(), Prefs(folder.resolve("prefs.json"), CoroutineScope(Dispatchers.Default)))


    private fun json(text: String) = WireJson.parseToJsonElement(text).obj()

    @Test
    fun `reads copied thread links`() {
        assertEquals(Triple("env", "t:1", null), threadLink("https://app.t3.codes/threads/env/t%3A1"))
        assertEquals(Triple("env", "t1", "Fix login"), threadLink("[Fix login](https://app.t3.codes/threads/env/t1)"))
        assertEquals(Triple("env", "t1", null), threadLink("<t3-thread://v2/env/t1>"))
        assertNull(threadLink("see https://app.t3.codes/threads/env/t1 please"))
        assertNull(threadLink("t3-thread://v1/t1"))
    }

    @Test
    fun `links a pull request from its address, its number or a command`() {
        fun link(text: String) = pullLinkOf(text, "https://github.com/o/r", "o/r", "github")?.let { (link, host) -> listOf(host, link.repository, link.number, link.url) }
        val seven = listOf("github.com", "o/r", 7, "https://github.com/o/r/pull/7")
        for (text in listOf("7", "#7", "https://github.com/o/r/pull/7", "gh pr checkout 7", "gh pr checkout \"7\"", "gh co '#7'", "gh pr checkout \"https://github.com/o/r/pull/7\"")) assertEquals(text, seven, link(text))
        for (text in listOf("gh pr checkout 0", "gh pr checkout \"7'", "git checkout 7", "seven")) assertNull(text, link(text))
    }

    @Test
    fun `cleans pasted paths`() {
        assertEquals("/Users/me/My Work", cleanPath("'/Users/me/My Work'\n"))
        assertEquals("/Users/me/My Work", cleanPath("/Users/me/My\\ Work"))
        assertEquals("C:\\Users\\me", cleanPath("\"C:\\Users\\me\""))
    }

    @Test
    fun `project habits win over the machine's and the repository's`() {
        val project = ProjectShell("p", "P", workspaceRoot = "/w/p", createdAt = 1)
        val machine = ServerConfig.of(json("""{"newProjectsRoot":"/new","settings":{"defaultRuntimeMode":"auto","defaultThreadEnvMode":"worktree","projectSettingsOverrides":{"p":{"defaultRuntimeMode":"approval-required"}}}}""")!!)
        assertEquals(TaskDefaults(true, false, "approval-required"), taskDefaults(machine, project, json("""{"defaultThreadEnvMode":"local"}"""), true))
        assertEquals(TaskDefaults(false, false, "full-access"), taskDefaults(ServerConfig(), project, null, true))
        assertEquals("what agents may do is the machine's to say", null, taskDefaults(null, project, json("""{"defaultRuntimeMode":"full-access"}"""), true).runtimeMode)
        assertEquals(true, taskDefaults(ServerConfig(), project, json("""{"defaultThreadEnvMode":"worktree"}"""), true).worktree)
        assertEquals("nothing to branch from yet", false, taskDefaults(machine, project.copy(workspaceRoot = "/new/p"), null, false).worktree)
    }

    @Test
    fun `says where the work happens`() {
        val place = TaskPlace("e", "p")
        assertEquals("main", placeWords(place, "main", "main"))
        assertEquals("new worktree from dev (remote)", placeWords(place.copy(newWorktree = true, branch = "dev", fromRemote = true), "main", "main"))
        assertEquals("worktree of #12", placeWords(place.copy(pullRequest = "https://github.com/a/b/pull/12"), null, null))
    }

    @Test
    fun `a thread moves only into a project that is there`() {
        fun clones(phase: String) = WireJson.parseToJsonElement("""[{"projectId":"other","phase":"done"},{"projectId":"p","phase":"$phase","percent":40,"error":"no access"}]""")
        assertEquals(Readiness.Cloning("Cloning: 40%"), readinessOf(clones("running"), "p", listed = true))
        assertEquals(Readiness.Ready, readinessOf(clones("done"), "p", listed = true))
        assertEquals("cloned, but not listed yet", Readiness.Cloning("Almost there…"), readinessOf(clones("done"), "p", listed = false))
        assertEquals(Readiness.Failed("Cloning failed. no access", true), readinessOf(clones("failed"), "p", listed = true))
        assertEquals("forgotten after it was done", Readiness.Ready, readinessOf(null, "p", listed = true))
        assertEquals(Readiness.Failed("The project is not there.", false), readinessOf(clones("done"), "gone", listed = false))
    }

    @Test
    fun `a clone opens at the same folder of the repository`() {
        assertEquals("apps/shop", folderBelow("/Users/me/mono", "/Users/me/mono/apps/shop"))
        assertEquals("apps/shop", folderBelow("C:\\mono", "C:\\mono\\apps\\shop"))
        assertEquals("", folderBelow("/Users/me/mono", "/Users/me/mono"))
        assertEquals("", folderBelow("/Users/me/mono", "/Users/me/monorail"))
        assertEquals("", folderBelow(null, "/Users/me/mono"))
    }

    @Test
    fun `numbers read as the language writes them`() {
        assertEquals("999", tokens(999))
        assertEquals("12K", tokens(12_400))
        assertEquals("1.5M", tokens(1_500_000))
        assertEquals("nothing is full before it is", "99%", percent(0.999f))
        assertEquals("a, b, and c", listed(listOf("a", "b", "c")))
        assertEquals("1:05", playingTime(65_000).trimStart('0'))
    }

    @Test
    fun `times follow the phone's own clock and not the language`() {
        fun clock(hours: Int) { android.provider.Settings.System.putString(RuntimeEnvironment.getApplication().contentResolver, android.provider.Settings.System.TIME_12_24, "$hours") }
        val zone = java.time.ZoneId.systemDefault()
        val today = java.time.LocalDate.now().atTime(15, 0).atZone(zone).toInstant()
        fun said() = listOf(moment("$today"), moment("${today.plusSeconds(3 * 86_400)}"), until("$today", now = today.minusSeconds(3600)))
        clock(24)
        assertEquals(listOf("15:00", true, "15:00"), said().let { listOf(it[0], it[1]!!.endsWith(" 15:00"), it[2]) })
        clock(12)
        assertEquals(said().toString(), true, said().all { it!!.replace('\u202F', ' ').endsWith("3:00 PM") })
    }

    @Test
    fun `every sentence keeps its placeholders when it is said`() {
        val resources = Language.resources
        val fields = R.string::class.java.fields.filter { it.name.startsWith("composer_") }
        for (field in fields) {
            val said = resources.getString(field.getInt(null))
            val places = Regex("%(\\d)\\$([sd])").findAll(said).associate { it.groupValues[1].toInt() to it.groupValues[2] }
            val samples = Array<Any>(places.keys.maxOrNull() ?: 0) { if (places[it + 1] == "d") 7 else "value$it" }
            val full = resources.getString(field.getInt(null), *samples)
            places.forEach { (at, _) -> assertEquals(field.name, true, samples[at - 1].toString() in full) }
        }
        assertEquals(true, fields.size > 500)
    }
}
