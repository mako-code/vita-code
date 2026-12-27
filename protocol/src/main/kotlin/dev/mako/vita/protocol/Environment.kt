package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject

const val OrchestrationProtocolVersion = 2

@Serializable
data class EnvironmentDescriptor(
    val environmentId: String,
    val label: String,
    val platform: Platform = Platform(),
    val serverVersion: String = "",
    /** Servers from before negotiation speak version 1 and do not say so. */
    val orchestrationProtocolVersion: Int = 1,
    /** False marks a machine that is often offline, such as a laptop. */
    val alwaysOn: Boolean? = null,
    val capabilities: JsonObject = JsonObject(emptyMap()),
) {
    @Serializable
    data class Platform(val os: String = "unknown", val arch: String = "other", val machine: String? = null)

    fun has(capability: String): Boolean = when (val value = capabilities[capability]) {
        null -> false
        else -> value.bool() ?: true
    }

    fun capability(name: String): JsonElement? = capabilities[name]

    val ackWindow: Int get() = capabilities["wsAckWindow"].long()?.toInt() ?: 1
}

enum class Scope(val wire: String) {
    OrchestrationRead("orchestration:read"),
    OrchestrationOperate("orchestration:operate"),
    SettingsWrite("settings:write"),
    ProvidersManage("providers:manage"),
    EnvironmentMaintain("environment:maintain"),
    PreviewOperate("preview:operate"),
    DiagnosticsRead("diagnostics:read"),
    TerminalRead("terminal:read"),
    TerminalOperate("terminal:operate"),
    SourceControlWrite("source-control:write"),
    FilesystemRead("filesystem:read"),
    FilesystemWrite("filesystem:write"),
    AccessRead("access:read"),
    AccessWrite("access:write"),
    RelayRead("relay:read"),
    RelayWrite("relay:write"),
}

/** What this device calls itself to a server, shown in the server's list of connected clients. */
data class ClientIdentity(
    val label: String,
    val appVersion: String,
    val tablet: Boolean,
)
