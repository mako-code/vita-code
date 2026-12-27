package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Link
import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.str
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.awaitCancellation
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.robolectric.annotation.Config

private fun providers(host: String = "github.com") = json("""
    {"sourceControlProviders":[
        {"kind":"github","label":"GitHub","status":"available","auth":{"status":"authenticated",
          "account":{"_tag":"Some","value":"sam"},"host":{"_tag":"Some","value":"$host"}}},
        {"kind":"gitlab","label":"GitLab","status":"missing","installHint":"A very long command that has no place in this row","auth":{"status":"unknown"}}
    ]}
""")

internal class RepositoryPickerTest : StandInTest() {
    @Test fun `browse, filter locally and confirm the destination before a clone`() = with(stage) {
        var discovery = 0
        mac.answers["server.discoverSourceControl"] = {
            if (++discovery == 1) throw Refusal("DiscoveryError", "Unavailable")
            providers()
        }
        mac.answers["sourceControl.lookupRepository"] = { params ->
            val path = params["repository"].str()
            json("""{"nameWithOwner":"$path","url":"https://github.com/$path"}""")
        }
        mac.answers["filesystem.browse"] = { json("""{"entries":[]}""") }
        val loaded = mutableListOf<Int>()
        val source = RepositorySource { login, token, page ->
            assertEquals("sam", login)
            assertNull(token)
            loaded += page
            when (page) {
                1 -> RepositoryPage(listOf(GitHubRepository("sam/mountain"), GitHubRepository("sam/coast", fork = true)), more = true)
                else -> RepositoryPage(listOf(GitHubRepository("sam/coast"), GitHubRepository("sam/old-town", archived = true)))
            }
        }
        show { AddProjectScreen(Route.AddProject(host.id), source) }
        tap("Try again")
        until("the source and its setup") { sees("GitHub") && sees("Set up code hosts") }
        assertFalse(sees("long command"))
        assertTrue(loaded.isEmpty())
        shot("project-sources")
        tap("Browse GitHub repositories")
        until("repository list") { sees("sam/coast") }
        shot("project-github")
        type("mount")
        assertTrue(sees("sam/mountain") && !sees("sam/coast"))
        type("OLD")
        assertTrue(sees("No matches"))
        assertEquals(listOf(1), loaded)
        tap("Load more repositories")
        until("the next page is filtered too") { sees("sam/old-town") }
        assertEquals(listOf(1, 2), loaded)
        tap("Clear search")
        assertEquals(1, words().count { it == "sam/coast" })
        tap("sam/old-town")
        until("the destination") { sees("Clone old-town") }
        assertEquals("sam/old-town", mac.asked("sourceControl.lookupRepository").single()["repository"].str())
        assertTrue(mac.asked("sourceControl.cloneRepository").isEmpty() && mac.asked("projectClone.start").isEmpty())
        shot("project-destination")
        pressBack()
        until("the owner and name can be entered instead") { sees("Search or enter owner/name") }
        type("https://github.com/team/work.git")
        tap("Continue")
        until("pasted address") { sees("Clone work") }
        assertEquals("team/work", mac.asked("sourceControl.lookupRepository").last()["repository"].str())
    }
}

internal class RepositoryAccessTest : StandInTest() {
    @Test fun `an optional token is forgotten on leaving and never sent to the computer`() = with(stage) {
        mac.answers["server.discoverSourceControl"] = { providers() }
        val access = mutableListOf<Boolean>()
        val source = RepositorySource { _, token, _ ->
            access += (token != null)
            when (token) {
                null -> RepositoryPage(listOf(GitHubRepository("sam/public")))
                "example" -> RepositoryPage(listOf(GitHubRepository("team/work", restricted = true)))
                else -> RepositoryPage(failure = RepositoryFailure.Access)
            }
        }
        show { AddProjectScreen(Route.AddProject(host.id), source) }
        tap("Browse GitHub repositories")
        tap("Include private repos")
        shot("project-private")
        type("wrong", "GitHub access token")
        tap("Load repositories")
        tap("Change token")
        type("example", "GitHub access token")
        tap("Load repositories")
        until("private repositories") { sees("team/work") && sees("Private repository") && !sees("sam/public") }
        shot("project-team")
        pressBack()
        tap("Browse GitHub repositories")
        until("the public list") { sees("sam/public") && !sees("team/work") }
        assertEquals(listOf(false, true, true, false), access)
        assertFalse(mac.calls.any { "example" in it.payload.toString() || "wrong" in it.payload.toString() })
    }
}

internal class RepositoryBackTest : StandInTest() {
    @Test fun `Back cancels both a list and a lookup, a different host gets neither`() = with(stage) {
        val wait = CountDownLatch(1)
        val returned = CountDownLatch(1)
        var cancelled = false
        mac.answers["server.discoverSourceControl"] = { providers() }
        mac.answers["sourceControl.lookupRepository"] = {
            try {
                wait.await(10, TimeUnit.SECONDS)
                json("""{"nameWithOwner":"sam/late","url":"https://github.com/sam/late"}""")
            } finally { returned.countDown() }
        }
        val source = RepositorySource { _, _, _ ->
            try { awaitCancellation() } finally { cancelled = true }
        }
        show { AddProjectScreen(Route.AddProject(host.id), source) }
        tap("Browse GitHub repositories")
        type("sam/late")
        tap("Continue", settle = false)
        until("request") { mac.asked("sourceControl.lookupRepository").isNotEmpty() }
        mac.answers["server.discoverSourceControl"] = { providers("git.internal") }
        try {
            pressBack()
            assertTrue(cancelled)
        } finally { wait.countDown() }
        until("returned") { returned.count == 0L && sees("GitHub") }
        tap("GitHub")
        assertTrue(words().toString(), sees("owner/name") && !sees("Search or enter") && !sees("Clone late") && !sees("Include private repos"))
        assertFalse(canTap("Continue"))
        type("team/project")
        assertTrue(canTap("Continue"))
    }
}

@Config(qualifiers = "w320dp-h426dp-xhdpi")
internal class ShortRepositoryTest : StandInTest() {
    @Test fun `a long rejection still leaves room to edit and try again`() = with(stage) {
        mac.answers["server.discoverSourceControl"] = { providers("git.internal") }
        mac.answers["sourceControl.lookupRepository"] = { throw Refusal("LookupError", "This repository cannot be opened. ".repeat(120)) }
        show { AddProjectScreen(Route.AddProject(host.id), RepositorySource { _, _, _ -> error("enterprise host") }) }
        tap("GitHub")
        type("sam/wrong")
        tap("Continue")
        until("the error") { sees("This repository cannot be opened") }
        shot("project-rejection")
        assertTrue(words().toString(), whole("Continue") && place("sam/wrong").height > 0)
        type("sam/right")
        assertFalse(sees("This repository cannot be opened"))
        assertTrue(canTap("Continue"))
    }
}

internal abstract class NewProjectScenario : StandInTest() {
    protected fun chooseGitHub() = with(stage) {
        mac.config = json("""{"newProjectsRoot":"/work","settings":{}}""")
        mac.answers["server.discoverSourceControl"] = { providers() }
        mac.answers["projects.createNew"] = { json("""{"projectId":"p","workspaceRoot":"/work/My app"}""") }
        show { AddProjectScreen(Route.AddProject(host.id)) }
        tap("New project")
        type("My app")
        tap("On GitHub")
    }
}

internal class CreateProjectTest : NewProjectScenario() {
    @Test fun `publishing is private, names the account and opens the project once even on a partial failure`() = with(stage) {
        chooseGitHub()
        mac.answers["sourceControl.publishRepository"] = { json("""{"status":"remote_added"}""") }
        tap("Create project")
        until("the local project opens") { opened.isNotEmpty() }
        assertEquals("p", (opened.single() as Route.NewThread).projectId)
        assertEquals("My app", mac.asked("projects.createNew").single()["name"].str())
        val publish = mac.asked("sourceControl.publishRepository").single()
        assertEquals("github.com", publish["expectedHost"].str())
        assertEquals("private", publish["visibility"].str())
        assertEquals("sam/My-app", publish["repository"].str())
        assertEquals("/work/My app", publish["cwd"].str())
        assertTrue(toasts.any { "didn’t confirm" in it })
    }
}

internal class ProjectHostChangeTest : NewProjectScenario() {
    @Test fun `a different host requires a new choice and creation can continue without publishing`() = with(stage) {
        chooseGitHub()
        mac.answers["server.discoverSourceControl"] = { providers("work.test") }
        mac.config = json("""{"newProjectsRoot":"/work","settings":{"offeredSourceControlProviders":{"github":true}}}""")
        until("account choice required") { sees("no longer available") && sees("On GitHub") }
        assertFalse(canTap("Create project"))
        assertTrue(states().any { "work.test" in it })
        turn(500)
        shot("project-account-changed")
        tap("No repository")
        tap("Create project")
        until("the local project opens") { opened.isNotEmpty() }
        assertTrue(mac.asked("sourceControl.publishRepository").isEmpty())
    }
}

internal class ProjectAccountChangeTest : NewProjectScenario() {
    @Test fun `losing a provider during local creation prevents publishing`() = with(stage) {
        chooseGitHub()
        val ready = CountDownLatch(1)
        mac.answers["projects.createNew"] = {
            check(ready.await(12, TimeUnit.SECONDS))
            json("""{"projectId":"p","workspaceRoot":"/work/My app"}""")
        }
        try {
            tap("Create project")
            until("busy") { sees("Creating") }
            assertFalse(canTap("No repository"))
            mac.config = json("""{"newProjectsRoot":"/work","settings":{"offeredSourceControlProviders":{"github":false}}}""")
            until("the account is withdrawn") { sees("no longer available") }
        } finally {
            ready.countDown()
        }
        until("opens without another attempt") { opened.isNotEmpty() }
        assertEquals(1, mac.asked("projects.createNew").size)
        assertTrue(mac.asked("sourceControl.publishRepository").isEmpty())
        assertTrue(toasts.any { "didn’t confirm" in it })
    }
}

internal class CloneAddressTest : StandInTest() {
    @Test fun `a credential stays off the computer and out of the preview`() = with(stage) {
        show { AddProjectScreen(Route.AddProject(host.id)) }
        tap("Git address")
        type("https://example:secret@github.com/sam/work.git")
        assertTrue(sees("includes sign-in details"))
        assertFalse(canTap("Continue"))
        assertEquals(1, words().count { "secret" in it })
        assertTrue(containsSignIn("https://agent@forge.test/local/project"))
        assertTrue(containsSignIn("ssh://git:example@forge.test/local/project"))
        assertFalse(containsSignIn("file:///work/@team/tool"))
        assertFalse(containsSignIn("ssh://git@work.test/sam/tool"))
        type("git@github.com:sam/work.git")
        tap("Continue")
        until("the SSH source is intact") { sees("Clone work") }
        assertTrue(sees("git@github.com:sam/work.git"))
        assertTrue(mac.asked("sourceControl.cloneRepository").isEmpty())
    }
}

internal class CloneAddressBackTest : StandInTest() {
    @Test fun `going back from the destination keeps the address for a correction`() = with(stage) {
        show { AddProjectScreen(Route.AddProject(host.id)) }
        tap("Git address")
        type("https://git.example/sam/wrok.git")
        tap("Continue")
        until("the destination") { sees("Clone wrok") }
        pressBack()
        until("the address again") { sees("https://git.example/sam/wrok.git") && canTap("Continue") }
        type("https://git.example/sam/work.git")
        tap("Continue")
        until("the corrected one") { sees("Clone work") }
    }
}

internal class LinkedCloneTest : StandInTest() {
    private val link = "https://github.com/team/work"

    @Test fun `a linked repository waits for the sign-in check and then clones with the account`() = with(stage) {
        val ready = CountDownLatch(1)
        mac.answers["server.discoverSourceControl"] = { ready.await(10, TimeUnit.SECONDS); providers() }
        try {
            show { AddProjectScreen(Route.AddProject(host.id, link)) }
            until("the check") { mac.asked("server.discoverSourceControl").isNotEmpty() && sees("Looking…") }
            assertFalse(canTap("Looking…") || sees("Clone project"))
        } finally { ready.countDown() }
        until("the way to clone") { canTap("Clone project") }
        tap("Clone project")
        until("the request") { mac.asked("sourceControl.cloneRepository").isNotEmpty() }
        val asked = mac.asked("sourceControl.cloneRepository").single()
        assertEquals("github", asked["provider"].str())
        assertEquals("team/work", asked["repository"].str())
        assertNull(asked["remoteUrl"])
    }

    @Test fun `a check that fails still lets a public repository clone`() = with(stage) {
        mac.answers["server.discoverSourceControl"] = { throw Refusal("DiscoveryError", "Unavailable") }
        show { AddProjectScreen(Route.AddProject(host.id, link)) }
        until("the way to clone") { canTap("Clone project") }
        tap("Clone project")
        until("the request") { mac.asked("sourceControl.cloneRepository").isNotEmpty() }
        assertEquals(link, mac.asked("sourceControl.cloneRepository").single()["remoteUrl"].str())
    }
}

internal class LinkedComputerTest : StandInTest() {
    /** Opens a link while neither of two computers is there. After [act] the second one connects first. */
    private fun waiting(act: Stage.(first: String, second: String) -> Unit) = StandInMac(id = "attic", label = "Attic Mac").use { other ->
        with(stage) {
            val second = connect(other)
            until("both names") { host.saved.label != second.saved.label }
            for (one in listOf(host, second)) pretend<Link>(one, "_link") { Link.Connecting }
            show { AddProjectScreen(Route.AddProject(repository = "https://github.com/team/work")) }
            until("the first one") { sees("On ${host.saved.label}") }
            act(host.saved.label, second.saved.label)
            pretend<Link>(second, "_link") { Link.Online }
            turn(1_000)
        }
    }

    @Test fun `without a choice the first computer that connects is taken`() = waiting { _, _ -> }.also {
        assertTrue(stage.words().toString(), stage.sees("On Attic Mac"))
    }

    @Test fun `picking the computer that is already shown holds when another one connects first`() = waiting { first, _ ->
        tap("On $first")
        until("the choice of computers") { sees("Which computer") }
        tap(first)
        until("the page again") { !sheets.open }
    }.also {
        assertTrue(stage.words().toString(), stage.sees("On ${host.saved.label}") && !stage.sees("On Attic Mac"))
    }

    @Test fun `a typed path stays with the computer it was typed for`() = waiting { _, _ ->
        type("~/mine/work")
    }.also {
        assertTrue(stage.words().toString(), stage.sees("~/mine/work") && stage.sees("On ${host.saved.label}"))
    }
}

/** What the field of the picker takes for a repository on its own host. */
internal class RepositoryInputTest {
    private fun check(host: String?, vararg expected: Pair<String, String?>) =
        expected.forEach { (typed, path) -> assertEquals("$typed on $host", path, repositoryInput(typed, host)) }

    @Test fun `GitHub addresses with and without a scheme name the same repository`() = check(
        "github.com",
        "owner/name" to "owner/name",
        "https://github.com/owner/name.git" to "owner/name",
        "github.com/owner/name" to "owner/name",
        " www.GitHub.com/owner/name.git " to "owner/name",
        "github.com/owner/name/tree/main" to "owner/name",
        "git@github.com:owner/name.git" to "owner/name",
        "ssh://git@github.com/owner/name.git" to "owner/name",
        "github.com/owner" to null,
        "git@github.com:owner" to null,
        "git@github.com:../name" to null,
    )

    @Test fun `an address on another host is never taken for this one`() {
        check("github.com", "gitlab.com/owner/name" to null, "git@gitlab.com:owner/name.git" to null, "https://gitlab.com/owner/name" to null, "git@github.com.example:owner/name" to null)
        check("gitlab.com", "github.com/owner/name" to null, "git@github.com:owner/name.git" to null)
        check(null, "git@github.com:owner/name.git" to null, "owner/name" to "owner/name")
    }

    @Test fun `GitLab keeps its nested groups`() = check(
        "gitlab.com",
        "group/sub/name" to "group/sub/name",
        "my.group/sub/name" to "my.group/sub/name",
        "gitlab.com/group/sub/name" to "group/sub/name",
        "gitlab.com/group/sub/name/-/issues/3" to "group/sub/name",
        "git@gitlab.com:group/sub/name.git" to "group/sub/name",
    )

    @Test fun `a host of one's own works too`() = check(
        "git.internal",
        "git.internal/team/work" to "team/work",
        "git@git.internal:team/work.git" to "team/work",
        "ssh://git@git.internal:2222/team/work.git" to "team/work",
        "git@other.internal:team/work.git" to null,
    )
}
