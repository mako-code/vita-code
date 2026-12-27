package dev.mako.vita.code.settings

import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.idleCompactionMode
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

private const val Background = "backgroundActivity"
private const val ProviderInterval = "providerHealthRefreshInterval"
private const val Fetch = "automaticGitFetchInterval"
private const val Balanced = "balanced"
private const val Saver = "battery-saver"
private const val Performance = "performance"
private const val Custom = "custom"
private const val Battery = "pauseWhenOnBattery"
private const val Idle = "idleCompaction"
private const val LegacyIdle = "compactIdleThreads"
internal const val AutoUpdate = "autoUpdateProviders"

/** Server versions use different fields. Only offer changes the connected computer can store. */
internal class ProviderActivitySettings(private val settings: JsonObject) {
    val updates = settings[AutoUpdate].bool()
    val compaction = settings.idleCompactionMode()?.takeIf { it == "onReturn" || it == "beforeCacheExpires" || it == "off" }
    private val compactKey = if (Idle in settings) Idle else LegacyIdle

    fun compactPatch(mode: String): JsonObject? {
        if (compaction == null || (mode != "off" && mode != "onReturn" && mode != "beforeCacheExpires")) return null
        if (settings[compactKey].str() != null) return change(compactKey, JsonPrimitive(mode))
        if (mode == "off" || settings[compactKey].bool() == null) return null
        return change(compactKey, JsonPrimitive(mode == "beforeCacheExpires"))
    }

    private val activity = settings[Background].obj()
    private val profile = activity?.get("profile").str() ?: Balanced
    private val custom = activity?.get("overrides").obj().orEmpty()

    // A server upgraded from the older settings may still send the default balanced profile
    // alongside the user's actual fetch and health intervals. Migrate those on the first edit.
    private val legacy = profile == Balanced && activity?.get("baseProfile") == null && custom.isEmpty()
    private val base = when {
        legacy -> settings["backgroundActivityProfile"].str() ?: Balanced
        profile == Custom -> activity?.get("baseProfile").str() ?: Balanced
        else -> profile
    }
    private val modern = activity != null && (activity["schemaVersion"].long() ?: 1L) == 1L &&
        (base == Balanced || base == Performance || base == Saver)
    private val overrides = when {
        legacy -> settings.filterKeys { it == Fetch || it == ProviderInterval }
        profile == Custom -> custom
        else -> emptyMap()
    }
    val interval: Long? = when {
        Background !in settings -> settings[ProviderInterval].long()
        !modern -> null
        else -> overrides[ProviderInterval].long() ?: when (base) {
            Saver -> 900_000L
            Performance -> 60_000L
            else -> 300_000L
        }
    }?.takeIf { it >= 0 }
    val pauseOnBattery = if (modern) overrides[Battery].bool() ?: (base == Saver) else null
    val offered get() = updates != null || compaction != null || interval != null || pauseOnBattery != null

    fun intervalPatch(millis: Long): JsonObject? = when {
        millis < 0 || interval == null -> null
        modern -> override(ProviderInterval, JsonPrimitive(millis))
        else -> change(ProviderInterval, JsonPrimitive(millis))
    }

    fun pausePatch(on: Boolean) = if (modern) override(Battery, JsonPrimitive(on)) else null

    private fun override(key: String, value: JsonPrimitive): JsonObject = change(Background, buildJsonObject {
        put("schemaVersion", 1)
        put("profile", Custom)
        put("baseProfile", base)
        put("overrides", JsonObject(overrides + (key to value)))
    })

    fun affected(key: String): List<String> = when (key) {
        Idle, LegacyIdle -> listOf(Idle, LegacyIdle)
        Background -> listOf(Background, ProviderInterval, Fetch, "backgroundActivityProfile")
        else -> listOf(key)
    }
}
