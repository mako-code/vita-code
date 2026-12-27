package dev.mako.vita.code.connect

import android.content.res.Resources
import dev.mako.vita.protocol.IsoMillis
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.arr
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement

@Serializable
internal data class DeviceInfo(val label: String? = null, val os: String? = null, val browser: String? = null) {
    fun name(text: Resources): String = label ?: if (browser != null && os != null) text.getString(R.string.connect_browser_on, browser, os) else browser ?: os ?: text.getString(R.string.connect_new_device)
}

@Serializable
internal data class WaitingDevice(val verificationCode: String, val client: DeviceInfo? = null)

@Serializable
internal data class PairingEntry(
    val id: String,
    @Serializable(IsoMillis::class) val createdAt: Long,
    val connectDeviceRequest: WaitingDevice? = null,
)

@Serializable
internal data class ConnectedDevice(
    val proofKeyThumbprint: String,
    val client: DeviceInfo? = null,
    @Serializable(IsoMillis::class) val approvedAt: Long,
)

/** Who may reach one machine. [devices] is null on servers that don't list them. */
internal data class Access(val links: List<PairingEntry> = emptyList(), val devices: List<ConnectedDevice>? = null)

internal fun Access.apply(event: JsonElement): Access {
    val payload = event.obj()?.get("payload").obj() ?: return this
    return when (event.obj()?.get("type").str()) {
        "snapshot" -> Access(
            payload["pairingLinks"].arr().orEmpty().mapNotNull { decode(PairingEntry.serializer(), it) },
            payload["connectDevices"].arr()?.mapNotNull { decode(ConnectedDevice.serializer(), it) },
        )
        "pairingLinkUpserted" -> decode(PairingEntry.serializer(), payload)?.let { link -> copy(links = links.filter { it.id != link.id } + link) } ?: this
        "pairingLinkRemoved" -> copy(links = links.filter { it.id != payload["id"].str() })
        else -> this
    }
}

private fun <T> decode(serializer: kotlinx.serialization.KSerializer<T>, value: JsonElement): T? =
    runCatching { WireJson.decodeFromJsonElement(serializer, value) }.getOrNull()

/** A device that waits for this phone's user to let it in. */
internal data class Asking(val environmentId: String, val machine: String, val link: PairingEntry) {
    val code: String get() = link.connectDeviceRequest?.verificationCode.orEmpty()
    fun device(text: Resources): String = (link.connectDeviceRequest?.client ?: DeviceInfo()).name(text)
}

internal fun askingOf(hosts: Map<String, Pair<String, Access>>): List<Asking> = hosts.flatMap { (id, host) ->
    host.second.links.filter { it.connectDeviceRequest != null }.map { Asking(id, host.first, it) }
}.sortedBy { it.link.createdAt }

/** Devices that got in on machines that ask nobody, since this phone last looked. */
internal data class Arrivals(val machines: List<String>, val devices: List<DeviceInfo>, val seen: Map<String, Long>)

/**
 * A device signs in to every machine with one key, so it counts once. A machine looked at for the
 * first time announces nothing, or this phone would announce itself.
 */
internal fun arrivalsOf(hosts: Map<String, Pair<String, Access>>, seen: Map<String, Long>): Arrivals {
    val machines = ArrayList<String>()
    val devices = LinkedHashMap<String, DeviceInfo>()
    val next = HashMap<String, Long>()
    for ((id, host) in hosts) {
        val list = host.second.devices ?: continue
        val before = seen[id]
        val newest = maxOf(before ?: 0, list.maxOfOrNull { it.approvedAt } ?: 0)
        if (newest != before) next[id] = newest
        val unseen = if (before == null) emptyList() else list.filter { it.approvedAt > before }
        if (unseen.isEmpty()) continue
        machines += host.first
        unseen.forEach { devices.putIfAbsent(it.proofKeyThumbprint, it.client ?: DeviceInfo()) }
    }
    return Arrivals(machines, devices.values.toList(), next)
}
