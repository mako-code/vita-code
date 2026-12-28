package dev.mako.vita.protocol

import kotlinx.coroutines.runBlocking
import mockwebserver3.MockResponse
import mockwebserver3.MockWebServer
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Every error whose sentence the server keeps to itself, as it arrives. */
class RequestErrorsTest {
    private val file = """"resource":{"_tag":"workspace-file","threadId":"t","path":"src/ui/logo.svg"}"""
    private val vcs = """"operation":"diff","command":"git","cwd":"/work/shop","argumentCount":3"""
    private val terminal = """"threadId":"t","terminalId":"term-1""""
    private val editor = """"editor":"devin""""

    private val table = listOf(
        "AssetPreviewTypeValidationError" to file to "logo.svg can’t be previewed. Only pictures, videos, audio, web pages and PDFs can.",
        "AssetWorkspaceAssetNotFoundError" to file to "logo.svg is no longer there.",
        "AssetWorkspaceAssetNotFoundError" to """"resource":{"_tag":"tool-output-image","threadId":"t"}""" to "The file is no longer there.",
        "AssetWorkspaceAssetNotFoundError" to """"resource":{"_tag":"tool-output-image"},"checkedPath":"/tmp/shot.png"""" to "shot.png is no longer there.",
        "AssetAttachmentNotFoundError" to """"resource":{"_tag":"attachment","attachmentId":"a"}""" to "This attachment is no longer on the computer.",
        "AssetWorkspaceContextNotFoundError" to file to "The computer no longer knows the folder of this thread.",
        "AssetProjectFaviconNotFoundError" to file to "The project’s icon couldn’t be loaded.",
        "AssetProjectFaviconResolutionError" to "$file,\"cause\":{}" to "The project’s icon couldn’t be loaded.",
        "AssetProjectFaviconInspectionError" to "$file,\"cause\":{}" to "The project’s icon couldn’t be loaded.",
        "AssetWorkspacePathValidationError" to "$file,\"cause\":{}" to "logo.svg lies outside the project’s folder.",
        "AssetWorkspaceResolutionError" to "$file,\"cause\":{}" to "The computer couldn’t open logo.svg.",
        "AssetWorkspaceRootNormalizationError" to "$file,\"cause\":{}" to "The computer couldn’t open logo.svg.",
        "AssetWorkspaceContextResolutionError" to "$file,\"cause\":{}" to "The computer couldn’t open logo.svg.",
        "AssetWorkspaceAssetInspectionError" to """"resource":{"_tag":"attachment"},"cause":{}""" to "The computer couldn’t open the file.",
        "AssetGitHubMediaUrlValidationError" to "" to "The computer can’t load this media from its site.",
        "AssetSigningKeyLoadError" to "$file,\"cause\":{}" to "The computer couldn’t prepare the file. Restart T3 Code on it, then try again.",
        "AttachmentUploadSigningKeyError" to "\"cause\":{}" to "The computer couldn’t prepare the file. Restart T3 Code on it, then try again.",

        "ExternalLauncherCommandNotFoundError" to "$editor,\"command\":\"devin\"" to "Devin is not installed on the computer.",
        "ExternalLauncherRevealTargetMissingError" to "$editor,\"target\":\"/work/shop\"" to "There is nothing at /work/shop any more.",
        "ExternalLauncherUnknownEditorError" to editor to "The computer couldn’t open Devin.",
        "ExternalLauncherUnsupportedEditorError" to editor to "The computer couldn’t open Devin.",
        "ExternalLauncherEditorSpawnError" to "$editor,\"target\":\"/work/shop\",\"command\":\"devin\",\"args\":[]" to "The computer couldn’t open Devin.",
        "ExternalLauncherBrowserSpawnError" to """"target":"https://example.com","command":"open","args":[]""" to "The computer couldn’t open https://example.com.",
        "ExternalLauncherUnsupportedTargetError" to editor to "Devin can’t open a folder whose name has quotes or line breaks.",
        "ExternalLauncherNoDesktopSessionError" to "$editor,\"target\":\"/work\"" to "The computer can’t open Devin, because T3 Code runs there without a desktop.",

        "GitPullRequestMaterializationError" to """"cwd":"/work/shop","pullRequestNumber":12,"headRepository":null,"headBranch":"fix","localBranch":"pr-12-fix","cause":{}""" to
            "Pull request #12 couldn’t be checked out as pr-12-fix. Look at that branch on the computer, then try again.",
        "VcsProcessTimeoutError" to "$vcs,\"timeoutMs\":30000" to "Git took too long in shop. Try again.",
        "VcsProcessOutputLimitError" to "$vcs,\"stream\":\"stdout\",\"maxBytes\":1,\"observedBytes\":2" to "The changes in shop are too large to show.",
        "VcsProcessSpawnError" to "$vcs,\"cause\":{}" to "Git couldn’t start in shop. Check that it is installed on the computer.",
        "VcsProcessOutputReadError" to "$vcs,\"stream\":\"stdout\",\"cause\":{}" to "Git couldn’t finish in shop. Try again.",
        "VcsProcessMissingExitCodeError" to vcs to "Git couldn’t finish in shop. Try again.",
        "VcsProcessStdinWriteError" to "$vcs,\"stdinBytes\":4,\"cause\":{}" to "Git couldn’t finish in shop. Try again.",
        "VcsCheckpointStorageError" to """"operation":"capture","cwd":"/work/shop","stage":"publish","cause":{}""" to "Git couldn’t finish in shop. Try again.",

        "PullRequestUnavailableError" to """"reason":"cli-missing","provider":"github","requirement":"Install the GitHub CLI."""" to "Install the GitHub CLI.",
        "PullRequestUnavailableError" to """"reason":"cli-missing","provider":"gitlab"""" to "The computer has no tool set up for GitLab. Set it up there, then try again.",
        "PullRequestUnavailableError" to """"reason":"cli-unauthenticated","provider":"azure-devops"""" to "The computer is not signed in to Azure DevOps. Sign in there, then try again.",
        "PullRequestUnavailableError" to """"reason":"cli-unauthenticated"""" to "The computer can’t read this project’s Git host. Set it up there, then try again.",
        "PullRequestUnavailableError" to """"reason":"provider-unsupported"""" to "The pull requests of this project can’t be shown yet.",
        "PullRequestUnavailableError" to """"reason":"repository-without-project","host":"github.com","repository":"ada/shop"""" to "No project in T3 Code is on github.com yet. Add one to read its pull requests.",
        "PullRequestUnavailableError" to """"reason":"repository-without-project","repository":"ada/shop"""" to "ada/shop is not a project in T3 Code yet. Add it to read its pull requests.",
        "IssueUnavailableError" to """"reason":"tool-missing","tracker":"linear"""" to "The computer has no tool set up for Linear. Set it up there, then try again.",
        "IssueUnavailableError" to """"reason":"unauthenticated","tracker":"github"""" to "The computer is not signed in to GitHub. Sign in there, then try again.",
        "IssueUnavailableError" to """"reason":"unauthenticated"""" to "The computer can’t read this issue tracker. Connect it in the computer’s settings, then try again.",
        "IssueUnavailableError" to """"reason":"tracker-unsupported"""" to "The issues of this project can’t be shown yet.",

        "GuestShareCreateError" to """"reason":"disabled"""" to "Guest links are off. Turn them on in the computer’s settings.",
        "GuestShareCreateError" to """"reason":"connect_unavailable"""" to "Guest links need T3 Connect to be running on the computer.",
        "GuestShareCreateError" to """"reason":"thread_unavailable"""" to "This thread can’t be shared.",
        "GuestShareCreateError" to """"reason":"read_failed"""" to "The computer couldn’t read this thread. Try again.",
        "GuestShareCreateError" to """"reason":"changed"""" to "The link changed while it was being made. Try again.",
        "OrchestrationV2ForceStopThreadError" to """"threadId":"t","reason":"superseded"""" to "A new turn started, so nothing was stopped.",
        "OrchestrationV2ForceStopThreadError" to """"threadId":"t"""" to "The agent couldn’t be stopped. Try again.",
        "OrchestrationV2StopWorkflowError" to """"threadId":"t","subagentId":"s","reason":"not-running"""" to "This workflow is no longer running.",
        "OrchestrationV2StopWorkflowError" to """"threadId":"t","subagentId":"s","reason":"unsupported"""" to "This workflow can’t be stopped from here.",
        "OrchestrationV2StopWorkflowError" to """"threadId":"t","subagentId":"s","reason":"unavailable"""" to "The agent running this workflow is gone.",
        "OrchestrationV2StopWorkflowError" to """"threadId":"t","subagentId":"s","reason":"stop-failed"""" to "The workflow did not stop. Try again.",
        "OrchestrationV2GetNativeChildWorkError" to """"threadId":"t"""" to "The subagent’s work couldn’t be read. Try again.",
        "OrchestrationV2SearchThreadError" to "\"cause\":{}" to "This thread couldn’t be searched. Try again.",
        "ProviderUploadFeedbackError" to """"threadId":"t"""" to "The feedback couldn’t be sent. Try again.",
        "ServerPrepareTriageError" to "" to "The computer couldn’t write the files for the new thread. Check its free space, then try again.",

        "AgentFeedbackRequestError" to """"reason":"load_failed"""" to "The computer couldn’t load this request. Try again.",
        "AgentFeedbackRequestError" to """"reason":"feedback_off"""" to "Agent feedback is off, so nothing was sent.",
        "AgentFeedbackRequestError" to """"reason":"record_failed"""" to "The computer couldn’t save your answer. Try again.",
        "PeerLinkRequestError" to """"reason":"not_found"""" to "This request no longer exists.",
        "PeerLinkRequestError" to """"reason":"already_answered"""" to "This request was already answered.",
        "SecretRequestError" to """"reason":"fields_mismatch"""" to "This request asks for other values than this app knows. Update Vita Code, then try again.",
        "SecretRequestError" to """"reason":"agent_stopped"""" to "The agent that asked has stopped, so this secret can’t be used.",
        "SecretRequestError" to """"reason":"store_failed"""" to "The computer couldn’t store the secret. Try again.",
        "SecretRequestError" to """"reason":"reference_unreadable","provider":"1Password"""" to "The secret couldn’t be read from 1Password. Unlock it and try again, or type the value.",
        "SecretRequestError" to """"reason":"reference_unreadable"""" to "The secret couldn’t be read. Try again, or type the value.",
        "SecretRequestError" to """"reason":"read_failed"""" to "The secret couldn’t be read. Try again, or type the value.",
        "SecretRequestError" to """"reason":"record_failed"""" to "The secret is saved, but the request still looks open.",
        "SecretRequestError" to """"reason":"ref_expired"""" to "This secret can’t be used any more. Let the agent ask for it again.",

        "ServerSettingsError" to """"settingsPath":"/s.json","operation":"write-managed-setting","managedSetting":"a.b","managedBy":"Acme"""" to "Acme manages this setting, so it can’t be changed here.",
        "ServerSettingsError" to """"settingsPath":"/s.json","operation":"write-managed-setting"""" to "Your organization manages this setting, so it can’t be changed here.",
        "ServerSettingsError" to """"settingsPath":"/s.json","operation":"use-disallowed-provider","providerInstanceId":"claudeAgent"""" to "Your organization does not allow Claude.",
        "ServerSettingsError" to """"settingsPath":"/s.json","operation":"read-file","cause":{}""" to "The computer couldn’t read its settings. Restart T3 Code on it, then try again.",
        "ServerSettingsError" to """"settingsPath":"/s.json","operation":"write-file","cause":{}""" to "The computer couldn’t save its settings. Check its free space, then try again.",
        "ServerSelfUpdateError" to """"reason":"No network."""" to "T3 Code couldn’t be updated: No network.",
        "ServerProviderUpdateError" to """"provider":"codex","reason":"npm failed."""" to "Codex couldn’t be updated: npm failed.",

        "TerminalCwdNotFoundError" to """"cwd":"/work/gone"""" to "The folder /work/gone is gone. Restore it, then try again.",
        "TerminalCwdNotDirectoryError" to """"cwd":"/work/a.txt"""" to "/work/a.txt is not a folder.",
        "TerminalCwdStatError" to """"cwd":"/root","cause":{}""" to "The computer can’t open the folder /root.",
        "TerminalProviderInstanceNotFoundError" to """"providerInstanceId":"claudeAgent"""" to "Claude is not set up on this computer.",
        "TerminalProviderEnvironmentError" to """"providerInstanceId":"codex","cause":{}""" to "The computer couldn’t prepare the terminal for Codex.",
        "TerminalSessionLookupError" to terminal to "This terminal is no longer running.",
        "TerminalNotRunningError" to terminal to "This terminal is no longer running.",
        "TerminalProcessChangedError" to "" to "This terminal has started again. Try once more.",
        "TerminalHistoryError" to "$terminal,\"operation\":\"read\"" to "The computer couldn’t open what this terminal showed before.",
        "TerminalWriteError" to "$terminal,\"terminalPid\":4,\"cause\":{}" to "The terminal did not respond. Try again.",
        "TerminalResizeError" to "$terminal,\"terminalPid\":4,\"cols\":80,\"rows\":24,\"cause\":{}" to "The terminal did not respond. Try again.",

        "DeviceHostUnavailableError" to """"hostId":"ssh-1","hostLabel":"Studio Mac","reason":"SSH failed."""" to "Studio Mac is not available: SSH failed.",
        "DeviceHostUnavailableError" to """"hostId":"ssh-1","reason":"SSH failed."""" to "ssh-1 is not available: SSH failed.",
        "DevicePlatformUnavailableError" to """"hostId":"local","platform":"ios","reason":"Xcode is missing."""" to "iOS is not available: Xcode is missing.",
        "DeviceNotFoundError" to """"hostId":"local","deviceId":"d"""" to "The computer can’t find this device.",
        "DeviceOperationError" to """"operation":"list","reason":"hub_rejected","cause":{}""" to "The computer’s device tools couldn’t do that.",
        "DeviceOperationError" to """"operation":"list","reason":"package_manager_missing","cause":{}""" to
            "Device support needs npm, which this computer can’t find. Install Node.js on it, restart T3 Code, then try again.",
        "DeviceActionUnavailableError" to """"operation":"rotate","platform":"ios","reason":"helper_missing"""" to "The computer’s device tools are incomplete. Set up device support there again.",
        "DeviceActionUnavailableError" to """"operation":"rotate","platform":"android","reason":"unsupported"""" to "This device can’t do that.",
        "DeviceBootError" to """"hostId":"local","deviceId":"d","reason":"disk_space","cause":{}""" to "There is not enough free space on the computer to start this device.",
        "DeviceBootError" to """"hostId":"local","deviceId":"d","reason":"timeout","cause":{}""" to "This device didn’t start. Try again, or open another one.",
        "PreviewSessionLookupError" to """"threadId":"t","tabId":"b"""" to "This browser tab was closed.",
        "PreviewControlRequiredError" to """"tabId":"b"""" to "Take control of the browser tab first.",
        "PreviewInvalidUrlError" to """"inputLength":3,"reason":"parse","cause":{}""" to "That is not a web address.",

        "EnvironmentRequestInvalidError" to """"code":"invalid_request","reason":"invalid_command","traceId":"x"""" to "The computer didn’t accept this request. Update T3 Code and Vita Code, then try again.",
        "EnvironmentRequestInvalidError" to """"code":"invalid_request","reason":"speech_busy","traceId":"x"""" to "The computer is still busy with other speech. Try again in a moment.",
        "EnvironmentRequestInvalidError" to """"code":"invalid_request","reason":"speech_unavailable","traceId":"x"""" to "Speech is not available on this computer.",
        "EnvironmentRequestInvalidError" to """"code":"invalid_request","reason":"invalid_audio","traceId":"x"""" to "The computer couldn’t read the recording. Record it again.",
        "EnvironmentAuthInvalidError" to """"code":"auth_invalid","reason":"invalid_credential","traceId":"x"""" to "The computer no longer accepts this phone. Pair it again.",
        "EnvironmentScopeRequiredError" to """"code":"insufficient_scope","requiredScope":"access:write","traceId":"x"""" to "This phone was paired without the permission for this. Pair it again with full access.",
        "EnvironmentConnectApprovalPendingError" to """"code":"connect_approval_pending","traceId":"x"""" to "This phone is waiting for approval on the computer.",
        "EnvironmentOperationForbiddenError" to """"code":"operation_forbidden","reason":"current_session_revoke_not_allowed","traceId":"x"""" to "This phone can’t end its own access.",
        "EnvironmentResourceNotFoundError" to """"code":"not_found","reason":"thread_not_found","traceId":"x"""" to "This thread no longer exists on the computer.",
        "EnvironmentInternalError" to """"code":"internal_error","reason":"internal_error","traceId":"x"""" to "The computer ran into an error. Try again.",
        "EnvironmentInternalError" to """"code":"internal_error","reason":"internal_error","detail":"The disk is full.","traceId":"x"""" to "The disk is full.",
        "OpenRouterSignInError" to """"reason":"expired"""" to "The sign-in to OpenRouter took too long. Sign in again.",
        "OpenRouterSignInError" to """"reason":"rejected"""" to "OpenRouter didn’t accept the sign-in. Sign in again.",
        "OpenRouterSignInError" to """"reason":"unavailable"""" to "OpenRouter can’t be reached. Try again.",
        "CloudSpeechError" to """"provider":"openai","reason":"missing-key"""" to "Add your OpenAI API key in Settings, Voice.",
        "CloudSpeechError" to """"provider":"xai","reason":"unreadable-key"""" to "The computer’s key vault is locked. The recording was not sent to xAI.",
        "CloudSpeechError" to """"provider":"xai","reason":"key-changed"""" to "The xAI API key changed before the recording was sent. Try again.",
        "CloudSpeechError" to """"provider":"elevenlabs","reason":"unavailable"""" to "ElevenLabs couldn’t turn the recording into text. Try again later.",
        "CloudSpeechError" to """"provider":"openai","reason":"rejected-key"""" to "OpenAI rejected the API key. Check its permissions and billing.",
        "CloudSpeechError" to """"provider":"openrouter","reason":"rate-limit"""" to "OpenRouter reached a usage limit. Try again later.",
        "CloudSpeechError" to """"provider":"elevenlabs","reason":"model-unavailable"""" to "Choose another speech model for ElevenLabs in Settings, Voice.",
        "CloudSpeechError" to """"provider":"openai","reason":"from-the-future"""" to "OpenAI couldn’t turn the recording into text. Try again later.",
    )

    @Test
    fun `puts every bare error into words`() {
        for ((sent, expected) in table) {
            val (tag, facts) = sent
            val wire = """{"_tag":"$tag"${if (facts.isEmpty()) "" else ",$facts"}}"""
            val said = requestError(WireJson.parseToJsonElement(wire).obj()!!)
            assertEquals(wire, expected, said)
            assertFalse(wire, tag in said!!)
        }
    }

    @Test
    fun `answers something for reasons it has never heard of`() {
        for (tag in table.map { it.first.first }.distinct() - "CloudSpeechError") {
            val said = requestError(WireJson.parseToJsonElement("""{"_tag":"$tag","reason":"from-the-future","operation":"from-the-future"}""").obj()!!)
            assertFalse(tag, said.isNullOrBlank())
        }
        assertNull(requestError(WireJson.parseToJsonElement("""{"_tag":"SomethingElse"}""").obj()!!))
        // Without a service it knows by name there is nobody to speak of.
        for (facts in listOf("", ""","provider":"from-the-future"""")) assertNull(facts, requestError(WireJson.parseToJsonElement("""{"_tag":"CloudSpeechError","reason":"missing-key"$facts}""").obj()!!))
    }

    @Test
    fun `an answer without a reason is explained by its status`() = MockWebServer().use { server ->
        server.start()
        val api = EnvironmentApi(OkHttpClient(), server.url("/"), SoftwareDpopKey.generate())
        fun answer(code: Int, body: String): HttpStatusException = runBlocking {
            server.enqueue(MockResponse(code = code, body = body))
            try {
                api.execute(Request.Builder().url(server.url("/")).build())
                throw AssertionError("$code passed")
            } catch (error: HttpStatusException) {
                error
            }
        }
        val expected = mapOf(
            400 to "The computer didn’t accept this request. Update T3 Code and Vita Code, then try again.",
            401 to "The computer no longer accepts this phone. Pair it again.",
            403 to "The computer doesn’t let this phone do that.",
            404 to "The computer couldn’t find this.",
            413 to "This is too large for the computer to accept.",
            429 to "The computer got too many requests at once. Wait a moment, then try again.",
            500 to "The computer ran into an error. Try again.",
            502 to "The computer can’t be reached right now. A tunnel or proxy on the way answered instead. Try again in a moment.",
        )
        for ((code, sentence) in expected) for (body in listOf("", "<html>$code Bad</html>", "{}")) {
            val error = answer(code, body)
            assertEquals(sentence, error.message)
            assertEquals(code, error.status)
            assertFalse(error.explained)
        }
        assertEquals(setOf(401, 403, 413, 429, 502), expected.keys.filter { answer(it, "").saysWhy }.toSet())
        val known = answer(503, """{"_tag":"IssueUnavailableError","reason":"unauthenticated","tracker":"linear"}""")
        assertEquals("The computer is not signed in to Linear. Sign in there, then try again.", known.message)
        assertTrue(known.explained && known.saysWhy)
    }
}
