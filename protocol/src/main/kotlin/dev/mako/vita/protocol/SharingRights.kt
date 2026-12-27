package dev.mako.vita.protocol

enum class ShareBlock { Permission, Policy, SignIn, OtherAccount, ConfigureAtComputer, ProtectedRoute, StopActivity }

/** Either direction may have its own restriction. A managed tunnel with publishing still on is one example. */
data class ShareChoice(val enabled: Boolean, val on: ShareBlock?, val off: ShareBlock?) {
    fun blocked(desired: Boolean) = if (desired) on else off
}

/** The permissions and connection state for one computer, rechecked when a confirmation is accepted. */
class SharingRights(
    private val config: ServerConfig,
    private val scopes: Set<String>,
    private val listsDevices: Boolean,
    private val link: ConnectLink?,
    private val owner: String?,
    private val relayOrigin: String,
    private val providerKind: String?,
    private val throughTunnel: Boolean,
    private val protectedRoute: Boolean,
) {
    private fun has(scope: Scope) = scope.wire in scopes
    private fun locked(path: String?) = path != null && config.policy?.locked?.any {
        it == path || it.startsWith("$path.") || path.startsWith("$it.")
    } == true

    fun choice(option: SharingOption): ShareChoice? {
        val setting = option.setting
        val preview = option == SharingOption.Preview
        val managed = config.policy?.limits?.get(if (preview) "previewTunnel" else "connect").bool() == false || locked(setting)
        val active = link?.tunnel(providerKind) == true
        if (setting != null) {
            val value = if (preview) {
                if (config.capabilities["previewTunnelSetting"].bool() != true) return null
                allowsPreviewTunnel(config)
            } else {
                if (!active || !listsDevices) return null
                config.settings[setting].bool() ?: return null
            }
            val blocked = when {
                managed -> ShareBlock.Policy
                !has(Scope.SettingsWrite) -> ShareBlock.Permission
                else -> null
            }
            return ShareChoice(value, blocked, blocked)
        }
        val state = link ?: return null
        if (!has(Scope.RelayRead)) return null
        val enabled = when (option) {
            SharingOption.Tunnel -> active
            SharingOption.Activity -> state.publishAgentActivity
            SharingOption.Webhooks -> if (active) state.holdWebhooksWhileOffline ?: return null else return null
            else -> return null
        }
        fun block(next: Boolean): ShareBlock? {
            val change = state.change(option, next, providerKind)
            return when {
                owner == null -> ShareBlock.SignIn
                state.linked && (state.cloudUserId != owner || state.relayUrl?.trimEnd('/')?.let { it != relayOrigin } == true) -> ShareBlock.OtherAccount
                !has(Scope.RelayWrite) -> ShareBlock.Permission
                managed && !(option == SharingOption.Tunnel && change.action == LinkAction.Disconnect) -> ShareBlock.Policy
                option == SharingOption.Tunnel && !next && state.publishAgentActivity && throughTunnel -> ShareBlock.StopActivity
                change.action == LinkAction.Configure && ("relay:configure" !in scopes || state.linkableHere == false) ->
                    if (option == SharingOption.Tunnel && !next) ShareBlock.StopActivity else ShareBlock.ConfigureAtComputer
                change.action == LinkAction.Configure && !protectedRoute -> ShareBlock.ProtectedRoute
                else -> null
            }
        }
        return ShareChoice(enabled, block(true), block(false))
    }
}
