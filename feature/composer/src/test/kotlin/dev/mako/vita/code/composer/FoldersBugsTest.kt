package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import androidx.compose.runtime.mutableStateOf
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

internal class FoldersBugsTest : WritingTest() {
    @Test
    fun `a long error leaves the missing folder choices reachable`() = with(stage) {
        mac.answers["threads.moveWorkspace"] = { throw Refusal("OrchestrationDispatchError", "Cannot move this thread. ".repeat(120)) }
        var checked = false
        show { DockCard { MissingFolderCard(host, "t", "/gone", true) { checked = true } } }
        tap("Work without one")
        until("the error") { sees("Cannot move") }
        readCard()
        assertTrue(whole("Choose another folder") && whole("Work without one") && whole("Check again"))
        tap("Check again")
        assertTrue(checked)
    }
}

internal class FolderNamesBugsTest : WritingTest() {
    @Test
    fun `folder names can be distinguished by their last letters`() = with(stage) {
        val name = "directory-".repeat(10)
        mac.answers["filesystem.browse"] = { json("""{"parentPath":"/","entries":[{"name":"short","fullPath":"/short"},{"name":"${name}a","fullPath":"/${name}a"},{"name":"${name}b","fullPath":"/${name}b"}]}""") }
        show { FolderBrowser(host, "/", {}) }
        until("both folders") { sees("${name}b") }
        assertTrue(lies("${name}a").height > lies("short").height)
    }
}

internal class FolderRecoveryTest : WritingTest() {
    @Test
    fun `a failed browse can be retried without seeing rows from the last folder`() = with(stage) {
        val path = mutableStateOf("/first/")
        mac.answers["filesystem.browse"] = { json("""{"parentPath":"/first","entries":[{"name":"old","fullPath":"/first/old"}]}""") }
        show { FolderBrowser(host, path.value, { path.value = it }) }
        until("first folder") { canTap("old") }
        mac.answers["filesystem.browse"] = { throw Refusal("UnknownMethod", "No filesystem.browse") }
        type("/next/")
        until("the retry action") { canTap("Try again") }
        assertFalse(canTap("old") || sees("filesystem.browse") || canTap("Up one folder"))
        assertTrue(sees("/next/"))
        mac.answers["filesystem.browse"] = { json("""{"parentPath":"/next","entries":[{"name":"new","fullPath":"/next/new"}]}""") }
        tap("Try again")
        until("the new folder") { canTap("new") }
        assertFalse(sees("Try again"))
        type("/next/unrelated")
        until("no results") { sees("No folders match") }
        assertEquals(3, mac.asked("filesystem.browse").size)
    }
}

class ParentFolderTest {
    @Test
    fun `remote paths stay on the drive or share that was chosen`() {
        assertEquals("/", projectFolder("/"))
        assertEquals("/", childFolder("/"))
        assertEquals("C:\\", projectFolder("C:\\"))
        assertEquals("C:\\", childFolder("C:\\"))
        assertEquals("C:\\repo\\org\\app", childFolder("C:\\repo\\", "org/app"))
        assertEquals("\\\\team\\tools\\", childFolder("\\\\team\\tools\\"))
        assertEquals("/Users/sam/work", childFolder("/Users/sam/", "work"))
        assertEquals("~/work", childFolder("~/", "work"))
    }

    @Test
    fun `stop at filesystem, drive and share roots`() {
        assertNull(parentFolder("/", '/'))
        assertNull(parentFolder("C:\\", '\\'))
        assertNull(parentFolder("\\\\server\\repo\\", '\\'))
        assertEquals("/", parentFolder("/Users/", '/'))
        assertEquals("C:\\", parentFolder("C:\\Users", '\\'))
        assertEquals("\\\\server\\repo\\", parentFolder("\\\\server\\repo\\test", '\\'))
    }
}
