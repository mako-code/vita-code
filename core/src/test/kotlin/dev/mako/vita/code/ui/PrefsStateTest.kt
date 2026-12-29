package dev.mako.vita.code.ui

import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.mako.vita.code.data.BubbleColors
import dev.mako.vita.code.data.BubbleSource
import dev.mako.vita.code.data.BubbleTint
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.data.Pref
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.code.data.samplePreferences
import dev.mako.vita.code.ui.play.Pet
import dev.mako.vita.code.ui.play.PlayPrefs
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
import org.junit.Assert.assertFalse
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
    fun `the sample copies local choices in isolation without machine details`() {
        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val real = Prefs(File(folder.root, "phone"), scope)
            real[PlayPrefs.pet] = Pet.Kelp
            real[DevicePrefs.chatBubbles] = false
            real[DevicePrefs.bubbleColors] = BubbleColors(BubbleTint(BubbleSource.Custom, 0x184477))
            real[DevicePrefs.followUp] = FollowUp.Queue
            real[DevicePrefs.hiddenTabs] = setOf(HomeTab.Gallery)
            val helpers = WritingHelp(environmentId = "private-computer", model = "private-account/model")
                .with(SmartFeature.Polish) { it.copy(on = false, model = "private-other/model") }
            real[DevicePrefs.writingHelp] = helpers
            real[pref("unrelated", "")] = "private-data"

            val snapshot = real.samplePreferences()
            assertFalse(snapshot.toString().contains("private-"))
            val sample = Prefs(File(folder.root, "sample"), scope, snapshot)
            assertEquals(Pet.Kelp, sample[PlayPrefs.pet])
            assertEquals(real[DevicePrefs.bubbleColors], sample[DevicePrefs.bubbleColors])
            assertEquals(FollowUp.Queue, sample[DevicePrefs.followUp])
            assertEquals(setOf(HomeTab.Gallery), sample[DevicePrefs.hiddenTabs])
            assertFalse(sample[DevicePrefs.chatBubbles])
            for (feature in SmartFeature.entries) {
                assertEquals(helpers.allows(feature), sample[DevicePrefs.writingHelp].allows(feature))
            }
            sample[DevicePrefs.writingHelp] = WritingHelp()
            sample[DevicePrefs.chatBubbles] = true
            assertEquals(helpers, real[DevicePrefs.writingHelp])
            assertFalse(real[DevicePrefs.chatBubbles])
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun `neutral replies carry forward once and never overwrite a later choice`() {
        val scope = CoroutineScope(Dispatchers.Main)
        try {
            val old = pref("quietBubbles", false)
            val phone = Prefs(File(folder.root, "before"), scope)
            phone[old] = true
            val restored = Prefs(File(folder.root, "after"), scope, phone.only(old))
            assertEquals(BubbleColors(reply = BubbleTint()), restored[DevicePrefs.bubbleColors])
            assertFalse(old.name in restored.only(old))
            val picked = BubbleColors(BubbleTint(BubbleSource.Wave), BubbleTint(BubbleSource.Custom, 0x3377DD))
            phone[DevicePrefs.bubbleColors] = picked
            val current = Prefs(File(folder.root, "again"), scope, phone.only(old, DevicePrefs.bubbleColors))
            assertEquals(picked, current[DevicePrefs.bubbleColors])
        } finally {
            scope.cancel()
        }
    }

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
