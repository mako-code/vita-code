package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** Installation is streamed by the connected computer. The phone never runs an installer. */
data class ProviderInstall(
    val phase: Phase,
    val operation: String?,
    val downloaded: Long,
    val total: Long?,
    val offered: String?,
    val installed: String?,
    val local: Boolean,
    val removable: Boolean,
    val executable: String?,
) {
    enum class Phase { Idle, Downloading, Extracting, Verifying, Succeeded, Failed, Cancelled }

    val running: Boolean get() = phase == Phase.Downloading || phase == Phase.Extracting || phase == Phase.Verifying
    val percent: Int? get() = total?.takeIf { phase == Phase.Downloading && it > 0 }?.let {
        (downloaded.coerceAtMost(it).toDouble() / it * 100).toInt()
    }

    companion object {
        /** An unknown phase or source must never enable replacement or removal. */
        fun read(driver: String, data: JsonElement?): ProviderInstall? {
            val row = data.obj() ?: return null
            if (row["driver"].str() != driver) return null
            val phase = Phase.entries.firstOrNull { it.name.equals(row["phase"].str(), ignoreCase = true) } ?: return null
            val source = row["source"].str()
            if (source == null && row["source"] != null && row["source"] !is JsonNull) return null
            if (source != null && source != "local" && source != "managed") return null
            val bytes = row["downloadedBytes"].long()?.takeIf { it >= 0 } ?: return null
            fun text(field: String) = row[field].str()?.trim()?.takeIf { it.isNotEmpty() }
            return ProviderInstall(
                phase, text("operationId")?.takeIf { it.length <= 128 },
                bytes, row["totalBytes"].long()?.takeIf { it > 0 }, text("version"), text("installedVersion"),
                source == "local", source != "local" && row["canRemove"].bool() == true, text("executablePath"),
            )
        }
    }
}

/** A target version is only sent when the host explicitly recommends and supports it. */
data class ProgramChange(val kind: Kind, val version: String? = null, val operation: String? = null) {
    enum class Kind { Install, InstallManaged, Replace, Retry, Update, Recommended, Reinstall, Cancel, Remove }

    val method: String get() = when (kind) {
        Kind.Update, Kind.Recommended, Kind.Reinstall -> "server.updateProvider"
        Kind.Remove -> "provider.install.remove"
        Kind.Cancel -> "provider.install.cancel"
        else -> "provider.install.start"
    }

    fun input(provider: ServerProvider): JsonObject = buildJsonObject {
        put("instanceId", provider.instanceId)
        if (method == "server.updateProvider") put("provider", provider.driver)
        if (kind == Kind.Recommended) put("targetVersion", requireNotNull(version))
        if (kind == Kind.Cancel) put("operationId", requireNotNull(operation))
    }
}

private fun String?.incompatible(): Boolean = this == "broken" || this == "unsupported"

val ServerProvider.updating: Boolean get() = update?.status == "running" || update?.status == "queued"

fun ServerProvider.versionChange(): ProgramChange? {
    if (!enabled || !installed || updating) return null
    val info = newer ?: return null
    val advice = compatibility
    val target = advice?.recommended?.takeIf { it.isNotBlank() && (advice.status.incompatible() || advice.status == "graceful") }
    if (target != null) {
        if (!info.canInstallVersion || advice.message.isNullOrBlank() || target == (installedVersion ?: version)) return null
        return ProgramChange(ProgramChange.Kind.Recommended, target)
    }
    if (!info.canUpdate || advice?.latestStatus.incompatible()) return null
    if (info.status == "behind_latest" && !info.latest.isNullOrBlank()) {
        return ProgramChange(ProgramChange.Kind.Update, info.latest)
    }
    if (status == "error" && version.isNullOrBlank() && message?.contains("Missing optional dependency") == true && !info.command.isNullOrBlank()) return ProgramChange(ProgramChange.Kind.Reinstall)
    return null
}

/** Commands for the current host state. Never replace a custom command or remove a local installation. */
fun ServerProvider.programChanges(state: ProviderInstall?, config: JsonObject?): List<ProgramChange> {
    if (!enabled || updating) return emptyList()
    val installer = setup?.canInstall == true
    if (!installer) return listOfNotNull(versionChange())
    if (state == null) return emptyList()
    if (state.running) return listOfNotNull(state.operation?.let { ProgramChange(ProgramChange.Kind.Cancel, operation = it) })
    if (unchecked) return emptyList()
    val update = versionChange()
    val managedCodex = driver == "codex" && config?.get("setupMode").str() == "managed"
    val custom = !config?.get("binaryPath").str().isNullOrBlank()
    val present = installed || (!custom && state.installed != null)
    val install = when {
        update != null || custom -> null
        !present && (state.phase == ProviderInstall.Phase.Failed || state.phase == ProviderInstall.Phase.Cancelled) ->
            ProgramChange(ProgramChange.Kind.Retry, state.offered)
        !present -> ProgramChange(ProgramChange.Kind.Install, state.offered)
        state.local && managedCodex -> null
        state.installed != null && state.offered != null && state.offered != state.installed &&
            (managedCodex || driver == "antigravity") && !compatibility?.latestStatus.incompatible() ->
            ProgramChange(ProgramChange.Kind.Replace, state.offered)
        driver == "antigravity" && state.installed == null -> ProgramChange(ProgramChange.Kind.InstallManaged, state.offered)
        driver == "antigravity" && state.removable && state.installed == state.offered -> ProgramChange(ProgramChange.Kind.Replace, state.offered)
        else -> null
    }
    return listOfNotNull(update ?: install, ProgramChange(ProgramChange.Kind.Remove).takeIf { state.removable && !state.local })
}

/** Multiple accounts often share one installation. Leave different commands and version pins for individual review. */
fun List<ServerProvider>.programUpdates(): List<ServerProvider> = asSequence()
    .filter { it.enabled && it.installed }
    .groupBy { it.driver }.values.mapNotNull { group ->
        if (group.any { it.updating }) return@mapNotNull null
        val behind = group.filter { it.newer?.status == "behind_latest" }
        if (behind.isEmpty() || behind.any { it.versionChange()?.kind != ProgramChange.Kind.Update }) return@mapNotNull null
        val first = behind.first().newer
        if (behind.any { it.newer?.command != first?.command || it.newer?.latest != first?.latest }) return@mapNotNull null
        behind.find { it.instanceId == it.driver } ?: behind.first()
    }

fun ProgramChange.updateStatus(data: JsonElement?, provider: ServerProvider): String? {
    if (method != "server.updateProvider") return null
    val current = data.obj()?.get("providers").arr()?.singleOrNull { it.obj()?.get("instanceId").str() == provider.instanceId }.obj()
        ?: return null
    if (current["driver"].str()?.let { it != provider.driver } == true) return null
    return current["updateState"].obj()?.get("status").str()
}
