package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProjectGroupsTest {
    private val shop = RepositoryIdentity("github.com/acme/shop", rootPath = "/work/shop", displayName = "acme/shop", name = "shop")

    private fun checkout(environment: String, id: String, folder: String, repository: RepositoryIdentity? = shop, title: String = "shop", updated: Long = 1, archived: Long? = null) =
        ProjectMember(environment, ProjectShell(id = id, title = title, workspaceRoot = folder, repositoryIdentity = repository, createdAt = 1, updatedAt = updated, archivedAt = archived))

    @Test
    fun `clones on two computers are one project, unless they are kept apart`() {
        val all = listOf(checkout("a", "1", "/work/shop"), checkout("b", "2", "/home/shop", shop.copy(rootPath = "/home/shop")))
        assertEquals(listOf("acme/shop"), projectGroups(all, ProjectGroupMode.Repository).map { it.label })
        assertEquals(2, projectGroups(all, ProjectGroupMode.Repository).single().members.size)
        assertEquals(2, projectGroups(all, ProjectGroupMode.Separate).size)
    }

    @Test
    fun `folders inside a repository are only apart when grouping by path`() {
        val all = listOf(checkout("a", "1", "/work/shop"), checkout("a", "2", "/work/shop/api", title = "api"), checkout("a", "3", "/work/shop-old", title = "old"))
        assertEquals(1, projectGroups(all, ProjectGroupMode.Repository).size)
        val byPath = projectGroups(all, ProjectGroupMode.RepositoryPath)
        assertEquals(setOf("github.com/acme/shop", "github.com/acme/shop::api"), byPath.map { it.key }.toSet())
    }

    @Test
    fun `a folder inside a repository keeps its own name on several computers`() {
        val there = shop.copy(rootPath = "/home/shop")
        fun label(vararg all: ProjectMember) = projectGroups(all.toList(), ProjectGroupMode.RepositoryPath).single().label
        assertEquals("api", label(checkout("a", "1", "/work/shop/api", title = "api"), checkout("b", "2", "/home/shop/api", there, title = "Api")))
        // Also when the folder is called as the repository is.
        assertEquals("shop", label(checkout("a", "1", "/work/shop/shop"), checkout("b", "2", "/home/shop/shop", there)))
        val renamed = checkout("b", "2", "/home/shop/api", there, title = "Server").let { it.copy(project = it.project.copy(hasCustomTitle = true)) }
        assertEquals("Server", label(checkout("a", "1", "/work/shop/api", title = "api"), renamed))
    }

    @Test
    fun `a folder added twice counts once, as the newer entry`() {
        val group = projectGroups(listOf(checkout("a", "1", "/work/shop"), checkout("a", "2", "/work/shop/", updated = 5)), ProjectGroupMode.Repository).single()
        assertEquals(listOf("2"), group.members.map { it.project.id })
    }

    @Test
    fun `a group is archived only when every checkout is, and an open one speaks for it`() {
        val mixed = projectGroups(listOf(checkout("a", "1", "/work/shop", archived = 3), checkout("b", "2", "/work/shop")), ProjectGroupMode.Repository).single()
        assertFalse(mixed.archived)
        assertEquals("2", mixed.representative.project.id)
        assertTrue(projectGroups(listOf(checkout("a", "1", "/work/shop", archived = 3)), ProjectGroupMode.Repository).single().archived)
    }

    @Test
    fun `Windows folders compare without case and slashes`() {
        assertEquals(comparablePath("C:\\Work\\Shop\\"), comparablePath("c:/work/shop"))
        assertEquals("c:\\", comparablePath("C:"))
        assertFalse(comparablePath("/Work") == comparablePath("/work"))
        assertEquals("/", comparablePath("/"))
    }
}
