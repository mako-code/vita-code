package dev.mako.vita.code.composer

import dev.mako.vita.code.data.OutgoingMessage
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.ModelSelection
import dev.mako.vita.protocol.TaskPlace
import dev.mako.vita.protocol.review.parsePullLink
import java.io.File
import java.util.UUID
import kotlinx.coroutines.flow.first
import org.junit.Test

/** Read-only on GitHub. VITA_TEST_PULL_REQUEST can point at a public PR on a test repository. */
class GitHubStageLiveTest : StageTest() {
    @Test
    fun `finds, clones and works on a pull request`() {
        val url = System.getenv("VITA_TEST_PULL_REQUEST") ?: "https://github.com/octocat/Hello-World/pull/1"
        val pull = requireNotNull(parsePullLink(url))
        require(pull.host == "github.com")
        val owner = pull.repository.substringBefore('/')
        val name = pull.repository.substringAfter('/')
        val number = "#${pull.number}"
        val top = java.nio.file.Files.createTempDirectory("vita").toFile().canonicalFile.also { folders += it }
        with(stage) {
            val existing = host.shell.value.projects.keys.toSet()
            val destination = File(top, "checkout")
            show { AddProjectScreen(Route.AddProject(host.id)) }
            until("GitHub") { sees("Browse GitHub repositories") }
            tap("Browse GitHub repositories"); type("$owner/no-such-repository-here"); tap("Continue")
            until("repository not found", 40_000) { sees("was not found") || sees("Could not find") }
            type(pull.repository); tap("Continue")
            until("where to put it", 40_000) { sees("Clone $name") }
            type(destination.path); tap("Clone project")
            until("a new task") { opened.lastOrNull() is Route.NewThread }
            val project = checkNotNull((opened.last() as Route.NewThread).projectId)
            check(project !in existing)
            until("our clone", 60_000) {
                val cwd = host.shell.value.projects[project]?.workspaceRoot ?: return@until false
                File(cwd).canonicalFile == destination && File(destination, ".git").isDirectory
            }
            projects += project
            check(sh(destination, "git", "rev-parse", "--verify", "HEAD").isNotBlank())

            // Its pull requests are at hand by number and by word.
            show { NewThreadScreen(Route.NewThread(host.id, project)) }
            until("the project branch") { sees("Branch: The project folder, on ") && sees("What should happen?") }
            until("the repository is known", 40_000) { host.shell.value.projects[project]?.repositoryIdentity != null }
            type("Look at $number")
            until("the requested pull request", 40_000) {
                words().any { it.startsWith(number) && it.length > number.length && !it[number.length].isDigit() }
            }
            type("Look at #zzzz-nothing"); until("none", 40_000) { sees("No matching pull requests.") }

            // A task on a pull request gets that request's worktree.
            val thread = UUID.randomUUID().toString().also { made += it }
            val message = OutgoingMessage(
                text = "Look at it", model = ModelSelection("devReplay", "showcase"), runtimeMode = "full-access",
                place = TaskPlace(host.id, project, pullRequest = "https://github.com/${pull.repository}/pull/${pull.number}"),
            )
            wait { graph.outbox.send(host.id, thread, message) }
            until("it went", 90_000) { graph.outbox.entries.value.isEmpty() }
            until("its worktree", 60_000) { host.shell.value.threads[thread]?.worktreePath != null }
            worktree(project, thread, destination)
            wait { host.thread(thread).first { state -> state.live && state.runs.isNotEmpty() && state.runs.none { it.unfinished } } }
        }
    }
}
