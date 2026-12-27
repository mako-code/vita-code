package dev.mako.vita.code.composer

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.obj
import java.io.File
import java.nio.file.Files
import java.util.UUID
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Runs [args] in [at] and returns what it printed. */
internal fun sh(at: File, vararg args: String): String {
    val process = ProcessBuilder(*args).directory(at).redirectErrorStream(true).start()
    val said = process.inputStream.bufferedReader().readText()
    check(process.waitFor() == 0) { "${args.joinToString(" ")}: $said" }
    return said.trim()
}

/** A repository with one commit, and an empty one beside it that it pushes to. */
internal class Repo(name: String = "vita-stage-${UUID.randomUUID().toString().take(6)}") {
    val top: File = Files.createTempDirectory("vita").toFile().canonicalFile
    val origin = File(top, "$name-origin.git")
    val folder = File(top, name)

    init {
        folder.mkdirs()
        git("init", "-b", "main")
        git("config", "user.email", "stage@example.com")
        git("config", "user.name", "Stage")
        File(folder, "README.md").writeText("one\n")
        git("add", "."); git("commit", "-m", "First")
        sh(top, "git", "init", "--bare", "-b", "main", origin.path)
        git("remote", "add", "origin", origin.path)
        git("push", "-u", "origin", "main")
    }

    fun git(vararg args: String) = sh(folder, "git", *args)
}

internal fun Stage.removeProject(host: EnvironmentConnection, id: String) = wait {
    runCatching { host.call("projects.mutate", buildJsonObject { put("type", "project.delete"); put("commandId", UUID.randomUUID().toString()); put("projectId", id); put("force", true) }) }.onFailure { println("not removed: $it") }
}

/** Adding, creating and cloning projects through the real screen. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], qualifiers = "w411dp-h891dp-420dpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ProjectsStageLiveTest {
    private lateinit var stage: Stage
    private val repos = ArrayList<File>()

    @After fun end() {
        if (::stage.isInitialized) stage.end()
        repos.forEach { it.deleteRecursively() }
    }

    private fun Stage.newTask(): Route.NewThread { until("a new task opens") { opened.lastOrNull() is Route.NewThread }; return opened.last() as Route.NewThread }

    @Test
    fun `adds, creates and clones`() {
        stage = Stage()
        val host = stage.connect()
        val repo = Repo().also { repos += it.top }
        val made = ArrayList<String>()
        try {
            with(stage) {
                // A folder that is there.
                show { AddProjectScreen(Route.AddProject(host.id)) }
                until("the ways to add") { sees("Folder") && sees("Git address") }
                println("sources ${words()}")
                tap("Folder")
                type("'${repo.folder.path}'\n")
                tap("Add this folder")
                val added = newTask().projectId!!.also { made += it }
                assertEquals(repo.folder.path, host.shell.value.projects[added]?.workspaceRoot)
                // The same folder again leads to the project it already is, also when it was archived.
                wait { host.call("projects.mutate", buildJsonObject { put("type", "project.update"); put("commandId", UUID.randomUUID().toString()); put("projectId", added); put("archived", true) }) }
                until("archived") { host.shell.value.projects[added]?.archivedAt != null }
                opened.clear()
                show { AddProjectScreen(Route.AddProject(host.id)) }
                tap("Folder"); type(repo.folder.path + "/"); tap("Add this folder")
                assertEquals(added, newTask().projectId)
                until("back from the archive") { host.shell.value.projects[added]?.archivedAt == null }
                assertTrue(toasts.toString(), toasts.any { "already a project" in it })
                // A folder that is not there.
                opened.clear()
                show { AddProjectScreen(Route.AddProject(host.id)) }
                tap("Folder"); type("/nowhere/at/all/")
                until("it says so") { sees("There is no folder with that name.") }

                // A clone into a folder that does not exist yet.
                show { AddProjectScreen(Route.AddProject(host.id)) }
                tap("Git address"); type("file://${repo.origin.path}"); tap("Continue")
                until("the target") { sees("Clone ${repo.origin.name.removeSuffix(".git")}") }
                val target = File(repo.top, "cloned")
                type(File(repo.top, "not/there/yet").path)
                until("it is made") { sees("Cloning creates it.") }
                type(target.path)
                tap("Clone project")
                val cloned = newTask().projectId!!.also { made += it }
                until("the clone is there") { File(target, "README.md").exists() }
                println("cloned $cloned ${host.shell.value.projects[cloned]?.workspaceRoot}")

                // One that fails offers to try again or to go.
                opened.clear()
                show { AddProjectScreen(Route.AddProject(host.id)) }
                tap("Git address"); type("file://${repo.top.path}/none.git"); tap("Continue")
                type(File(repo.top, "broken").path); tap("Clone project")
                until("an answer") { opened.isNotEmpty() || words().any { "fail" in it || "not" in it && "exist" in it && "yet" !in it } }
                (opened.lastOrNull() as? Route.NewThread)?.projectId?.let { broken ->
                    made += broken
                    show { NewThreadScreen(Route.NewThread(host.id, broken)) }
                    until("the reason") { sees("Cloning failed.") }
                    println("failed clone ${words()}")
                    shot("clone-failed")
                    tap("Try again")
                    until("the reason again", 40_000) { sees("Cloning failed.") }
                    tap("Dismiss"); tap("Remove")
                    until("gone") { broken !in host.shell.value.projects }
                    made -= broken
                }

                // A new project with a first commit.
                opened.clear()
                host.config.value?.newProjectsRoot?.let { parent ->
                    val name = "vita-stage-${UUID.randomUUID()}"
                    val target = File(parent, name).canonicalFile
                    check(!target.exists())
                    show { AddProjectScreen(Route.AddProject(host.id)) }
                    tap("New project"); type(name); tap("Create project")
                    val fresh = newTask().projectId!!
                    val root = File(host.shell.value.projects[fresh]!!.workspaceRoot).canonicalFile
                    assertEquals("clean only the folder created by this test", target, root)
                    made += fresh
                    repos += root
                    assertTrue(sh(root, "git", "log", "--oneline").isNotEmpty())
                }
                assertFalse(toasts.any { "refused" in it })
            }
        } finally {
            println("toasts ${stage.toasts}")
            made.forEach { stage.removeProject(host, it) }
        }
    }
}
