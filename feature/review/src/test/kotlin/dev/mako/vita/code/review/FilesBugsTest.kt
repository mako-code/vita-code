package dev.mako.vita.code.review

import androidx.compose.ui.unit.dp
import dev.mako.vita.code.review.file.fileRowKey
import dev.mako.vita.code.review.file.folderIndent
import dev.mako.vita.code.review.file.parentOf
import dev.mako.vita.protocol.review.FolderEntry
import dev.mako.vita.protocol.review.TreeRow
import org.junit.Assert.assertEquals
import org.junit.Test

class FilesBugsTest {
    @Test
    fun `a failed folder twenty levels down leaves room to retry on a narrow phone`() {
        assertEquals(160.dp, 320.dp - folderIndent(20))
        assertEquals(32.dp, folderIndent(2))
    }

    @Test
    fun `the path above the tree is that of the first row in sight`() {
        fun row(path: String, kind: String = "file") = TreeRow(FolderEntry(path, kind), path.count { it == '/' }, kind == "directory")
        val rows = listOf(row("src", "directory"), row("src/main", "directory"), row("src/main/App.kt"), row("README.md"))
        assertEquals(listOf("", "src", "src/main", ""), rows.indices.map { parentOf(rows, it) })
        assertEquals("a notice stands above the rows", "", parentOf(rows, -1))
        assertEquals("", parentOf(emptyList(), 0))
    }

    @Test
    fun `files named like the notices have their own list keys`() {
        val notices = listOf("cut", "search-error")
        val keys = notices + notices.map(::fileRowKey)
        assertEquals(keys.size, keys.distinct().size)
    }
}
