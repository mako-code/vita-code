package dev.mako.vita.code.composer

import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.launchFields
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

internal fun Stage.addProject(host: EnvironmentConnection, folder: File, title: String): String {
    val id = UUID.randomUUID().toString()
    wait { host.call("projects.mutate", buildJsonObject { put("type", "project.create"); put("commandId", UUID.randomUUID().toString()); put("projectId", id); put("title", title); put("workspaceRoot", folder.path) }) }
    until("the project") { id in host.shell.value.projects }
    return id
}

internal fun Stage.launch(host: EnvironmentConnection, project: String, model: String = "showcase", mode: String = "full-access", text: String = "Go", rest: Boolean = true): String {
    val id = UUID.randomUUID().toString()
    made += id
    wait { host.call("orchestration.launchThread", launchFields(UUID.randomUUID().toString(), id, UUID.randomUUID().toString(), TaskPlace(host.id, project), "Stage check", text, emptyList(), emptyList(), ModelSelection("devReplay", model), mode, "default")) }
    until("the thread") { id in host.shell.value.threads }
    if (rest) wait { host.thread(id).first { state -> state.live && state.runs.isNotEmpty() && state.runs.all { it.status == "completed" } } }
    return id
}

internal class TestWorktree(val thread: String, val root: File, val path: File, private val child: String) {
    fun verify() {
        check(path.isAbsolute && path.canonicalFile != root.canonicalFile)
        val checkout = File(path, child)
        check(File(checkout, ".git").isFile)
        val common = sh(checkout, "git", "rev-parse", "--path-format=absolute", "--git-common-dir")
        check(File(common).canonicalFile == File(File(root, child), ".git").canonicalFile)
    }
}

internal fun Stage.clean(host: EnvironmentConnection, projects: List<String>, worktrees: List<TestWorktree>) {
    made.forEach { id -> wait { runCatching { host.dispatch("thread.delete") { put("threadId", id) } } } }
    try {
        for (tree in worktrees) {
            until("the worktree is free") { tree.thread !in host.shell.value.threads }
            if (!tree.path.exists()) continue
            tree.verify()
            wait { host.call("vcs.removeWorktree", buildJsonObject { put("cwd", tree.root.path); put("path", tree.path.path) }) }
        }
    } finally {
        projects.forEach { removeProject(host, it) }
    }
}

/** The Git sheets on a repository of their own, with a bare one as its remote. */
class GitStageLiveTest : StageTest() {
    private fun Stage.git(target: GitTarget) { closeSheets(); show { }; sheet { close -> GitSheet(target, close) }; turn(600) }
    private fun Stage.refreshed(what: String, ready: () -> Boolean) { tap("Reload"); until(what) { ready() } }

    @Test
    fun `commits, pushes, pulls, branches and links`() {
        val repo = Repo().also { folders += it.top }
        val project = stage.addProject(host, repo.folder, "Vita stage git").also { projects += it }
        val thread = stage.launch(host, project)
        val target = GitTarget(host, repo.folder.path, thread, project)
        with(stage) {
            git(target)
            until("the state") { sees("Up to date") }
            assertTrue(words().toString(), sees("main") && sees("Nothing") || sees("nothing") || sees("There is nothing to commit."))

            // One of two files, with a message of its own.
            File(repo.folder, "README.md").appendText("two\n")
            File(repo.folder, "new.txt").writeText("new\n")
            refreshed("the change") { sees("2 files") }
            shot("git")
            tap("Commit")
            until("the files") { sees("new.txt") && sees("2 of 2 files") }
            assertTrue(sees("You are on main, the default branch."))
            tap("new.txt")
            until("one left out") { sees("1 of 2 files") }
            type("Only the readme")
            shot("git-commit")
            tap("Commit 1 file")
            until("the commit") { repo.git("log", "-1", "--format=%s") == "Only the readme" }
            assertEquals("README.md", repo.git("show", "--name-only", "--format=", "HEAD"))
            until("a word about it") { toasts.isNotEmpty() }

            // A hook that says no: the message and the choice come back.
            val hook = File(repo.folder, ".git/hooks/pre-commit").also { it.writeText("#!/bin/sh\necho no >&2\nexit 1\n"); it.setExecutable(true) }
            git(target); until("the change") { sees("1 file") }
            tap("Commit"); until("the file") { sees("new.txt") }
            type("Will not work"); toasts.clear(); tap("Commit changes")
            until("it comes back") { toasts.isNotEmpty() && sees("Will not work") }
            hook.delete()

            // Without a message, on a branch of its own, which becomes the thread's.
            toasts.clear()
            type("On its own branch"); tap("Commit on a new branch")
            until("the branch") { repo.git("branch", "--show-current") != "main" }
            until("the commit there") { repo.git("status", "--porcelain").isEmpty() }
            val branch = repo.git("branch", "--show-current")
            until("the thread knows") { host.shell.value.threads[thread]?.branch == branch }

            // Pushing the shared branch asks first.
            repo.git("switch", "main")
            git(target); until("one ahead") { sees("1 commit ahead") }
            tap("Push")
            until("the question") { sees("Push straight to main?") }
            shot("git-default")
            tap("Go on with main")
            until("the push") { sh(repo.origin, "git", "log", "-1", "--format=%s", "main") == "Only the readme" }

            // Somebody else pushes, and it is pulled.
            val other = File(repo.top, "other")
            sh(repo.top, "git", "clone", repo.origin.path, other.path)
            sh(other, "git", "config", "user.email", "o@example.com"); sh(other, "git", "config", "user.name", "O")
            File(other, "theirs.txt").writeText("x\n"); sh(other, "git", "add", "."); sh(other, "git", "commit", "-m", "Theirs"); sh(other, "git", "push")
            // The server looks at the remote now and then. Here it is done at once.
            repo.git("fetch")
            git(target); tap("Reload"); until("one behind", 90_000) { sees("1 commit behind") }
            toasts.clear(); tap("Pull")
            until("theirs") { File(repo.folder, "theirs.txt").exists() }
            until("a word about it") { toasts.any { "Pulled" in it } }

            // Branches.
            git(target); tap("Branches and worktrees")
            until("the branches") { sees(branch) }
            type("from the phone"); tap("Create here")
            until("the new branch") { repo.git("branch", "--show-current") == "from-the-phone" }
            until("the thread knows") { host.shell.value.threads[thread]?.branch == "from-the-phone" }
            git(target); tap("Branches and worktrees"); until("the branches") { sees("main") }
            tap("main"); until("back on main") { repo.git("branch", "--show-current") == "main" }
            git(target); tap("Branches and worktrees"); until("the branches") { sees("main") }
            type("apart"); tap("In a worktree")
            until("the worktree") { host.shell.value.threads[thread]?.worktreePath != null }
            val apart = worktree(project, thread, repo.folder)
            assertEquals("apart", sh(apart, "git", "branch", "--show-current"))
            git(target); tap("Branches and worktrees")
            until("it is taken") { sees("Checked out in another worktree") }

            // A pull request is linked by its address.
            git(target); tap("Link a pull request")
            type("https://github.com/octocat/Hello-World/pull/1"); tap("Link")
            until("the link") { host.shell.value.threads[thread]?.pullRequests.orEmpty().any { it.number == 1 } || sees("could not") }
            git(target); until("it is listed") { sees("#1") }
            tap("Show changes"); assertTrue(opened.last() is Route.Review)

            // Without the right to change source control everything stays visible.
            val scopes = EnvironmentConnection::class.java.getDeclaredField("_scopes").apply { isAccessible = true }.get(host) as MutableStateFlow<Set<String>?>
            val all = scopes.value
            scopes.value = setOf("orchestration:read", "orchestration:operate")
            File(repo.folder, "README.md").appendText("three\n")
            git(target); until("the reason") { sees("This phone may not change Git on") }
            assertTrue(sees("Commit"))
            assertFalse(canTap("Commit"))
            scopes.value = all
        }
    }
}

/** Merge back. */
class ForkStageLiveTest : StageTest() {
    @Test
    fun `a fork gives its work back`() {
        val repo = Repo().also { folders += it.top }
        val project = stage.addProject(host, repo.folder, "Vita stage fork").also { projects += it }
        val source = stage.launch(host, project)
        val fork = UUID.randomUUID().toString().also { stage.made += it }
        with(stage) {
            val run = wait { host.thread(source).first { it.live && it.runs.isNotEmpty() } }.runs.last().id
            wait { host.dispatch("thread.fork") { put("createdBy", "user"); put("creationSource", "mobile"); put("sourceThreadId", source); put("targetThreadId", fork); putJsonObject("sourcePoint") { put("type", "run"); put("runId", run) } } }
            until("the fork") { fork in host.shell.value.threads }
            thread(host, fork)
            until("the box") { hasMessageField() }
            type("Something new"); tap("Send")
            wait { host.thread(fork).first { state -> state.live && state.runs.any { it.ordinal > 0 && it.status == "completed" } && state.runs.none { it.unfinished } && state.messages.any { it.text == "Something new" } } }
            show { }
            sheet { close -> GitSheet(GitTarget(host, repo.folder.path, fork, project), close) }
            tap("Report back to the first thread")
            until("the source opens") { (opened.lastOrNull() as? Route.Thread)?.threadId == source }
            wait { host.thread(source).first { it.live } }
        }
    }
}

/** A project that is a folder of several repositories. */
class RepositoriesStageLiveTest : StageTest() {
    @Test
    fun `a folder of several repositories`() {
        val top = java.nio.file.Files.createTempDirectory("vita").toFile().canonicalFile.also { folders += it }
        listOf("alpha", "beta").forEach { name ->
            File(top, name).mkdirs()
            fun git(vararg a: String) = sh(File(top, name), "git", *a)
            git("init", "-b", "main"); git("config", "user.email", "a@example.com"); git("config", "user.name", "A")
            File(top, "$name/a.txt").writeText("a\n"); git("add", "."); git("commit", "-m", "First")
        }
        val project = stage.addProject(host, top, "Vita stage many").also { projects += it }
        with(stage) {
            wait { trackedRepositories(host, project) }
            // A task in worktrees takes the chosen ones.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the place") { sees("Folder: The project folder") }
            tap("Folder:", exact = false); tap("New worktree")
            until("the choice") { sees("Repositories") && sees("alpha") && sees("beta") }
            assertTrue(sees("Each repository starts from its own default branch."))
            shot("repositories")
            tap("beta"); tap("Done"); turn(700)
            type("Only in alpha"); tap("Send")
            until("it starts", 40_000) { opened.lastOrNull() is Route.Thread }
            val thread = (opened.last() as Route.Thread).threadId.also { made += it }
            until("its folder", 40_000) { host.shell.value.threads[thread]?.worktreePath != null }
            val cwd = worktree(project, thread, top, "alpha").path
            assertTrue(File(cwd, "alpha/a.txt").exists())
            wait { host.thread(thread).first { state -> state.live && state.runs.isNotEmpty() && state.runs.none { it.unfinished } } }
            show { }
            sheet { close -> GitSheet(GitTarget(host, cwd, thread, project), close) }
            until("the repositories") { sees("Other repositories") && sees("alpha") }
            if (sees("Show 1 more")) tap("Show 1 more")
            tap("beta")
            until("beta joins", 40_000) { File(cwd, "beta/a.txt").exists() }
            val file = File(cwd, "alpha/a.txt")
            val original = file.readText()
            try {
                file.appendText("b\n")
                tap("alpha"); until("its own sheet") { words().count { it == "alpha" } >= 2 }
            } finally {
                file.writeText(original)
            }
        }
    }
}
