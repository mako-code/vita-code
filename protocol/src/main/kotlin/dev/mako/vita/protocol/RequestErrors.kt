package dev.mako.vita.protocol

import dev.mako.vita.protocol.review.Forge
import dev.mako.vita.protocol.review.trackerLabel
import kotlinx.serialization.json.JsonObject

private val speechServices = mapOf("openai" to "OpenAI", "xai" to "xAI", "openrouter" to "OpenRouter", "elevenlabs" to "ElevenLabs")

/**
 * Why the computer turned a request down. Many errors arrive as bare facts, because the server
 * leaves the sentence to whoever shows it. Null for one that is not known here.
 */
internal fun requestError(error: JsonObject): String? {
    val words = RequestWords.current
    fun fact(name: String) = error[name].str().orEmpty().trim()
    fun has(name: String) = fact(name).isNotEmpty()
    val tag = error["_tag"].str().orEmpty()
    val reason = fact("reason")
    val file = (error["resource"].obj()?.get("path").str() ?: error["checkedPath"].str())?.let(::folderName)?.ifEmpty { null }
    val folder = folderName(fact("cwd"))
    return when (tag) {
        // Files and attachments
        "AssetPreviewTypeValidationError" -> file?.let(words::noPreview) ?: words.fileNotOpened()
        "AssetWorkspaceAssetNotFoundError" -> file?.let(words::fileGone) ?: words.someFileGone()
        "AssetAttachmentNotFoundError" -> words.attachmentGone()
        "AssetWorkspaceContextNotFoundError" -> words.workspaceGone()
        "AssetProjectFaviconNotFoundError", "AssetProjectFaviconResolutionError", "AssetProjectFaviconInspectionError" -> words.projectIconFailed()
        "AssetWorkspacePathValidationError" -> file?.let(words::fileOutside) ?: words.fileNotOpened()
        "AssetWorkspaceResolutionError", "AssetWorkspaceRootNormalizationError", "AssetWorkspaceContextResolutionError", "AssetWorkspaceAssetInspectionError" ->
            file?.let(words::notOpened) ?: words.fileNotOpened()
        "AssetGitHubMediaUrlValidationError" -> words.mediaRefused()
        "AssetSigningKeyLoadError", "AttachmentUploadSigningKeyError" -> words.fileKeyFailed()

        // Editors on the computer
        "ExternalLauncherCommandNotFoundError" -> words.editorMissing(editor(fact("editor")))
        "ExternalLauncherRevealTargetMissingError" -> words.pathGone(fact("target"))
        "ExternalLauncherUnknownEditorError", "ExternalLauncherUnsupportedEditorError", "ExternalLauncherEditorSpawnError" -> words.notOpened(editor(fact("editor")))
        "ExternalLauncherBrowserSpawnError" -> words.notOpened(fact("target"))
        "ExternalLauncherUnsupportedTargetError" -> words.editorPathRefused(editor(fact("editor")))
        "ExternalLauncherNoDesktopSessionError" -> words.noDesktop(editor(fact("editor")))

        // Git
        "GitPullRequestMaterializationError" -> words.pullNotCheckedOut(error["pullRequestNumber"].toString(), fact("localBranch"))
        "VcsProcessTimeoutError" -> words.gitSlow(folder)
        "VcsProcessOutputLimitError" -> words.gitTooMuch(folder)
        "VcsProcessSpawnError" -> words.gitNotStarted(folder)
        "VcsProcessOutputReadError", "VcsProcessMissingExitCodeError", "VcsProcessStdinWriteError", "VcsCheckpointStorageError" -> words.gitNotFinished(folder)

        // Pull requests and issues
        "PullRequestUnavailableError" -> when (reason) {
            // The server knows which tool is missing and says how to get it.
            "cli-missing" -> fact("requirement").ifEmpty { service(fact("provider"))?.let(words::hostToolMissing) ?: words.gitHostNotSetUp() }
            "cli-unauthenticated" -> fact("requirement").ifEmpty { service(fact("provider"))?.let(words::hostSignIn) ?: words.gitHostNotSetUp() }
            "repository-without-project" ->
                if (has("host")) words.noProjectOnHost(fact("host")) else if (has("repository")) words.notAProject(fact("repository")) else words.pullsUnsupported()
            else -> words.pullsUnsupported()
        }
        "IssueUnavailableError" -> when (reason) {
            "tool-missing" -> tracker(fact("tracker"))?.let(words::hostToolMissing) ?: words.trackerNotSetUp()
            "unauthenticated" -> tracker(fact("tracker"))?.let(words::hostSignIn) ?: words.trackerNotSetUp()
            else -> words.issuesUnsupported()
        }

        // Threads and agents
        "GuestShareCreateError" -> when (reason) {
            "disabled" -> words.guestLinksOff()
            "connect_unavailable" -> words.guestLinksNeedConnect()
            "thread_unavailable" -> words.threadNotShared()
            "changed" -> words.guestLinkChanged()
            else -> words.threadUnread()
        }
        "OrchestrationV2ForceStopThreadError" -> if (reason == "superseded") words.newTurnStarted() else words.agentNotStopped()
        "OrchestrationV2StopWorkflowError" -> when (reason) {
            "not-running" -> words.workflowOver()
            "unsupported" -> words.workflowFixed()
            "unavailable" -> words.workflowAgentGone()
            else -> words.workflowNotStopped()
        }
        "OrchestrationV2GetNativeChildWorkError" -> words.subagentUnread()
        "OrchestrationV2SearchThreadError" -> words.threadNotSearched()
        "ProviderUploadFeedbackError" -> words.feedbackNotSent()
        "ServerPrepareTriageError" -> words.triageNotPrepared()

        // What agents ask for
        "AgentFeedbackRequestError", "PeerLinkRequestError", "SecretRequestError" -> when (reason) {
            "load_failed" -> words.requestUnread()
            "not_found" -> words.requestGone()
            "already_answered" -> words.requestAnswered()
            "feedback_off" -> words.agentFeedbackOff()
            "record_failed" -> if (tag == "SecretRequestError") words.secretRequestOpen() else words.answerNotSaved()
            "fields_mismatch" -> words.secretFieldsChanged()
            "agent_stopped" -> words.secretAgentStopped()
            "store_failed" -> words.secretNotStored()
            "reference_unreadable" -> if (has("provider")) words.secretLocked(fact("provider")) else words.secretUnread()
            "read_failed" -> words.secretUnread()
            else -> if (tag == "SecretRequestError") words.secretSpent() else words.answerNotSaved()
        }

        // Settings and updates
        "ServerSettingsError" -> when (fact("operation")) {
            "write-managed-setting" -> if (has("managedBy")) words.settingManagedBy(fact("managedBy")) else words.settingManaged()
            "use-disallowed-provider" -> words.providerForbidden(fact("providerLabel").ifEmpty { providerName(fact("providerInstanceId")) })
            "normalize", "check-exists", "read-file", "read-provider-history", "read-project-settings", "read-secret" -> words.settingsUnread()
            else -> words.settingsNotSaved()
        }
        "ServerSelfUpdateError" -> words.updateFailed("T3 Code", reason)
        "ServerProviderUpdateError" -> words.updateFailed(providerName(fact("provider")), reason)

        // Terminals
        "TerminalCwdNotFoundError" -> words.folderMissing(fact("cwd"))
        "TerminalCwdNotDirectoryError" -> words.notAFolder(fact("cwd"))
        "TerminalCwdStatError" -> words.folderClosed(fact("cwd"))
        "TerminalProviderInstanceNotFoundError" -> words.providerMissing(providerName(fact("providerInstanceId")))
        "TerminalProviderEnvironmentError" -> words.terminalNotPrepared(providerName(fact("providerInstanceId")))
        "TerminalSessionLookupError", "TerminalNotRunningError" -> words.terminalEnded()
        "TerminalProcessChangedError" -> words.terminalRestarted()
        "TerminalHistoryError" -> words.terminalHistoryFailed()
        "TerminalWriteError", "TerminalResizeError" -> words.terminalSilent()

        // Devices and browser tabs
        "DeviceHostUnavailableError" -> words.hostUnavailable(fact("hostLabel").ifEmpty { fact("hostId") }, reason)
        "DevicePlatformUnavailableError" -> words.hostUnavailable(if (fact("platform") == "ios") "iOS" else "Android", reason)
        "DeviceNotFoundError" -> words.deviceMissing()
        "DeviceOperationError" -> if (reason == "package_manager_missing") words.npmMissing() else words.deviceToolsFailed()
        "DeviceActionUnavailableError" -> if (reason == "helper_missing") words.deviceHelperMissing() else words.deviceCannot()
        "DeviceBootError" -> if (reason == "disk_space") words.deviceNoSpace() else words.deviceNotStarted()
        "PreviewSessionLookupError" -> words.tabGone()
        "PreviewControlRequiredError" -> words.tabControlled()
        "PreviewInvalidUrlError" -> words.notAnAddress()

        // Requests that are not calls
        "EnvironmentRequestInvalidError" -> when (reason) {
            "speech_busy" -> words.speechBusy()
            "speech_unavailable" -> words.speechUnavailable()
            "invalid_audio" -> words.recordingUnread()
            else -> words.requestNotUnderstood()
        }
        "EnvironmentAuthInvalidError" -> words.phoneRefused()
        "EnvironmentScopeRequiredError" -> words.permissionMissing()
        "EnvironmentConnectApprovalPendingError" -> words.approvalPending()
        "EnvironmentOperationForbiddenError" -> words.ownAccessKept()
        "EnvironmentResourceNotFoundError" -> words.threadGone()
        "EnvironmentInternalError" -> fact("detail").ifEmpty { words.computerFailed() }
        "OpenRouterSignInError" -> when (reason) {
            "expired" -> words.signInExpired("OpenRouter")
            "rejected" -> words.signInRefused("OpenRouter")
            else -> words.serviceUnreachable("OpenRouter")
        }
        "CloudSpeechError" -> speechServices[fact("provider")]?.let { service ->
            when (reason) {
                "missing-key" -> threadWords.speechMissingKey(service)
                "unreadable-key" -> words.speechKeyLocked(service)
                "key-changed" -> words.speechKeyChanged(service)
                "rejected-key" -> threadWords.speechRejectedKey(service)
                "rate-limit" -> threadWords.speechRateLimit(service)
                "model-unavailable" -> threadWords.speechModelGone(service)
                else -> words.transcriptionFailed(service)
            }
        }
        else -> null
    }
}

/** What a refusal means when its [status] is all there is to go by. */
fun statusError(status: Int): String = with(RequestWords.current) {
    when (status) {
        401 -> phoneRefused()
        403 -> phoneNotAllowed()
        404, 410 -> notFound()
        413 -> tooLarge()
        429 -> tooManyRequests()
        // The computer itself never answers with these unless it also says why.
        in 502..504 -> answeredInstead()
        in 500..599 -> computerFailed()
        else -> requestNotUnderstood()
    }
}

private fun service(kind: String): String? = kind.takeIf { it.isNotEmpty() && it != "unknown" }?.let { Forge.known(it)?.label ?: it }
private fun tracker(kind: String): String? = kind.takeIf { it.isNotEmpty() }?.let(::trackerLabel)

/** Editors arrive as ids such as `devin`. */
private fun editor(id: String): String = id.replaceFirstChar { it.uppercase() }
