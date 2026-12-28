package dev.mako.vita.code.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.Pref
import dev.mako.vita.code.data.Prefs
import dev.mako.vita.code.data.pref
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.serialization.KSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.encoding.Decoder
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class PrefsStateTest {
    @get:Rule val folder = TemporaryFolder()

    @Test
    fun `a screen reads its setting only when that setting changes and follows a new store immediately`() {
        var reads = 0
        val counted = Pref("counted", 0, object : KSerializer<Int> by Int.serializer() {
            override fun deserialize(decoder: Decoder): Int = decoder.decodeInt().also { reads++ }
        })
        val other = pref("other", 0)
        val scope = CoroutineScope(Dispatchers.Main)
        val first = Prefs(File(folder.root, "one"), scope)
        val second = Prefs(File(folder.root, "two"), scope)
        first[counted] = 1
        second[counted] = 2
        var store by mutableStateOf(first)
        var frame by mutableStateOf(0)
        val seen = mutableListOf<Pair<Int, Int>>()
        val room = Showroom {
            val current = frame to store.state(counted).value
            SideEffect { seen.add(current) }
        }
        try {
            room.frames(4)
            assertEquals(0 to 1, seen.last())
            val before = reads
            repeat(8) {
                frame++
                first[other] = frame
                room.frames(2)
            }
            assertEquals(8 to 1, seen.last())
            assertEquals("unrelated changes", before, reads)
            seen.clear()
            store = second
            room.frames(4)
            assertEquals(listOf(8 to 2), seen.distinct())
            first[counted] = 3
            room.frames(4)
            assertEquals(8 to 2, seen.last())
            second[counted] = 4
            room.frames(4)
            assertEquals(8 to 4, seen.last())
        } finally {
            room.end()
            scope.cancel()
        }
    }
}
