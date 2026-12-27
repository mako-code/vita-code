package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.IssueFilters
import dev.mako.vita.protocol.review.IssueScope
import dev.mako.vita.protocol.review.PullListControls
import dev.mako.vita.protocol.review.Repository
import dev.mako.vita.protocol.review.RepositoryChoice
import dev.mako.vita.protocol.review.pullListInput
import dev.mako.vita.protocol.review.repositoriesOf
import dev.mako.vita.protocol.review.repositoryKey
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which repositories the list of pull requests looks at. */
class RepositoriesTest {
    private fun project(id: String, key: String?, name: String? = null, copy: String? = null) = ProjectShell(
        id, id, workspaceRoot = "/$id", createdAt = 1,
        repositoryIdentity = key?.let { RepositoryIdentity(it, displayName = name, origin = copy?.let { one -> RepositoryIdentity.Origin("github.com/$one", one) }) },
    )

    private val shop = project("shop", "github.com/sam/shop", "sam/Shop")
    private val site = project("site", "github.com/sam/site")
    private val work = project("work", "github.com/acme/app", "acme/app")
    private val fork = project("fork", "github.com/upstream/tool", "upstream/tool", copy = "sam/tool")
    private val all = listOf(shop, site, work, fork)
    private fun named(name: String) = repositoriesOf(all).first { it.name.equals(name, true) }

    @Test
    fun `they come from the projects, by owner, and a fork names the user's own copy`() {
        val found = repositoriesOf(all + project("again", "github.com/SAM/shop") + project("notes", null))
        assertEquals(listOf("acme/app", "sam/Shop", "sam/site", "upstream/tool"), found.map { "${it.owner}/${it.name}" })
        assertEquals(listOf(null, null, null, "sam/tool"), found.map { it.copy })
    }

    @Test
    fun `one can be left out alone, and whatever joins its owner later is there`() {
        val choice = RepositoryChoice().toggled(named("tool"))
        assertFalse(choice.shows("github.com/upstream/tool"))
        assertTrue(choice.shows("github.com/upstream/other"))
        assertEquals(RepositoryChoice(), choice.toggled(named("tool")))
        assertTrue(RepositoryChoice().everything)
        assertFalse(choice.everything)
    }

    @Test
    fun `an owner goes and comes as a whole, and one of theirs can stay`() {
        val known = repositoriesOf(all)
        val without = RepositoryChoice().toggledOwner("github.com/sam", known)
        assertFalse(without.shows("github.com/sam/shop"))
        assertFalse("also what joins later", without.shows("github.com/sam/new"))
        assertTrue(without.shows("github.com/acme/app"))
        val one = without.toggled(named("shop"))
        assertTrue(one.shows("github.com/sam/shop"))
        assertFalse(one.shows("github.com/sam/site"))
        assertEquals("and goes again", without, one.toggled(named("shop")))
        assertEquals("some are shown, so a touch on the owner shows all", RepositoryChoice(), one.toggledOwner("github.com/sam", known))
        val part = RepositoryChoice().toggled(named("site"))
        assertEquals(RepositoryChoice(), part.toggledOwner("github.com/sam", known))
    }

    @Test
    fun `a computer is only asked about what is looked at`() {
        assertNull(RepositoryChoice().projectsOf(all))
        val choice = RepositoryChoice().toggled(named("tool"))
        assertEquals(listOf("shop", "site", "work"), choice.projectsOf(all))
        assertEquals("one that watches other folders may hold more", listOf("fork"), choice.projectsOf(listOf(fork.copy(trackedFolders = listOf(TrackedFolder("/other"))))))
        assertEquals("nobody knows yet what it is", listOf("notes"), choice.projectsOf(listOf(project("notes", null))))
        assertEquals(emptyList<String>(), choice.projectsOf(listOf(fork)))
        assertEquals(listOf("fork"), choice.leftOutOf(all + project("notes", null)))
        assertEquals(emptyList<String>(), choice.leftOutOf(listOf(fork.copy(trackedFolders = listOf(TrackedFolder("/other"))))))
        assertEquals("[\"fork\"]", IssueFilters().input("", without = listOf("fork"))["excludeProjectIds"].toString())
        assertNull(IssueFilters(projectId = "shop").input("", without = listOf("fork"))["excludeProjectIds"])
        assertNull("longer than a computer takes", choice.projectsOf(List(101) { project("p$it", "github.com/sam/p$it") }))
        val asked = pullListInput(PullListControls(), "", listOf("shop", "work"))
        assertEquals("[\"shop\",\"work\"]", asked["projectIds"].toString())
        assertNull(pullListInput(PullListControls(), "")["projectIds"])
        assertNull("one project alone says it all", pullListInput(PullListControls(projectId = "shop"), "", listOf("work"))["projectIds"])
    }

    @Test
    fun `nobody reads on in what is left out, and it can still be chosen again`() {
        val choice = RepositoryChoice().toggled(named("tool"))
        assertFalse(choice.readsOn("github.com upstream/tool"))
        assertFalse(choice.readsOn("github.com github.com/upstream/tool"))
        assertTrue(choice.readsOn("github.com sam/shop"))
        assertTrue("a team", choice.readsOn("linear.app OPS"))
        assertEquals("nothing else tells of it", listOf("tool"), repositoriesOf(emptyList(), choice.named).map { it.name })
        assertEquals("as it is written", "Tool", repositoriesOf(emptyList(), listOf("github.com/upstream/tool" to "upstream/Tool") + choice.named).single().name)
    }

    @Test
    fun `trouble with one that is left out is nobody's`() {
        val choice = RepositoryChoice().toggled(named("shop"))
        val known = repositoriesOf(all)
        assertTrue(choice.hushes("sam/shop could not be read.", known))
        assertFalse("another one that begins the same", choice.hushes("sam/shop-old could not be read.", known))
        assertFalse(choice.hushes("sam/site could not be read.", known))
        assertFalse(RepositoryChoice().hushes("sam/shop could not be read.", known))
    }

    @Test
    fun `a pull request is known by its repository, also behind another name of its host`() {
        assertEquals("github.com/sam/shop", repositoryKey("github.com", "sam/Shop", shop))
        assertEquals("gh-work/acme/app", repositoryKey("github.com", "acme/app", project("w", "gh-work/acme/app")))
        assertEquals("of another folder of the project", "github.com/acme/tools", repositoryKey("github.com", "acme/tools", work))
        assertEquals("github.com/acme/app", IssueScope("work", "github", "github.com", "acme/App").repositoryKey(work))
        assertNull("a team's tracker knows no repositories", IssueScope("work", "linear", "linear.app", "OPS").repositoryKey(work))
        val seen = repositoriesOf(all, listOf("github.com/acme/tools" to "acme/tools", "github.com/sam/shop" to "sam/shop"))
        assertEquals(5, seen.size)
        assertEquals(Repository("github.com/acme/tools", "acme", "tools"), seen.first { it.name == "tools" })
    }
}
