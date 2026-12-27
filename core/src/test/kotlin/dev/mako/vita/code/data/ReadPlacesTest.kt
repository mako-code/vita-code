package dev.mako.vita.code.data

import java.io.File
import java.nio.file.Files
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Where chats were left, between one start of the app and the next. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ReadPlacesTest {
    private val folder = Files.createTempDirectory("places").toFile()
    private val scopes = ArrayList<CoroutineScope>()
    private val file = File(folder, "places.json")
    private fun start() = ReadPlaces(file, CoroutineScope(SupervisorJob() + Dispatchers.Default).also { scopes += it })
    private fun place(line: String) = ReadPlace(listOf(ReadLine(line, -40)), entry = line, run = "r1", open = mapOf("r1" to true), turn = "r2", over = true)

    @After fun close() { scopes.forEach { it.cancel() }; folder.deleteRecursively() }

    private fun until(ready: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!ready() && System.currentTimeMillis() < end) Thread.sleep(20); assertTrue(ready()) }

    @Test fun `a place is there at the next start, and goes with its computer`() {
        val first = start()
        first.keep("mac", "a", place("m1#2")); first.keep("other", "a", place("m9#0")); first.keep("mac", "b", ReadPlace(turn = "r2", over = true))
        until { file.exists() && "m9#0" in file.readText() && "\"mac/b\"" in file.readText() }
        val next = start()
        assertEquals(place("m1#2"), next.of("mac", "a")); assertEquals(emptyList<ReadLine>(), next.of("mac", "b")!!.lines)
        next.forget("mac")
        assertNull(next.of("mac", "a")); assertEquals(place("m9#0"), next.of("other", "a"))
        until { "m1#2" !in file.readText() }
    }

    @Test fun `only the chats read last are kept, and a file nobody can read is as good as none`() {
        val all = start()
        for (at in 0 until 230) all.keep("mac", "t$at", place("m$at"))
        all.keep("mac", "t40", place("again")); all.keep("mac", "t230", place("m230"))
        assertNull(all.of("mac", "t10")); assertEquals(place("again"), all.of("mac", "t40")); assertEquals(place("m230"), all.of("mac", "t230"))
        scopes.forEach { it.cancel() }
        file.writeText("{ not json")
        assertNull(start().of("mac", "t40"))
    }
}
