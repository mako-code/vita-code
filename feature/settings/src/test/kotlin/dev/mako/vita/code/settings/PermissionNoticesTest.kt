package dev.mako.vita.code.settings

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PermissionNoticesTest {
    @Test
    fun `each computer with old permissions is named once, one after the other`() = runBlocking {
        val old = mapOf("a" to MutableStateFlow(false), "b" to MutableStateFlow(true), "c" to MutableStateFlow(true))
        val machines = MutableStateFlow(emptyList<String>())
        val seen = MutableStateFlow(emptySet<String>())
        val next = nextNotice(machines, old::getValue, { it }, seen)
        assertNull("no computers", next.first())
        machines.value = listOf("a", "b", "c")
        assertEquals("b", next.first())
        seen.value += "b"
        assertEquals("c", next.first())
        seen.value += "c"
        assertNull(next.first())
        old.getValue("a").value = true
        assertEquals("a", next.first())
    }
}
