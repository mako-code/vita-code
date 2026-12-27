package dev.mako.vita.code.data

import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.ServerProvider
import kotlinx.serialization.json.JsonObject

private val Nothing = JsonObject(emptyMap())

fun ServerConfig?.providers(): List<ServerProvider> = this?.providers.orEmpty()

fun ServerConfig?.settings(): JsonObject = this?.settings ?: Nothing
