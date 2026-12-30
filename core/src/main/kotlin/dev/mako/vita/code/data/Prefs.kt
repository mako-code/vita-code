package dev.mako.vita.code.data

import android.util.AtomicFile
import androidx.compose.runtime.Composable
import androidx.compose.runtime.State
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import java.io.File
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.plus
import kotlinx.serialization.KSerializer
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.serializer

/** One setting kept on this device. Features declare their own, next to the code that uses them. */
class Pref<T>(val name: String, val default: T, val serializer: KSerializer<T>)

inline fun <reified T> pref(name: String, default: T): Pref<T> = Pref(name, default, serializer<T>())

/** Device settings. Reads are instant and never touch the disk; changes are saved shortly after. */
@OptIn(FlowPreview::class)
class Prefs(
    file: File,
    scope: CoroutineScope,
    /** What it begins with where there is no file. */
    first: JsonObject = JsonObject(emptyMap()),
    io: CoroutineDispatcher = Dispatchers.IO,
) {
    private val file = AtomicFile(file)
    private val values = MutableStateFlow(
        runCatching { WireJson.parseToJsonElement(String(this.file.keptBytes())).obj() }.getOrNull() ?: first,
    )

    init {
        val known = values.value
        // Drop the retired score table on upgrade, including on phones that never change another setting.
        if ("playBests" in known) values.value = JsonObject(known - "playBests")
        // Keep the old opt-out of tinted replies. A later choice always wins on restart.
        if ("quietBubbles" in known) {
            if (DevicePrefs.bubbleColors.name !in known && get(pref("quietBubbles", false))) {
                set(DevicePrefs.bubbleColors, BubbleColors(reply = BubbleTint()))
            }
            values.value = JsonObject(values.value - "quietBubbles")
        }
        if (DevicePrefs.writingHelp.name in known) {
            val help = get(DevicePrefs.writingHelp)
            val restored = help.restoredKeys()
            if (restored != help) set(DevicePrefs.writingHelp, restored)
        }
        values.since(known).debounce(250).onEach {
            // A phone that is full may have room later. By then what counts is what is set by then.
            var attempt = 0
            while (!this.file.keep(values.value.toString().toByteArray())) delay(minOf(60_000L, 1_000L shl attempt++.coerceAtMost(6)))
        }.launchIn(scope + io)
    }

    operator fun <T> get(pref: Pref<T>): T = read(values.value[pref.name], pref)

    operator fun <T> set(pref: Pref<T>, value: T) =
        values.update { JsonObject(it + (pref.name to WireJson.encodeToJsonElement(pref.serializer, value))) }

    /** Only [prefs], as they are set now. */
    fun only(vararg prefs: Pref<*>): JsonObject = JsonObject(values.value.filterKeys { name -> prefs.any { it.name == name } })

    internal fun named(names: Set<String>): JsonObject = JsonObject(values.value.filterKeys { it in names })

    /** Sets everything in [settings] at once. A value that nobody can read counts as the default. */
    internal fun take(settings: JsonObject) = values.update { JsonObject(it + settings) }

    // An update to one setting should not decode the other settings visible on screen.
    fun <T> flow(pref: Pref<T>): Flow<T> = values.map { it[pref.name] }.distinctUntilChanged()
        .map { read(it, pref) }.distinctUntilChanged()

    @Composable
    fun <T> state(pref: Pref<T>): State<T> = key(this, pref) {
        remember { flow(pref) }.collectAsStateWithLifecycle(remember { get(pref) })
    }

    private fun <T> read(value: JsonElement?, pref: Pref<T>): T =
        value?.let { runCatching { WireJson.decodeFromJsonElement(pref.serializer, it) }.getOrNull() } ?: pref.default
}
