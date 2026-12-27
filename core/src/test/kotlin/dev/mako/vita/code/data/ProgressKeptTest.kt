package dev.mako.vita.code.data

import dev.mako.vita.code.testing.Memory
import java.io.File
import java.security.Security
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Live progress writes a line every half minute, all evening. What a line needed has to be gone when the next one comes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35], application = android.app.Application::class)
class ProgressKeptTest {
    @Test
    fun `two hundred lines leave nothing behind`() {
        Security.addProvider(PhoneKeys)
        val mac = HelperComputer()
        mac.agent = { it.answer("Currently: Reading\nNext: Testing") }
        val phone = HelperPhone(mac)
        try {
            val context = RuntimeEnvironment.getApplication()
            val prefs = Prefs(File(context.filesDir, "prefs-kept.json"), phone.scope)
            Language.start(context, prefs)
            runBlocking(Dispatchers.Default) {
                phone.connect()
                val host = phone.connections.single()
                val helper = SmartHelper(SmartComputers(MutableStateFlow(phone.connections)) { false }, prefs, SmartLedger(Vault(File(context.filesDir, "kept"))), phone.scope, SmartLimits(lookMs = 500))
                // As in a day's work: a turn has a few lines, and then the next one begins with a helper of its own.
                suspend fun lines(count: Int) = repeat(count / 5) { turn ->
                    val slot = ProgressSlot("r$count-$turn")
                    repeat(5) { helper.write(host, SmartFeature.Progress, dev.mako.vita.protocol.WritingPrompts.progress("What happens? $it", emptyList(), null), slot) }
                    helper.close(slot)
                }
                suspend fun rest() { var tries = 0; while (mac.leftBehind().isNotEmpty() && tries++ < 200) delay(50); delay(500) }
                lines(30); rest()
                val before = Memory.living()
                lines(200); rest()
                val after = Memory.living()
                val grown = Memory.grown(before, after, 40)
                println(grown.take(60).joinToString("\n") { "KEPT progress $it" })
                Memory.dump("progress")
                val ours = grown.filter { "dev.mako.vita" in it && "Helper" !in it && "Test" !in it }
                assertEquals("One more for each turn:\n${ours.joinToString("\n")}", emptyList<String>(), ours)
            }
        } finally {
            phone.close()
            mac.close()
        }
    }
}
