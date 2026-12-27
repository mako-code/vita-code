package dev.mako.vita.protocol

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonObject
import okhttp3.CacheControl
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request

/** Where a T3 server listens unless it was told otherwise. */
const val DefaultServerPort = 3773

/** The widest network that is searched whole. In a larger one only the part around this device is. */
private const val WidestPrefix = 22

private const val MaxDescriptorBytes = 64 * 1024L

/** A computer that answered on the local network, before anything is known to be true about it. */
data class LanMachine(val descriptor: EnvironmentDescriptor, val address: HttpUrl)

/**
 * The other addresses of the network that [own] belongs to, nearest to it first. Home routers hand out
 * neighboring addresses, so the likely ones come early.
 */
fun lanHosts(own: String, prefix: Int): List<String> {
    val self = ipv4Number(own) ?: return emptyList()
    if (prefix !in 0..31) return emptyList()
    // Two addresses that only have each other, without a network or broadcast address of their own.
    if (prefix == 31) return listOf(ipv4Text(self xor 1))
    val size = 1L shl (32 - prefix.coerceAtLeast(WidestPrefix))
    val first = self and (size - 1).inv()
    // In a larger network the edges of this part are ordinary addresses, except where they are the network's own.
    val whole = 1L shl (32 - prefix)
    val network = self and (whole - 1).inv()
    return (first until first + size).filter { it != self && it != network && it != network + whole - 1 }
        .sortedBy { kotlin.math.abs(it - self) }.map(::ipv4Text)
}

private fun ipv4Number(text: String): Long? {
    val parts = text.split('.').map { it.toIntOrNull()?.takeIf { part -> part in 0..255 } ?: return null }
    return if (parts.size == 4) parts.fold(0L) { sum, part -> sum * 256 + part } else null
}

private fun ipv4Text(number: Long) = "${number shr 24 and 255}.${number shr 16 and 255}.${number shr 8 and 255}.${number and 255}"

private val labelSpace = Regex("\\s+")

/** Reads what a stranger on the network answered. Null for everything that is not plainly a T3 server. */
fun readLanDescriptor(text: String): EnvironmentDescriptor? {
    val json = runCatching { WireJson.parseToJsonElement(text) }.getOrNull() as? JsonObject ?: return null
    if (json["capabilities"] !is JsonObject || json["platform"] !is JsonObject) return null
    val read = runCatching { WireJson.decodeFromJsonElement(EnvironmentDescriptor.serializer(), json) }.getOrNull() ?: return null
    if (read.environmentId.isBlank() || read.environmentId.length > 200 || read.serverVersion.isBlank()) return null
    // The name is shown before anyone trusts it, so it may not hide or reorder what it says.
    val label = visiblePrompt(read.label).text.replace(labelSpace, " ").trim().take(60).trim()
    return if (label.isEmpty()) null else read.copy(label = label)
}

/** A client for asking strangers: impatient, and it neither follows them elsewhere nor keeps connections. */
fun OkHttpClient.Builder.forStrangers(): OkHttpClient.Builder = connectTimeout(1_200, TimeUnit.MILLISECONDS).readTimeout(2_000, TimeUnit.MILLISECONDS)
    .callTimeout(4_000, TimeUnit.MILLISECONDS).followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false)
    .proxy(java.net.Proxy.NO_PROXY).cache(null)

/**
 * Asks every one of [hosts] whether a T3 server listens there, [atOnce] at a time, and passes on who does as
 * they answer. The question is the public one any browser could ask, and says nothing about this device.
 */
fun sweepLan(http: OkHttpClient, hosts: List<String>, port: Int = DefaultServerPort, atOnce: Int = 64): Flow<LanMachine> = channelFlow {
    val waiting = Channel<String>(Channel.UNLIMITED)
    hosts.forEach { waiting.trySend(it) }
    waiting.close()
    repeat(minOf(atOnce, hosts.size)) {
        launch { for (host in waiting) askLan(http, host, port)?.let { send(it) } }
    }
}.flowOn(Dispatchers.IO)

suspend fun askLan(http: OkHttpClient, host: String, port: Int): LanMachine? {
    val address = HttpUrl.Builder().scheme("http").host(host).port(port).build()
    val request = Request.Builder().url(address.newBuilder().encodedPath("/.well-known/t3/environment").build())
        .header("Accept", "application/json").cacheControl(CacheControl.FORCE_NETWORK).build()
    return try {
        http.newCall(request).await().use { response ->
            if (response.code != 200) return null
            val source = response.body.source()
            // One byte more than allowed is enough to know that it is too much.
            if (source.request(MaxDescriptorBytes + 1)) return null
            readLanDescriptor(source.buffer.readUtf8())?.let { LanMachine(it, address) }
        }
    } catch (_: IOException) {
        null
    }
}
