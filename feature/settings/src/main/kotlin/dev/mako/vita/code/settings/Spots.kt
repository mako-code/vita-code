package dev.mako.vita.code.settings

import android.content.res.Resources
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.HomeTab
import dev.mako.vita.code.composer.R as ComposerR
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.PictureHosts
import dev.mako.vita.code.data.Pref
import dev.mako.vita.code.data.ProjectGrouping
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.motion.Beat
import dev.mako.vita.code.ui.motion.Springs
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.sign.TileShow
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.ThemeMode
import dev.mako.vita.code.ui.theme.Vita
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.WaveSet
import dev.mako.vita.code.ui.theme.WaveSettings
import dev.mako.vita.protocol.ComposerWords
import dev.mako.vita.protocol.review.mergeMethodLabel
import dev.mako.vita.protocol.bool
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.str
import kotlinx.coroutines.delay
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonPrimitive

/** What a setting is made of. From this its row is drawn, its value read and its choices searched. */
internal sealed interface Kind {
    class Toggle(val pref: Pref<Boolean>) : Kind
    /** More than four choices open as a menu, unless they belong together and it [unfolds]. */
    class OneOf<T>(val pref: Pref<T>, val unfolds: Boolean = false, val choices: (Resources) -> List<Choice<T>>) : Kind

    /** The same on every computer in the scope. */
    class ServerToggle(val key: String) : Kind

    /** Null is "inherit", which a project cannot choose. */
    class ServerOneOf(val key: String, val choices: (Resources, ScopeState) -> List<Choice<String?>>) : Kind

    /** Drawn by its page. */
    data object Own : Kind
}

/**
 * Every single setting, with the page and the part of it where its row is. The search opens it there. It is also
 * found by the names in [old], which it had in earlier versions or has in T3 Code.
 */
internal enum class Spot(val page: String, val section: String, val title: Int, val note: Int = 0, val kind: Kind = Kind.Own, val old: List<Int> = emptyList()) {
    /** What the settings on a page are changed for. It begins that part of every such page. */
    Scope(SettingsPages.Computers, Applies, R.string.settings_scope_title),
    Awake(SettingsPages.Computers, "behaviour", R.string.settings_awake, R.string.settings_awake_detail, Kind.ServerToggle("keepAwakeWhileAgentsWork")),
    ContinueThreads(SettingsPages.Computers, "behaviour", R.string.settings_continue, R.string.settings_continue_detail, Kind.ServerToggle("continueThreadsAfterServerUpdate")),
    AgentChecks(SettingsPages.Computers, Advanced, R.string.settings_agent_checks, R.string.settings_provider_checks_detail, Kind.ServerToggle("enableProviderUpdateChecks"), listOf(R.string.settings_provider_checks)),
    Reports(SettingsPages.Computers, Advanced, R.string.settings_reports, old = listOf(R.string.settings_feedback, R.string.settings_feedback_ask, R.string.settings_feedback_auto)),

    MachineWays(SettingsPages.Computer, "routes", R.string.settings_ways, old = listOf(R.string.settings_route_add, R.string.settings_route_change, R.string.settings_pair_again, R.string.settings_address)),
    MachineOn(SettingsPages.Computer, "use", R.string.settings_machine_on),
    MachineName(SettingsPages.Computer, "identity", R.string.computer_name),
    MachineIcon(SettingsPages.Computer, "identity", R.string.computer_icon),
    MachineAddress(SettingsPages.Computer, "identity", R.string.computer_mcp),
    MachinePin(SettingsPages.Computer, "use", R.string.settings_machine_pin),
    MachineVersion(SettingsPages.Computer, "version", R.string.settings_check_version, old = listOf(R.string.settings_update, R.string.settings_updates)),
    MachineAgents(SettingsPages.Computer, "providers", R.string.settings_agent_versions, old = listOf(R.string.settings_page_providers, R.string.settings_updates)),
    MachineRights(SettingsPages.Computer, "access", R.string.settings_your_permissions, old = listOf(ComposerR.string.composer_permissions, R.string.settings_access)),
    MachineRouting(SettingsPages.Computer, "access", R.string.settings_routing, old = listOf(R.string.settings_routing_read, R.string.settings_routing_act)),
    MachineLinked(SettingsPages.Computer, "linked", R.string.settings_linked, old = listOf(R.string.settings_link_several, R.string.settings_link_title)),
    MachineRemove(SettingsPages.Computer, "remove", R.string.settings_machine_remove),

    DefaultModel(SettingsPages.Agents, "models", R.string.settings_default_model),
    FallbackModel(SettingsPages.Agents, "models", R.string.settings_default_fallback),
    TextModel(SettingsPages.Agents, "titles", R.string.settings_default_text),
    TitleInstructions(SettingsPages.Agents, "titles", R.string.settings_default_titles),
    Permissions(
        SettingsPages.Agents, "may", R.string.settings_agents_may, kind = Kind.ServerOneOf("defaultRuntimeMode") { text, state -> runtimeChoices(state.targets.mapNotNull { it.policy }, text) },
        old = listOf(ComposerR.string.composer_permissions, ComposerR.string.composer_mode_asks, ComposerR.string.composer_mode_edits, ComposerR.string.composer_mode_auto),
    ),
    Workspace(SettingsPages.Agents, "more", R.string.settings_where, kind = Kind.ServerOneOf("defaultThreadEnvMode") { text, _ ->
        listOf(
            Choice(null, text.getString(R.string.settings_where_project), text.getString(R.string.settings_where_project_detail)),
            Choice("local", text.getString(R.string.settings_where_folder), text.getString(R.string.settings_where_folder_detail)),
            Choice("worktree", text.getString(R.string.settings_where_copy), text.getString(R.string.settings_where_copy_detail)),
        )
    }, old = listOf(R.string.settings_workspace, R.string.settings_inherit, R.string.settings_workspace_local, R.string.settings_workspace_worktree, R.string.settings_worktrees_new)),
    BrowserAccess(SettingsPages.Agents, "may", R.string.settings_browser_use, R.string.settings_browser_use_detail, Kind.ServerToggle("enableAgentBrowserAccess"), listOf(R.string.settings_browser_access)),
    FromRemote(SettingsPages.Agents, "more", R.string.settings_copies_remote, R.string.settings_copies_remote_detail, Kind.ServerToggle("newWorktreesStartFromOrigin"), listOf(R.string.settings_from_remote)),
    Approvals(SettingsPages.Agents, "may", R.string.settings_always_allowed, old = listOf(R.string.settings_approvals)),
    AutoResume(SettingsPages.Agents, "limits", R.string.settings_limit_go_on, R.string.settings_auto_resume_detail, Kind.ServerToggle("autoResumeLimitedThreads"), listOf(R.string.settings_auto_resume, R.string.settings_limits)),
    SnoozeLimited(SettingsPages.Agents, "limits", R.string.settings_snooze_limited, kind = Kind.ServerToggle("snoozeLimitedThreads"), old = listOf(R.string.settings_limits)),
    Streaming(SettingsPages.Agents, Advanced, R.string.settings_streaming, kind = Kind.ServerOneOf("responseStreamingMode") { text, _ ->
        listOf(
            Choice("paragraph", text.getString(R.string.settings_streaming_paragraph), text.getString(R.string.settings_streaming_paragraph_detail)),
            Choice("turn", text.getString(R.string.settings_streaming_turn), text.getString(R.string.settings_streaming_turn_detail)),
        )
    }),
    Suggest(SettingsPages.Agents, Advanced, R.string.settings_suggest, R.string.settings_suggest_cost, Kind.ServerToggle("promptSuggestionsEnabled")),
    Submodules(SettingsPages.Agents, Advanced, R.string.settings_submodules, kind = Kind.ServerOneOf("worktreeSubmodules") { text, _ ->
        listOf(
            Choice(null, text.getString(R.string.settings_where_project), text.getString(R.string.settings_submodules_inherit)),
            Choice("recursive", text.getString(R.string.settings_submodules_recursive), text.getString(R.string.settings_submodules_recursive_detail)),
            Choice("top-level", text.getString(R.string.settings_submodules_top), text.getString(R.string.settings_submodules_top_detail)),
            Choice("none", text.getString(R.string.settings_submodules_none), text.getString(R.string.settings_submodules_none_detail)),
        )
    }, old = listOf(R.string.settings_inherit)),
    WorktreeFolder(SettingsPages.Worktrees, "location", R.string.worktrees_folder, old = listOf(R.string.worktrees_location)),
    WorktreeCleanup(
        SettingsPages.Worktrees, "cleanup", R.string.worktrees_delete,
        old = listOf(R.string.worktrees_now, R.string.worktrees_rules, R.string.worktrees_keep) + CleanupRule.entries.map { it.title },
    ),
    AgentAdd(SettingsPages.Providers, "providers", R.string.agent_add),
    AgentEdit(SettingsPages.Providers, "providers", R.string.agent_edit),
    QuotaSource(SettingsPages.Providers, "usageLimitSources", R.string.service_add_limits, R.string.service_limits),
    TextGenerator(SettingsPages.Providers, "textGenerators", R.string.service_add_writing, R.string.service_writing),
    AcpAdd(SettingsPages.Providers, "providers", R.string.acp_add, R.string.acp_registry),
    ClaudeAdd(SettingsPages.Providers, "accounts", R.string.settings_claude_add),
    TaskNew(SettingsPages.Tasks, "new", R.string.settings_task_new),
    Gateway(SettingsPages.Tools, "gateway", R.string.settings_labs_gateway),

    FollowUp(SettingsPages.Chat, "sending", R.string.settings_follow_up, kind = Kind.OneOf(DevicePrefs.followUp) { text ->
        listOf(
            Choice(dev.mako.vita.code.data.FollowUp.Steer, text.getString(R.string.settings_right_away), text.getString(R.string.settings_right_away_detail)),
            Choice(dev.mako.vita.code.data.FollowUp.Queue, text.getString(R.string.settings_when_done), text.getString(R.string.settings_when_done_detail)),
        )
    }, old = listOf(R.string.settings_steer, R.string.settings_queue)),
    LastProject(SettingsPages.Chat, "sending", R.string.settings_last_project, kind = Kind.Toggle(DevicePrefs.useLastProject)),
    ToolCalls(SettingsPages.Chat, "reading", R.string.settings_tool_calls, kind = Kind.OneOf(DevicePrefs.toolCalls) { text ->
        listOf(
            Choice(dev.mako.vita.code.data.ToolCalls.ShowAll, text.getString(R.string.settings_tool_calls_all), text.getString(R.string.settings_tool_calls_all_detail)),
            Choice(dev.mako.vita.code.data.ToolCalls.HideSuccessful, text.getString(R.string.settings_tool_calls_failed), text.getString(R.string.settings_tool_calls_failed_detail)),
            Choice(dev.mako.vita.code.data.ToolCalls.HideAll, text.getString(R.string.settings_tool_calls_none), text.getString(R.string.settings_tool_calls_none_detail)),
            Choice(dev.mako.vita.code.data.ToolCalls.Zen, text.getString(R.string.settings_tool_calls_zen), text.getString(R.string.settings_tool_calls_zen_detail)),
        )
    }),
    ChatSample(SettingsPages.Chat, "sample", R.string.settings_sample_play, old = listOf(R.string.settings_sample_title)),
    PastAgents(SettingsPages.Chat, "agents", R.string.settings_past_agents, kind = Kind.Toggle(DevicePrefs.pastAgents)),
    CompactAgents(SettingsPages.Chat, "agents", R.string.settings_compact_agents, kind = Kind.Toggle(DevicePrefs.compactAgents)),
    SentColor(SettingsPages.Chat, "reading", R.string.settings_sent_color, old = listOf(R.string.settings_bubble_colors)),
    ReplyColor(SettingsPages.Chat, "reading", R.string.settings_reply_color, old = listOf(R.string.settings_bubble_colors, R.string.settings_quiet_bubbles)),
    CloseReplies(SettingsPages.Chat, "reading", R.string.settings_close_replies, kind = Kind.Toggle(DevicePrefs.closeReplies)),
    LargeReplies(SettingsPages.Chat, "reading", R.string.settings_large_replies, kind = Kind.Toggle(DevicePrefs.largeReplies)),
    ChatBubbles(SettingsPages.Chat, "reading", R.string.settings_chat_bubbles, R.string.settings_chat_bubbles_detail, Kind.Toggle(DevicePrefs.chatBubbles)),
    FoldTurns(SettingsPages.Chat, "reading", R.string.settings_fold_turns, kind = Kind.OneOf(DevicePrefs.foldTurns, unfolds = true) { text ->
        listOf(
            Choice(dev.mako.vita.protocol.FoldTurns.Never, text.getString(R.string.settings_fold_never), text.getString(R.string.settings_fold_never_detail)),
            Choice(dev.mako.vita.protocol.FoldTurns.Next, text.getString(R.string.settings_fold_next), text.getString(R.string.settings_fold_next_detail)),
            Choice(dev.mako.vita.protocol.FoldTurns.Hour, text.getString(R.string.settings_fold_hour)),
            Choice(dev.mako.vita.protocol.FoldTurns.Day, text.getString(R.string.settings_fold_day)),
            Choice(dev.mako.vita.protocol.FoldTurns.Week, text.getString(R.string.settings_fold_week)),
        )
    }),
    OpenLast(SettingsPages.Chat, "reading", R.string.settings_open_last, kind = Kind.Toggle(DevicePrefs.openAtLastMessage)),
    Haptics(SettingsPages.Chat, "reading", R.string.settings_vibrate, kind = Kind.Toggle(DevicePrefs.streamingHaptics), old = listOf(R.string.settings_haptics)),
    Math(SettingsPages.Chat, Advanced, R.string.settings_math_show, kind = Kind.Toggle(DevicePrefs.renderMath), old = listOf(R.string.settings_math)),
    ReturnKey(SettingsPages.Chat, Advanced, R.string.settings_return_key, kind = Kind.OneOf(DevicePrefs.returnKey) { text ->
        listOf(
            Choice(dev.mako.vita.code.data.ReturnKey.Send, text.getString(R.string.settings_return_send), text.getString(R.string.settings_return_send_detail)),
            Choice(dev.mako.vita.code.data.ReturnKey.NewLine, text.getString(R.string.settings_return_line), text.getString(R.string.settings_return_line_detail)),
        )
    }),
    ResizeImages(SettingsPages.Chat, Advanced, R.string.settings_resize, R.string.settings_resize_detail, Kind.Toggle(DevicePrefs.resizeImages)),
    PictureHosts(SettingsPages.Chat, Advanced, R.string.settings_picture_hosts),

    Help(SettingsPages.Help, "main", R.string.settings_helpers_enable, old = listOf(R.string.settings_page_help)),
    HelpOtherwise(SettingsPages.Help, "main", R.string.settings_help_otherwise),
    HelpSample(SettingsPages.Help, "sample", R.string.settings_help_sample, old = listOf(R.string.settings_help_writer)),
    HelpPolish(SettingsPages.Help, "asked", R.string.settings_help_polish),
    HelpReply(SettingsPages.Help, "asked", R.string.settings_help_reply),
    HelpCatchUp(SettingsPages.Help, "asked", R.string.settings_help_catch_up),
    HelpRecap(SettingsPages.Help, "itself", R.string.settings_help_recap),
    HelpProgress(SettingsPages.Help, "itself", R.string.settings_help_progress),
    HelpPace(SettingsPages.Help, "itself", R.string.settings_help_pace),
    HelpSummary(SettingsPages.Help, "itself", R.string.settings_help_summary),
    HelpModel(SettingsPages.Help, "model", R.string.settings_model),
    HelpEffort(SettingsPages.Help, "model", R.string.settings_help_effort),
    HelpCleanup(SettingsPages.Help, "cleanup", R.string.settings_cleanup_model),
    HelpEach(SettingsPages.Help, "model", R.string.settings_help_each_model),
    HelpUsed(SettingsPages.Help, "used", R.string.settings_help_used, old = listOf(R.string.settings_helpers_tokens, R.string.settings_helpers_cost, R.string.settings_helpers_requests)),

    Dictation(SettingsPages.Voice, "dictation", R.string.settings_dictation, kind = Kind.Toggle(DevicePrefs.dictation)),
    RawAudio(SettingsPages.Voice, "dictation", R.string.settings_audio, R.string.settings_audio_detail, Kind.Toggle(DevicePrefs.rawAudio), listOf(R.string.settings_raw_audio)),
    Transcribe(SettingsPages.Voice, "where", R.string.settings_transcribe_on),
    VoiceTest(SettingsPages.Voice, "test", R.string.settings_voice_test_record),
    Microphones(SettingsPages.Voice, "microphones", R.string.settings_microphones),
    AloudWith(SettingsPages.ReadAloud, "source", R.string.settings_aloud_with),
    AloudVoice(SettingsPages.ReadAloud, "source", R.string.settings_voice),
    AloudSpeed(SettingsPages.ReadAloud, "source", R.string.settings_speed),
    AloudSample(SettingsPages.ReadAloud, "source", R.string.settings_preview),
    AloudBackground(SettingsPages.ReadAloud, "reading", R.string.settings_aloud_background),
    AloudSkipCode(SettingsPages.ReadAloud, "reading", R.string.settings_aloud_skip_code),

    Order(SettingsPages.ThreadList, "order", R.string.settings_order, kind = Kind.OneOf(DevicePrefs.workingSection) { text ->
        listOf(
            Choice(true, text.getString(R.string.settings_order_new), text.getString(R.string.settings_order_new_detail)),
            Choice(false, text.getString(R.string.settings_order_hand), text.getString(R.string.settings_order_hand_detail)),
        )
    }, old = listOf(R.string.settings_working)),
    ByProject(SettingsPages.ThreadList, "order", R.string.settings_labs_by_project, R.string.settings_labs_by_project_detail, Kind.Toggle(DevicePrefs.groupByProject)),
    GroupTint(SettingsPages.ThreadList, "order", R.string.settings_labs_tint, kind = Kind.Toggle(DevicePrefs.groupTint)),
    SwipeFull(SettingsPages.ThreadList, "swipes", R.string.settings_swipe_full, old = listOf(R.string.settings_swipes)),
    SwipeSecond(SettingsPages.ThreadList, "swipes", R.string.settings_swipe_second, old = listOf(R.string.settings_swipes)),
    Tile(SettingsPages.ThreadList, "tile", R.string.settings_tile),
    TilePictures(SettingsPages.ThreadList, "tile", R.string.settings_tile_pictures, R.string.settings_tile_pictures_about, Kind.Toggle(TilePrefs.pictures)),
    SettleMerged(SettingsPages.ThreadList, "settle", R.string.settings_settle_merged, old = listOf(R.string.settings_settle_auto, R.string.settings_auto_settle)),
    SettleInactive(SettingsPages.ThreadList, "settle", R.string.settings_settle_idle, old = listOf(R.string.settings_settle_auto, R.string.settings_auto_settle, R.string.settings_settle_inactive)),
    SettleKeepPulls(SettingsPages.ThreadList, "settle", R.string.settings_settle_keep, old = listOf(R.string.settings_settle_auto, R.string.settings_auto_settle)),
    RowLines(SettingsPages.ThreadList, Advanced, R.string.settings_row_lines),
    RowSpace(SettingsPages.ThreadList, Advanced, R.string.settings_add_spacer),
    SameHeight(SettingsPages.ThreadList, Advanced, R.string.settings_same_height),
    Grouping(SettingsPages.ThreadList, Advanced, R.string.settings_same_project, kind = Kind.OneOf(DevicePrefs.projectGrouping) { text ->
        listOf(
            Choice(ProjectGrouping.Repository, text.getString(R.string.settings_grouping_repository), text.getString(R.string.settings_grouping_repository_detail)),
            Choice(ProjectGrouping.RepositoryPath, text.getString(R.string.settings_grouping_path), text.getString(R.string.settings_grouping_path_detail)),
            Choice(ProjectGrouping.Separate, text.getString(R.string.settings_grouping_separate), text.getString(R.string.settings_grouping_separate_detail)),
        )
    }, old = listOf(R.string.settings_grouping)),

    AutoPull(SettingsPages.Code, "behaviour", R.string.settings_auto_pull, R.string.settings_auto_pull_detail, Kind.ServerToggle("defaultAutoPull")),
    Credits(SettingsPages.Code, "behaviour", R.string.settings_credits_remove, R.string.settings_credits_remove_detail, Kind.ServerToggle("removeAgentCreditsOnMerge")),
    BranchNames(SettingsPages.Code, "behaviour", R.string.settings_branch_names, kind = Kind.ServerOneOf("branchNamingMode") { text, _ ->
        listOf(
            Choice("static", text.getString(R.string.settings_branch_static), text.getString(R.string.settings_branch_static_detail)),
            Choice("semantic", text.getString(R.string.settings_branch_semantic), text.getString(R.string.settings_branch_semantic_detail)),
            Choice("custom", text.getString(R.string.settings_branch_custom), text.getString(R.string.settings_branch_custom_detail)),
        )
    }, old = listOf(R.string.settings_branch_prefix, R.string.settings_branch_instructions)),
    MergeMethod(SettingsPages.Code, "behaviour", R.string.writing_merge),
    WritingStyle(SettingsPages.Code, "commits", R.string.writing_style, old = listOf(R.string.writing_group) + StyleMode.entries.map { it.title }),
    WritingInstructions(SettingsPages.Code, "commits", R.string.writing_instructions),
    WritingTemplates(SettingsPages.Code, "commits", R.string.writing_templates),
    WritingModel(SettingsPages.Code, "commits", R.string.writing_model),
    Guides(SettingsPages.Code, "guides", R.string.writing_guides, R.string.writing_guides_detail, Kind.ServerToggle(GuidesKey), listOf(R.string.writing_guides_group)),
    GuideModel(SettingsPages.Code, "guides", R.string.writing_guide_model),
    GuideInstructions(SettingsPages.Code, "guides", R.string.writing_guide_instructions),
    BaseFolder(SettingsPages.Code, Advanced, R.string.settings_default_base),
    HostFolders(SettingsPages.Code, Advanced, R.string.settings_ghq, R.string.settings_ghq_detail, Kind.ServerToggle("ghqCloneLayout")),

    Alerts(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.R.string.connect_alerts),
    WhenNeeded(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.R.string.connect_when_needed, old = listOf(dev.mako.vita.code.connect.R.string.connect_only_needed)),
    WhenDone(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.R.string.connect_when_done, old = listOf(dev.mako.vita.code.connect.R.string.connect_only_needed)),
    MainSession(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.R.string.connect_main_session),
    AlertPicture(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.R.string.connect_picture),
    LiveUpdate(SettingsPages.Notifications, "alerts", dev.mako.vita.code.connect.NoticeRow.Live.title),
    QuietHours(SettingsPages.Notifications, "quiet", dev.mako.vita.code.connect.R.string.connect_quiet, old = listOf(dev.mako.vita.code.connect.R.string.connect_quiet_from, dev.mako.vita.code.connect.R.string.connect_quiet_to)),
    AlertSounds(SettingsPages.Notifications, "sounds", dev.mako.vita.code.connect.R.string.connect_sounds, old = listOf(dev.mako.vita.code.connect.R.string.connect_sound_needed, dev.mako.vita.code.connect.R.string.connect_sound_done)),
    Relay(SettingsPages.Notifications, "push", dev.mako.vita.code.connect.R.string.push_relay, old = listOf(dev.mako.vita.code.connect.R.string.push_wake)),
    StayConnected(SettingsPages.Notifications, "stay", dev.mako.vita.code.connect.R.string.connect_stay_connected, old = listOf(dev.mako.vita.code.connect.R.string.connect_while_working, dev.mako.vita.code.connect.R.string.connect_always)),

    Chosen(SettingsPages.Appearance, "language", R.string.settings_language),
    Mode(SettingsPages.Appearance, "look", R.string.settings_look),
    Tint(SettingsPages.Appearance, "look", R.string.settings_tint),
    TextSize(SettingsPages.Appearance, "text", R.string.settings_spot_text_size),
    TextFont(SettingsPages.Appearance, "text", R.string.settings_font, kind = Kind.OneOf(AppearancePrefs.textFont) { text ->
        listOf(Choice(dev.mako.vita.code.ui.theme.TextFont.Geist, "Geist"), Choice(dev.mako.vita.code.ui.theme.TextFont.System, text.getString(R.string.settings_font_system)))
    }),
    PullsTab(SettingsPages.Appearance, "places", R.string.settings_tab_pulls, old = listOf(R.string.settings_places, R.string.settings_tabs)),
    IssuesTab(SettingsPages.Appearance, "places", R.string.settings_tab_issues, old = listOf(R.string.settings_places, R.string.settings_tabs)),
    GalleryTab(SettingsPages.Appearance, "places", dev.mako.vita.code.core.R.string.core_gallery, old = listOf(R.string.settings_places, R.string.settings_tabs)),
    UsageTab(SettingsPages.Appearance, "places", R.string.settings_tab_usage, old = listOf(R.string.settings_places, R.string.settings_tabs)),
    CodeSize(SettingsPages.Appearance, Advanced, R.string.settings_spot_code_size),
    CodeFont(SettingsPages.Appearance, Advanced, R.string.settings_spot_code_font, kind = Kind.OneOf(AppearancePrefs.codeFont) { text ->
        listOf(
            Choice(dev.mako.vita.code.ui.theme.CodeFont.GeistMono, "Geist Mono"), Choice(dev.mako.vita.code.ui.theme.CodeFont.Meslo, "Meslo", text.getString(R.string.settings_font_meslo)),
            Choice(dev.mako.vita.code.ui.theme.CodeFont.System, text.getString(R.string.settings_font_system)),
        )
    }),
    WordBreak(SettingsPages.Appearance, Advanced, R.string.settings_word_break, kind = Kind.Toggle(AppearancePrefs.codeWordBreak)),
    TerminalSize(SettingsPages.Appearance, Advanced, R.string.settings_spot_terminal_size),
    Saturation(SettingsPages.Appearance, Advanced, R.string.settings_saturation),
    TintApart(SettingsPages.Appearance, Advanced, R.string.settings_tint_split),

    Wave(SettingsPages.Wave, "sets", R.string.settings_wave_colors),
    WaveApart(SettingsPages.Wave, "places", R.string.settings_wave_where),
    PolishColors(SettingsPages.Wave, "polish", R.string.settings_polish_colors, R.string.settings_polish_colors_note),
    WaveHeight(SettingsPages.Wave, "shape", R.string.settings_wave_height),
    WaveSpeed(SettingsPages.Wave, "shape", R.string.settings_wave_speed),
    WaveParticles(SettingsPages.Wave, "shape", R.string.settings_wave_particles),
    WaveRibbon(SettingsPages.Wave, "shape", R.string.settings_wave_ribbon),
    WaveDay(SettingsPages.Wave, "day", R.string.settings_wave_day),
    WaveRate(SettingsPages.Wave, "rate", R.string.settings_wave_rate, kind = Kind.OneOf(WavePrefs.rate, unfolds = true) { text ->
        val screen = Beat.of.most.takeIf { it > 0f } ?: Beat.Calm
        listOf(Choice(0, text.getString(R.string.settings_wave_rate_auto), text.getString(R.string.settings_wave_rate_auto_detail, Beat.shown(screen, Beat.Calm), Beat.shown(screen, Beat.Saving)))) +
            Beat.rates(screen).let { rates ->
                rates.map { rate ->
                    val cost = when (rate) { rates.first() -> R.string.settings_wave_rate_least; rates.last() -> R.string.settings_wave_rate_most; else -> null }
                    Choice(rate, text.getString(R.string.settings_wave_rate_of, rate), cost?.let(text::getString))
                }
            }
    }),

    Pet(SettingsPages.Play, "pet", R.string.settings_play_pet),
    OthersWait(SettingsPages.Play, "waits", R.string.settings_play_waits, R.string.settings_play_waits_detail),
    Celebrate(SettingsPages.Play, "celebrate", R.string.settings_play_celebrate),
    Snow(SettingsPages.Play, "snow", R.string.settings_play_snow, R.string.settings_play_snow_detail),

    /** Stands in the filter of the page itself, which the search opens. */
    ShowUsed(SettingsPages.Usage, "filter", R.string.settings_show_used, kind = Kind.OneOf(DevicePrefs.showUsageConsumed) { text ->
        listOf(Choice(false, text.getString(R.string.settings_show_left_option)), Choice(true, text.getString(R.string.settings_show_used_option)))
    }),

    Onboarding(SettingsPages.About, "start", R.string.settings_onboarding, R.string.settings_onboarding_detail, old = listOf(R.string.settings_getting_started)),
    Tour(SettingsPages.About, "start", R.string.settings_tour, R.string.settings_tour_detail),
    Film(SettingsPages.About, "start", R.string.settings_film, R.string.settings_film_detail),
    Version(SettingsPages.About, "app", R.string.settings_app_version),
    Storage(SettingsPages.About, "app", R.string.settings_storage),
    NewThreadTile(SettingsPages.Chat, "pages", R.string.settings_tile_new, R.string.settings_tile_new_note),
    SpeakThreadTile(SettingsPages.Chat, "pages", R.string.settings_tile_speak, R.string.settings_tile_speak_note),
    SaveSettings(SettingsPages.About, "app", R.string.settings_carry_save, R.string.settings_carry_save_note),
    LoadSettings(SettingsPages.About, "app", R.string.settings_carry_load, R.string.settings_carry_load_note),
    Crashes(SettingsPages.About, "app", R.string.settings_diagnostics),
    Licenses(SettingsPages.About, "app", R.string.settings_licenses),
    Privacy(SettingsPages.About, "privacy", R.string.settings_privacy),
    ThreadGroups(SettingsPages.Labs, "threadGroupsEnabled", R.string.settings_labs_groups),
    FastCheckout(SettingsPages.Labs, "fastWorktreeCheckout", R.string.settings_fast_copies, old = listOf(R.string.settings_labs_fast)),
    Compaction(SettingsPages.Labs, "backgroundCompactionEnabled", R.string.settings_shorten, old = listOf(R.string.settings_labs_compaction)),
    OldSteps(SettingsPages.Labs, "deleteOldToolCalls", R.string.settings_old_steps);

    /** The page as a link that also names this row. */
    val link: String get() = "$page#$name"

    /** The words it is found by, besides its own name: earlier names, what it may be set to, and what stands with it on its page. */
    fun words(text: Resources, state: ScopeState): List<String> {
        val choices = when (val kind = kind) {
            is Kind.OneOf<*> -> kind.choices(text)
            is Kind.ServerOneOf -> kind.choices(text, state)
            else -> emptyList()
        }
        return (listOf(title) + old).map(text::getString) + choices.map { it.title } + when (this) {
            SentColor, ReplyColor -> listOf(R.string.settings_bubble_neutral, R.string.settings_bubble_wave, R.string.settings_bubble_custom).map(text::getString)
            Mode -> listOf(R.string.settings_mode_system, R.string.settings_mode_light, R.string.settings_mode_dark).map(text::getString)
            Tint -> dev.mako.vita.code.ui.theme.Tint.entries.map { text.getString(it.title) }
            CodeSize, TerminalSize -> listOf(text.getString(R.string.settings_follows_text))
            Wave -> WaveSet.entries.map { text.getString(it.title) } + listOf(R.string.settings_wave_own_colors, R.string.settings_wave_hue, R.string.settings_wave_strength, R.string.settings_wave_brightness, R.string.audit_motion, R.string.audit_wave_reset).map(text::getString)
            Pet -> dev.mako.vita.code.ui.play.Pet.entries.flatMap { listOf(it.title, text.getString(it.about)) }
            PolishColors -> listOf(R.string.settings_polish_like_wave, R.string.settings_polish_other).map(text::getString) + text.getString(R.string.settings_terms_polish).split(',')
            WaveApart -> listOf(R.string.settings_wave_everywhere, R.string.settings_wave_apart).map(text::getString)
            Tile -> TileShow.entries.map { text.getString(it.title) }
            Chosen -> listOf(R.string.settings_language_phone, R.string.settings_language_system).map(text::getString) + Languages.map { it.second } + text.getString(R.string.settings_terms_language).split(',')
            // Its choices speak the language of the app only.
            Permissions -> object : ComposerWords { }.run { listOf(modeAsks(), modeEdits(), modeAuto(), modeFull()) }
            ShowUsed -> text.getString(R.string.settings_terms_limits).split(',')
            MergeMethod -> MergeMethods.map(::mergeMethodLabel) + text.getString(R.string.writing_merge_last)
            HelpPace -> dev.mako.vita.code.data.WritingHelp.ProgressPaces.map { paceText(it, text) }
            Dictation -> listOf(text.getString(R.string.settings_microphone_allow))
            Transcribe -> listOf(R.string.settings_voice_by_android, R.string.settings_model_local, R.string.settings_cloud_provider).map(text::getString)
            Microphones -> listOf(R.string.settings_mic_headset_wired, R.string.settings_mic_headset_bluetooth, R.string.settings_mic_other_wired, R.string.settings_mic_other_bluetooth, R.string.settings_mic_built_in).map(text::getString)
            AloudWith -> listOf(R.string.settings_aloud_system, R.string.settings_model_local, R.string.settings_word_timing).map(text::getString)
            Alerts -> listOf(R.string.audit_test, dev.mako.vita.code.connect.R.string.connect_open_android).map(text::getString)
            Storage -> listOf(R.string.settings_storage_pictures, R.string.settings_storage_clear_all, R.string.audit_history_clear).map(text::getString)
            else -> emptyList()
        }
    }

    /** Whether there is a row for it now. */
    fun isThere(state: ScopeState, help: dev.mako.vita.code.data.WritingHelp, aloud: Boolean): Boolean = when (this) {
        HelpModel, HelpEffort, HelpEach, HelpPolish, HelpReply, HelpCatchUp, HelpRecap, HelpProgress, HelpSummary -> help.on
        HelpSample -> help.on && state.available.isNotEmpty()
        HelpCleanup -> help.on && state.available.any { it.offersCleanup() }
        HelpPace -> help.on && help.chosen(SmartFeature.Progress)
        HelpOtherwise -> help.on && state.available.size > 1
        AgentAdd -> state.available.any { host -> instanceDrivers.any { host.canConfigure(it) } }
        AgentEdit -> state.available.any { it.editableAgents().isNotEmpty() }
        QuotaSource -> state.available.any { it.canEdit(ServiceGroup.Limits) }
        TextGenerator -> state.available.any { it.canEdit(ServiceGroup.Writing) }
        AcpAdd -> state.available.any { it.canAddAcp() }
        ClaudeAdd -> state.available.any { it.may(dev.mako.vita.protocol.Scope.ProvidersManage) && it.may(dev.mako.vita.protocol.Scope.SettingsWrite) }
        NewThreadTile, SpeakThreadTile -> android.os.Build.VERSION.SDK_INT >= 33
        AloudVoice, AloudSpeed, AloudSample, AloudBackground, AloudSkipCode -> aloud
        Suggest, AutoResume, SnoozeLimited -> state.targets.isNotEmpty() && !state.projectSelected
        SettleMerged, SettleInactive -> state.targets.isNotEmpty()
        SettleKeepPulls -> state.offersKeepPulls()
        DefaultModel -> state.know(ModelSetting.Default.key)
        FallbackModel -> state.know(ModelSetting.Fallback.key)
        TextModel -> state.know(ModelSetting.Text.key)
        TitleInstructions -> state.know(TitleInstructionsKey)
        BaseFolder -> state.know(BaseFolderKey)
        MergeMethod, WritingStyle, WritingInstructions, WritingTemplates, WritingModel, Guides, GuideModel, GuideInstructions -> state.offersWriting(this)
        Approvals -> toolApprovals(state).isNotEmpty()
        Reports -> !state.projectSelected && state.selected.any { it.config.can("agentFeedback") }
        ThreadGroups -> state.available.any { it.config.can("threadGroups") }
        FastCheckout -> state.available.any { it.config.can("fastWorktreeCheckout") }
        OldSteps -> state.available.any { it.config.can("deleteOldToolCalls") }
        Scope, TaskNew, Compaction, Gateway -> state.available.isNotEmpty()
        WorktreeFolder -> state.targets.isNotEmpty() && !state.projectSelected
        WorktreeCleanup -> state.targets.isNotEmpty()
        else -> (kind !is Kind.ServerToggle && kind !is Kind.ServerOneOf) || state.targets.isNotEmpty()
    }

    /** Whether the page of [machine] has a row for it now. */
    fun isOn(machine: Machine): Boolean = when (this) {
        MachineVersion, MachineAgents -> machine.ready
        MachineName -> machine.ready && machine.hasNameSetting()
        MachineIcon -> machine.ready && machine.hasIconSetting()
        MachineAddress -> machine.connection.saved.routes.any { it.isRelay || it.url != null }
        MachineLinked -> machine.ready && machine.offersLinks
        else -> true
    }

    companion object {
        fun of(link: String): Spot? = link.substringAfter('#', "").let { name -> entries.find { it.name == name } ?: Renamed[name] }

        /** Names that links of earlier versions may hold. */
        private val Renamed = mapOf("ThreadsTab" to PullsTab, "Working" to Order, "ProviderChecks" to AgentChecks, "Feedback" to Reports, "QuietBubbles" to ReplyColor)
    }
}

/** The row a page was opened for. */
internal class Aim(val spot: Spot) {
    /** The row has come into sight. */
    var found = false
}

internal val LocalAim = staticCompositionLocalOf<Aim?> { null }

/** Waits, frame by frame, until [find] has an answer, for a few seconds at most. */
internal suspend fun <T : Any> framesUntil(most: Int = 360, find: () -> T?): T? {
    repeat(most) {
        find()?.let { return it }
        withFrameNanos { }
    }
    return find()
}

/** Marks the row of one setting. When the page was opened for it, it comes into sight and lights up once. */
@Composable
internal fun Modifier.spot(spot: Spot): Modifier {
    val aim = LocalAim.current?.takeIf { it.spot == spot } ?: return this
    val light = remember(aim) { Animatable(0f) }
    val view = remember { BringIntoViewRequester() }
    val color = Vita.colors.lifted
    LaunchedEffect(aim) {
        if (aim.found) return@LaunchedEffect
        // The page scrolls to its part of the page first.
        repeat(3) { withFrameNanos { } }
        aim.found = true
        view.bringIntoView()
        light.animateTo(1f, Springs.settle())
        delay(1_100)
        light.animateTo(0f, Springs.settle())
    }
    return bringIntoViewRequester(view).drawBehind {
        if (light.value <= 0f) return@drawBehind
        val side = 8.dp.toPx()
        drawRoundRect(color, Offset(side, 2.dp.toPx()), Size(size.width - side * 2, size.height - 4.dp.toPx()), CornerRadius(16.dp.toPx()), alpha = light.value.coerceIn(0f, 1f))
    }
}

/** The row of a setting that this phone keeps. */
@Composable
internal fun Setting(spot: Spot, note: String? = if (spot.note == 0) null else stringResource(spot.note)) {
    when (val kind = spot.kind) {
        is Kind.Toggle -> {
            val prefs = LocalGraph.current.prefs
            val on by prefs.state(kind.pref)
            SwitchRow(stringResource(spot.title), on, note, modifier = Modifier.spot(spot)) { prefs[kind.pref] = it }
        }
        is Kind.OneOf<*> -> OneOf(spot, kind, note)
        else -> error("$spot is drawn by its page")
    }
}

@Composable
private fun <T> OneOf(spot: Spot, kind: Kind.OneOf<T>, note: String?) {
    val prefs = LocalGraph.current.prefs
    val chosen by prefs.state(kind.pref)
    val text = LocalResources.current
    val choices = remember(text) { kind.choices(text) }
    PickRow(stringResource(spot.title), choices, chosen, note = note, modifier = Modifier.spot(spot), open = kind.unfolds || choices.size <= MostSegments, unfolded = spot.isAim()) { prefs[kind.pref] = it }
}

/** Whether the page was opened for this row. Then its choices stand open. */
@Composable
internal fun Spot.isAim(): Boolean = LocalAim.current?.spot == this

/** The row of a setting that is the same thing on every computer in the scope. */
@Composable
internal fun Setting(spot: Spot, state: ScopeState, scope: SettingsScope) {
    val text = LocalResources.current
    val note = if (spot.note == 0) null else stringResource(spot.note)
    when (val kind = spot.kind) {
        is Kind.ServerToggle -> {
            val organization = state.targets.lockedBy(kind.key)
            val fixed = state.projectSelected && kind.key !in ProjectSettingKeys
            val shared = Shared.of(state.targets, kind.key)
            SwitchRow(
                stringResource(spot.title), if (shared.mixed) null else shared.value.bool() ?: false,
                if (organization != null) stringResource(R.string.settings_managed_by, organization) else if (fixed) stringResource(R.string.settings_not_per_project) else note,
                state.mayWrite() && organization == null && !fixed, Modifier.spot(spot),
            ) { scope.write(change(kind.key, JsonPrimitive(it))) }
        }
        is Kind.ServerOneOf -> {
            val organization = state.targets.lockedBy(kind.key)
            val shared = Shared.of(state.targets, kind.key)
            PickRow(
                stringResource(spot.title), kind.choices(text, state).filter { it.value != null || !state.projectSelected }, shared.value.str(), shared.mixed,
                organization?.let { stringResource(R.string.settings_managed_by, it) } ?: note, state.mayWrite() && organization == null, Modifier.spot(spot), unfolded = spot.isAim(),
            ) { scope.write(change(kind.key, it?.let(::JsonPrimitive) ?: JsonNull)) }
        }
        else -> Setting(spot)
    }
}

@Composable
internal fun onOff(on: Boolean): String = stringResource(if (on) R.string.settings_on else R.string.settings_off)

/** What it is set to now, or null when that is no short answer. */
@Composable
internal fun Spot.value(state: ScopeState): String? {
    val prefs = LocalGraph.current.prefs
    val text = LocalResources.current
    return when (val kind = kind) {
        is Kind.Toggle -> prefs.state(kind.pref).value.let { onOff(it) }
        is Kind.OneOf<*> -> prefs.state(kind.pref).value.let { now -> kind.choices(text).find { it.value == now }?.title }
        is Kind.ServerToggle -> Shared.of(state.targets, kind.key).let { if (it.mixed) stringResource(R.string.settings_mixed) else onOff(it.value.bool() ?: false) }
        is Kind.ServerOneOf -> Shared.of(state.targets, kind.key).let { shared -> if (shared.mixed) stringResource(R.string.settings_mixed) else kind.choices(text, state).find { it.value == shared.value.str() }?.title }
        Kind.Own -> ownValue(state)
    }
}

@Composable
private fun Spot.ownValue(state: ScopeState): String? {
    val graph = LocalGraph.current
    val prefs = graph.prefs
    val text = LocalResources.current
    val look = Vita.appearance
    val hidden by prefs.state(DevicePrefs.hiddenTabs)
    val help by prefs.state(DevicePrefs.writingHelp)
    val aloud by prefs.state(DevicePrefs.readAloud)
    @Composable fun beta(key: String): String? = state.available.map { it.settings[key].bool() == true }.distinct().let { if (it.size > 1) stringResource(R.string.settings_mixed) else it.firstOrNull()?.let { on -> onOff(on) } }
    return when (this) {
        Spot.SentColor -> prefs.state(DevicePrefs.bubbleColors).value.sent.label()
        Spot.ReplyColor -> prefs.state(DevicePrefs.bubbleColors).value.reply.label()
        Spot.TextSize -> points(look.textSize)
        Spot.CodeSize -> points(look.codeSize)
        Spot.TerminalSize -> points(look.terminalSize)
        Spot.Mode -> stringResource(prefs.state(AppearancePrefs.mode).value.title)
        Spot.Tint -> stringResource(prefs.state(if (Vita.colors.dark) AppearancePrefs.darkTint else AppearancePrefs.lightTint).value.title)
        Spot.Saturation -> percent(prefs.state(AppearancePrefs.saturation).value / 100.0)
        Spot.TintApart -> onOff(prefs.state(SplitTints).value)
        Spot.Wave, Spot.WaveApart, Spot.WaveDay, Spot.WaveHeight, Spot.WaveSpeed, Spot.WaveParticles, Spot.WaveRibbon -> waveValue(prefs.state(WavePrefs.waves).value)
        Spot.PolishColors -> prefs.state(WavePrefs.waves).value.let { stringResource(if (it.polishApart) it.polished.set.title else R.string.settings_polish_like_wave) }
        Spot.PullsTab -> onOff(HomeTab.PullRequests !in hidden)
        Spot.IssuesTab -> onOff(HomeTab.Issues !in hidden)
        Spot.GalleryTab -> onOff(HomeTab.Gallery !in hidden)
        Spot.UsageTab -> onOff(HomeTab.Usage !in hidden)
        Spot.Chosen -> languageName(prefs.state(DevicePrefs.language).value)
        Spot.Tile -> stringResource(prefs.state(TilePrefs.show).value.title)
        Spot.SameHeight -> onOff(ThreadRowLayout.resolve(prefs.state(DevicePrefs.threadRowLayout).value).sameHeight)
        Spot.SwipeFull -> stringResource(prefs.state(DevicePrefs.swipeActions).value.full.title)
        Spot.SwipeSecond -> stringResource(prefs.state(DevicePrefs.swipeActions).value.secondary.title)
        Spot.Help -> onOff(help.on)
        Spot.HelpEffort -> stringResource(help.effort.title)
        Spot.HelpModel -> help.model?.substringAfter('/') ?: stringResource(R.string.settings_help_automatic)
        Spot.HelpPolish -> onOff(help.chosen(SmartFeature.Polish))
        Spot.HelpReply -> onOff(help.chosen(SmartFeature.Reply))
        Spot.HelpCatchUp -> onOff(help.chosen(SmartFeature.CatchUp))
        Spot.HelpRecap -> onOff(help.chosen(SmartFeature.Recap))
        Spot.HelpProgress -> onOff(help.chosen(SmartFeature.Progress))
        Spot.HelpPace -> paceText(help.progressEvery, text)
        Spot.HelpOtherwise -> state.machines.find { it.id == help.environmentId }?.label ?: stringResource(R.string.settings_help_none)
        Spot.HelpSummary -> onOff(help.chosen(SmartFeature.Summary))
        Spot.Transcribe -> graph.voice.destination.collectAsStateWithLifecycle().value.let { to -> if (to == null) stringResource(R.string.settings_mic_built_in) else state.machines.find { it.id == to.environmentId }?.label }
        Spot.AloudWith -> aloudSource(aloud, state)
        Spot.AloudVoice -> aloud.voice.ifEmpty { stringResource(R.string.settings_voice_default) }
        Spot.AloudSpeed -> speedText(aloud.speed)
        Spot.AloudBackground -> onOff(aloud.backgroundPlayback)
        Spot.AloudSkipCode -> onOff(aloud.skipCodeBlocks)
        Spot.SettleMerged -> Shared.of(state.targets, "sidebarAutoSettleOnMerge").let { if (it.mixed) stringResource(R.string.settings_mixed) else onOff(it.value.bool() ?: true) }
        Spot.SettleInactive -> Shared.of(state.targets, "sidebarAutoSettleAfterDays").let { if (it.mixed) stringResource(R.string.settings_mixed) else it.value.long()?.toInt()?.let { days -> pluralStringResource(R.plurals.settings_after_days, days, days) } ?: onOff(false) }
        Spot.SettleKeepPulls -> Shared.of(state.targets, KeepPullsKey).let { if (it.mixed) stringResource(R.string.settings_mixed) else onOff(it.value.bool() ?: false) }
        Spot.DefaultModel -> state.modelValue(ModelSetting.Default)
        Spot.FallbackModel -> state.modelValue(ModelSetting.Fallback)
        Spot.TextModel -> state.modelValue(ModelSetting.Text)
        Spot.TitleInstructions -> state.titlesValue()
        Spot.BaseFolder -> state.baseFolderValue()
        in WritingSpots -> writingValue(state)
        Spot.Scope -> state.where()
        Spot.Alerts -> onOff(prefs.state(AlertPrefs.alerts).value)
        Spot.WhenNeeded -> onOff(prefs.state(AlertPrefs.whenNeeded).value)
        Spot.WhenDone -> onOff(!prefs.state(AlertPrefs.onlyWhenNeeded).value)
        Spot.MainSession -> onOff(prefs.state(AlertPrefs.mainSession).value)
        Spot.AlertPicture -> onOff(prefs.state(AlertPrefs.picture).value)
        Spot.LiveUpdate -> onOff(prefs.state(AlertPrefs.ongoing).value)
        Spot.QuietHours -> onOff(prefs.state(AlertPrefs.quiet).value)
        Spot.PictureHosts -> PictureHosts.of(LocalContext.current).shown.collectAsStateWithLifecycle().value.size.let { number(it.toDouble()) }
        Spot.RowLines -> stringResource(if (prefs.state(DevicePrefs.threadRowLayout).value.isEmpty()) R.string.settings_rows_standard else R.string.settings_rows_own)
        Spot.Approvals -> toolApprovals(state).size.let { pluralStringResource(R.plurals.settings_approvals_count, it, it) }
        Spot.ThreadGroups -> beta("threadGroupsEnabled")
        Spot.FastCheckout -> beta("fastWorktreeCheckout")
        Spot.Compaction -> beta("backgroundCompactionEnabled")
        Spot.OldSteps -> beta("deleteOldToolCalls")
        Spot.Gateway -> beta("mcpGatewayEnabled")
        Spot.Version -> LocalContext.current.let { context -> remember { context.packageManager.getPackageInfo(context.packageName, 0).versionName } }
        else -> null
    }
}

/** What the wave is set to. Where every place has its own there is no one answer. */
@Composable
private fun Spot.waveValue(waves: WaveSettings): String? = when (this) {
    Spot.WaveDay -> onOff(waves.byDay)
    Spot.WaveApart -> stringResource(if (waves.apart) R.string.settings_wave_apart else R.string.settings_wave_everywhere)
    else -> if (waves.apart) stringResource(R.string.settings_wave_apart) else when (this) {
        Spot.Wave -> stringResource(if (waves.byDay) R.string.settings_wave_day else waves.all.set.title)
        else -> Shaping.entries.find { it.spot == this }?.let { stringResource(it.word(it.of(waves.all))) }
    }
}

internal val ThemeMode.title: Int
    get() = when (this) {
        ThemeMode.System -> R.string.settings_mode_system
        ThemeMode.Light -> R.string.settings_mode_light
        ThemeMode.Dark -> R.string.settings_mode_dark
    }

/** A text size as people say it, such as "16.5 pt". */
@Composable
internal fun points(size: Float): String = stringResource(R.string.settings_points, number(size.toDouble()))
