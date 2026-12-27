package dev.mako.vita.code.settings

import android.os.Looper
import androidx.compose.runtime.Composable
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import dev.mako.vita.code.testing.StandInMac
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Route
import java.time.Duration
import java.util.concurrent.atomic.AtomicLong
import kotlinx.serialization.json.JsonElement
import org.robolectric.Shadows.shadowOf

private const val Giga = 1L shl 30
internal const val Memory41 = "Memory, 41 of 64 gigabytes used"
internal const val Asking = "server.getHostResources"

/** A disk as a computer names it, in gigabytes. */
internal fun disk(mount: String, free: Long, total: Long, label: String? = null, t3: Boolean = false) =
    """{"mount":"$mount",${if (label == null) "" else "\"label\":\"$label\","}"freeBytes":${free * Giga},"totalBytes":${total * Giga}${if (t3) ",\"isT3Storage\":true" else ""}}"""

internal val MainDisk = disk("/", 412, 994, t3 = true)
internal val Archive = disk("/Volumes/Archive", 1638, 3686, "Archive")

/** What a computer with 12 cores and 64 GB says, each time as a new measurement 5 seconds after the last. */
internal class Numbers(@Volatile var cpu: Double? = 0.23, @Volatile var used: Long = 41, @Volatile var disks: List<String> = listOf(MainDisk, Archive)) {
    private val at = AtomicLong(1_000_000)

    /** So much later each measurement is than the one before. */
    @Volatile var step = 5_000L
    fun next(): JsonElement = json("""{"sampledAt":${at.addAndGet(step)},"cpuUtilization":$cpu,"cpuCount":12,"availableMemoryBytes":${(64 - used) * Giga},"totalMemoryBytes":${64 * Giga},"diskFreeBytes":${412 * Giga},"diskTotalBytes":${994 * Giga},"disks":$disks}""")
}

internal fun StandInMac.says(numbers: Numbers) = apply { answers[Asking] = { numbers.next() } }
internal val StandInMac.askedHealth: Int get() = asked(Asking).size
internal fun StandInMac.strained(payload: String) = push("subscribeServerConfig", json("""{"type":"hostPressureUpdated","payload":$payload}"""))

/** The page of the computer that [mac] plays. */
internal fun healthPage(mac: StandInMac, dark: Boolean = true, font: Float = 1f, rtl: Boolean = false, still: Boolean = false, content: @Composable () -> Unit = { EnvironmentScreen(Route.Environment(mac.id)) }) =
    StrandPage(dark, font, rtl, { follows(mac) }, still) { content() }.apply { turn(2) }

internal fun StrandPage.nodes(): List<SemanticsNode> = semantics.semanticsOwner.getAllSemanticsNodes(true)

/** Whatever TalkBack would say, thing by thing. */
internal fun StrandPage.spoken(): List<String> = nodes().map { node ->
    (node.config.getOrNull(SemanticsProperties.ContentDescription) ?: node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text }).joinToString(" ") +
        node.config.getOrNull(SemanticsProperties.StateDescription)?.let { ", $it" }.orEmpty()
}.filter { it.isNotBlank() }

internal fun StrandPage.press(words: String) = nodes().last { it.config.getOrNull(SemanticsActions.OnClick) != null && words in it.words() }.config[SemanticsActions.OnClick].action!!()
private fun SemanticsNode.words() = config.getOrNull(SemanticsProperties.Text).orEmpty().joinToString(" ") { it.text }
internal fun StrandPage.top(words: String) = nodes().first { words in it.words() }.boundsInRoot.top

internal fun StrandPage.says(words: String) = spoken().any { words in it }

/** Lets time go by, and the answers that come over the wire meanwhile. */
internal fun StrandPage.pass(seconds: Double) = repeat((seconds * 4).toInt()) { turn(15); Thread.sleep(8) }

/** As [pass], for long times: whatever waits for the clock goes on at once, and has a moment to move. */
internal fun StrandPage.skip(seconds: Int) = repeat(seconds) {
    shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    turn(if (it % 5 == 0) 12 else 1)
}

internal fun StrandPage.await(what: String, met: () -> Boolean) {
    repeat(1000) { if (met()) return; turn(1); Thread.sleep(5) }
    throw AssertionError("Never: $what. ${spoken()}")
}
