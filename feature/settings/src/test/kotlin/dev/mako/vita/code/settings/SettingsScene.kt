package dev.mako.vita.code.settings

import androidx.compose.runtime.Composable
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.EnvironmentConnection
import dev.mako.vita.code.data.Graph
import dev.mako.vita.code.data.Link
import dev.mako.vita.code.data.ReadAloudSettings
import dev.mako.vita.code.data.SavedEnvironment
import dev.mako.vita.code.ui.Route
import dev.mako.vita.protocol.Credential
import dev.mako.vita.protocol.SavedRoute
import dev.mako.vita.protocol.ServerConfig
import dev.mako.vita.protocol.Shell
import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.obj
import kotlinx.serialization.json.JsonObject

/** Tower Mac with settings of its own and everything a computer can offer. */
internal fun Graph.settledMac(cleanup: Boolean = false) {
    val connection = studioMac()
    val more = WireJson.parseToJsonElement(
        """{"environment":{"serverVersion":"0.1.18","capabilities":{"environmentName":true,"environmentIcon":true,"agentFeedback":true,"threadGroups":true,"fastWorktreeCheckout":true,"scheduledTaskThreadModes":true,"oneTimeSchedules":true,"scheduledTaskGateScripts":true,"deleteOldToolCalls":true,"threadAutoSettlementScope":true}},
        "settings":{"projectSettingsFolded":true,"projectSettingsOverrides":{},"defaultModelSelection":null,"fallbackModelSelection":null,"threadTitleInstructions":"","addProjectBaseDirectory":"","sidebarAutoSettleKeepPullRequests":false,
        "usageLimitSources":{},"textGenerators":{},"defaultRuntimeMode":"full-access","defaultThreadEnvMode":"worktree","responseStreamingMode":"paragraph","enableAgentBrowserAccess":true,"promptSuggestionsEnabled":false,
        "autoResumeLimitedThreads":true,"snoozeLimitedThreads":false,"sidebarAutoSettleOnMerge":true,"sidebarAutoSettleAfterDays":14,"newWorktreesStartFromOrigin":true,"worktreeSubmodules":"recursive",
        "branchNamingMode":"static","branchNamePrefix":"sam","pullRequestMergeMethod":"squash",
        "sourceControlWritingStyle":{"mode":"custom","customInstructions":"Short subjects.","followChangeRequestTemplates":true},"sourceControlWriterModelSelection":null,
        "reviewGuidesEnabled":true,"reviewGuideModelSelection":null,"reviewGuideInstructions":"","defaultAutoPull":true,"removeAgentCreditsOnMerge":false,"keepAwakeWhileAgentsWork":true,"enableProviderUpdateChecks":true,
        "codexMcpToolApprovals":[{"tool":"create_issue","instanceId":"codex","projectId":"p"},{"tool":"search","instanceId":"codex","projectId":"p"}]}}""",
    ).obj()!!
    val settled = ServerConfig.of(more)
    val settings = if (!cleanup) settled.settings else {
        connection.set("_descriptor", dev.mako.vita.protocol.EnvironmentDescriptor(
            environmentId = connection.id,
            label = connection.saved.label,
            capabilities = WireJson.parseToJsonElement("""{"freshContext":true}""").obj()!!,
        ))
        val model = WireJson.parseToJsonElement("""{"instanceId":"codex","model":"small"}""")
        JsonObject(settled.settings + ("speechPostProcessingModelSelection" to model) + ("textGenerationModelSelection" to AutomaticText))
    }
    connection.set("_config", connection.config.value!!.copy(settings = settings, capabilities = settled.capabilities, serverVersion = settled.serverVersion))
    prefs[DevicePrefs.readAloud] = ReadAloudSettings(provider = "system")
}

/** Tower Mac and a laptop beside it, which decides some things in another way. */
internal fun Graph.twoComputers() {
    settledMac()
    val mac = environments.connections.value!!.single()
    val make = environments.javaClass.declaredMethods.first { it.name == "connection" && it.parameterCount == 1 }.apply { isAccessible = true }
    val laptop = make.invoke(environments, SavedEnvironment("laptop", "Laptop", listOf(SavedRoute("lan", "http://192.168.1.21:3773/", Credential.Bearer("x"))), enabled = false)) as EnvironmentConnection
    val config = mac.config.value!!
    val other = """{"defaultRuntimeMode":"approval-required","sidebarAutoSettleOnMerge":true,"sidebarAutoSettleAfterDays":3}"""
    laptop.set("_link", Link.Online)
    laptop.set("_config", config.copy(settings = JsonObject(config.settings.orEmpty() + WireJson.parseToJsonElement(other).obj()!!)))
    laptop.set("_scopes", mac.scopes.value)
    environments.set("_connections", listOf(mac, laptop))
}

/** One page of the settings, as a link opens it. */
@Composable
internal fun Settings(link: String?) = SettingsScreen(Route.Settings(link, "mac"))
