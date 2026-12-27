package dev.mako.vita.code.data

import dev.mako.vita.protocol.EnvironmentApi
import dev.mako.vita.protocol.LinkedPairing
import dev.mako.vita.protocol.RpcException
import dev.mako.vita.protocol.Scope
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.pairThroughLink
import dev.mako.vita.protocol.pairingTarget
import java.io.IOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

private const val ReachMs = 4_000L

/** Pairs this phone with a linked machine, through the one that links to it where that is allowed. */
suspend fun connectLinked(environments: Environments, via: EnvironmentConnection, environmentId: String, label: String): LinkedPairing = withContext(Dispatchers.IO) {
    val pairing = if (!via.may(Scope.AccessWrite)) null else try {
        via.call("peerLinks.pairClient", buildJsonObject { put("environmentId", environmentId) }).obj()
    } catch (_: RpcException) {
        null
    } catch (_: IOException) {
        null
    }
    pairThroughLink(label, pairing, environments.vpn, { urls -> firstReached(environments, urls, environmentId) }) { host, code ->
        try {
            environments.pair(pairingTarget(host, code), environmentId)
            true
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            false
        }
    }
}

/** Asks all addresses at once, and takes the first in the given order that answers as that machine. */
private suspend fun firstReached(environments: Environments, urls: List<String>, environmentId: String): String? = coroutineScope {
    val probes = urls.map { url ->
        url to async {
            withTimeoutOrNull(ReachMs) {
                try {
                    url.toHttpUrlOrNull()?.let { EnvironmentApi(environments.http, it, environments.key).descriptor().environmentId == environmentId }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    false
                }
            } == true
        }
    }
    probes.firstOrNull { it.second.await() }?.first.also { probes.forEach { it.second.cancel() } }
}
