package dev.mako.vita.code.settings

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.mako.vita.code.connect.AlertPrefs
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.FollowUp
import dev.mako.vita.code.data.ReturnKey
import dev.mako.vita.code.data.SmartFeature
import dev.mako.vita.code.data.ThreadRowLayout
import dev.mako.vita.code.data.WritingHelp
import dev.mako.vita.code.ui.Icon
import dev.mako.vita.code.ui.Icons
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.Text
import dev.mako.vita.code.ui.kit.Rows
import dev.mako.vita.code.ui.kit.ToggleRow
import dev.mako.vita.code.ui.play.PlayPrefs
import dev.mako.vita.code.ui.sign.TilePrefs
import dev.mako.vita.code.ui.theme.AppearancePrefs
import dev.mako.vita.code.ui.theme.WavePlace
import dev.mako.vita.code.ui.theme.WavePrefs
import dev.mako.vita.code.ui.theme.Vita
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
enum class PhoneSection(@StringRes val title: Int) {
    @SerialName("appearance") Appearance(R.string.settings_page_appearance),
    @SerialName("style") Style(R.string.phone_style),
    @SerialName("home") Home(R.string.settings_wave_home),
    @SerialName("chat") Chat(R.string.settings_page_chat),
    @SerialName("writing") Writing(R.string.settings_chat_helpers),
    @SerialName("helpers") Helpers(R.string.settings_page_help),
    @SerialName("review") Review(R.string.phone_review),
}

/** The local subset of Settings. It can be used without a connection or a machine catalog. */
@Composable
fun PhonePreferences(section: PhoneSection, navigation: @Composable () -> Unit, edit: (PhoneSection?) -> Unit) {
    when (section) {
        PhoneSection.Appearance -> {
            Intro(R.string.phone_local)
            PhoneAppearance()
        }
        PhoneSection.Style -> {
            Rows { PhoneWave() }
            Rows { PhonePet() }
        }
        PhoneSection.Home -> HomeChoices(navigation)
        PhoneSection.Chat -> ChatChoices()
        PhoneSection.Writing -> WritingChoices()
        PhoneSection.Helpers -> HelperChoices()
        PhoneSection.Review -> ReviewChoices(edit)
    }
}

@Composable
private fun Intro(@StringRes text: Int) =
    Text(stringResource(text), Vita.type.body, Modifier.padding(horizontal = 24.dp), color = Vita.colors.muted)

private enum class ThreadOrder(@StringRes val title: Int, @StringRes val detail: Int) {
    Newest(R.string.settings_order_new, R.string.phone_order_time),
    Manual(R.string.phone_manual, R.string.phone_order_manual),
    Project(R.string.phone_project, R.string.phone_order_projects),
}

@Composable
private fun threadOrder(): ThreadOrder {
    val prefs = LocalGraph.current.prefs
    val byProject by prefs.state(DevicePrefs.groupByProject)
    val newest by prefs.state(DevicePrefs.workingSection)
    return when {
        byProject -> ThreadOrder.Project
        newest -> ThreadOrder.Newest
        else -> ThreadOrder.Manual
    }
}

@Composable
private fun HomeChoices(navigation: @Composable () -> Unit) {
    val prefs = LocalGraph.current.prefs
    val order = threadOrder()
    val tile by prefs.state(TilePrefs.show)
    Rows {
        PickRow(
            stringResource(R.string.phone_order),
            ThreadOrder.entries.map { Choice(it, stringResource(it.title)) },
            order, note = stringResource(order.detail),
        ) { choice ->
            // The project view takes precedence and remembers the previous flat order.
            if (choice != ThreadOrder.Project) prefs[DevicePrefs.workingSection] = choice == ThreadOrder.Newest
            prefs[DevicePrefs.groupByProject] = choice == ThreadOrder.Project
        }
        Reveal(order == ThreadOrder.Project) {
            Column {
                Setting(Spot.GroupTint)
                Setting(Spot.Grouping)
            }
        }
    }
    Rows(title = stringResource(R.string.settings_places)) {
        navigation()
        NavigationChoices()
    }
    Rows {
        Unfolding(stringResource(R.string.settings_swipes), null, null) { SwipeChoices() }
        Unfolding(stringResource(R.string.settings_tile), stringResource(tile.title), null) { TileChoices() }
        Setting(Spot.TilePictures)
        Unfolding(stringResource(R.string.settings_row_lines), null, null) {
            val stored by prefs.state(DevicePrefs.threadRowLayout)
            ThreadLayoutChoices(stored, remember(stored) { ThreadRowLayout.resolve(stored) })
        }
    }
}

@Composable
private fun ChatChoices() {
    val prefs = LocalGraph.current.prefs
    val bubbles by prefs.state(DevicePrefs.chatBubbles)
    val meter by prefs.state(DevicePrefs.modelUsageRing)
    Rows {
        ChatSample(stringResource(R.string.phone_question), stringResource(R.string.phone_reply), step = null)
        Setting(Spot.ChatBubbles)
        Reveal(bubbles) { Setting(Spot.QuietBubbles) }
        Setting(Spot.Haptics)
    }
    Rows(title = stringResource(R.string.settings_chat_reading)) {
        Setting(Spot.CloseReplies)
        Setting(Spot.LargeReplies)
        Setting(Spot.ToolCalls)
        Setting(Spot.FoldTurns)
        Setting(Spot.OpenLast)
        Setting(Spot.Math)
    }
    Rows(title = stringResource(R.string.settings_group_agents)) {
        Setting(Spot.PastAgents)
        Setting(Spot.CompactAgents)
    }
    Rows {
        PickRow(stringResource(R.string.phone_meter), listOf(
            Choice(false, stringResource(R.string.phone_context)),
            Choice(true, stringResource(R.string.phone_usage)),
        ), meter) { prefs[DevicePrefs.modelUsageRing] = it }
        Setting(Spot.ShowUsed)
    }
}

@Composable
private fun WritingChoices() {
    val prefs = LocalGraph.current.prefs
    val aloud by prefs.state(DevicePrefs.readAloud)
    val followUp by prefs.state(DevicePrefs.followUp)
    val enter by prefs.state(DevicePrefs.returnKey)
    val open = openSettings()
    Rows {
        PickRow(
            stringResource(R.string.phone_messages),
            listOf(Choice(FollowUp.Steer, stringResource(R.string.settings_steer)), Choice(FollowUp.Queue, stringResource(R.string.settings_queue))),
            followUp, note = stringResource(if (followUp == FollowUp.Steer) R.string.phone_steer else R.string.phone_queue),
        ) { prefs[DevicePrefs.followUp] = it }
        PickRow(
            stringResource(R.string.phone_key),
            listOf(Choice(ReturnKey.Send, stringResource(R.string.settings_send)), Choice(ReturnKey.NewLine, stringResource(R.string.phone_break))),
            enter, note = stringResource(if (enter == ReturnKey.Send) R.string.phone_key_line else R.string.phone_key_send),
        ) { prefs[DevicePrefs.returnKey] = it }
        Setting(Spot.LastProject)
        Setting(Spot.ResizeImages)
    }
    Rows(title = stringResource(R.string.settings_voice)) {
        Setting(Spot.Dictation)
        Setting(Spot.RawAudio)
        // Keep the entire remote voice selection when someone replays setup.
        if (aloud.provider == "off" || aloud.provider == "system") {
            PickRow(stringResource(R.string.settings_read_aloud), listOf(
                Choice("off", stringResource(R.string.settings_off)),
                Choice("system", stringResource(R.string.settings_aloud_system), stringResource(R.string.settings_aloud_system_detail)),
            ), aloud.provider) { provider ->
                if (provider != aloud.provider) prefs[DevicePrefs.readAloud] = aloud.copy(provider = provider, environmentId = null, model = "", voice = "")
            }
        } else {
            val source = if (aloud.provider == "local") stringResource(R.string.settings_group_machines) else speechCompany(aloud.provider)
            OpenRow(stringResource(R.string.settings_read_aloud), source) { open(SettingsPages.ReadAloud, null, it) }
        }
        Reveal(aloud.provider != "off") {
            Column {
                if (aloud.provider == "system") OpenRow(stringResource(R.string.phone_voices), speedText(aloud.speed)) {
                    open(SettingsPages.ReadAloud, null, it)
                }
                ToggleRow(stringResource(R.string.settings_aloud_skip_code), aloud.skipCodeBlocks) {
                    prefs[DevicePrefs.readAloud] = prefs[DevicePrefs.readAloud].copy(skipCodeBlocks = it)
                }
                ToggleRow(stringResource(R.string.settings_aloud_background), aloud.backgroundPlayback) {
                    prefs[DevicePrefs.readAloud] = prefs[DevicePrefs.readAloud].copy(backgroundPlayback = it)
                }
            }
        }
    }
}

@Composable
private fun HelperChoices() {
    val prefs = LocalGraph.current.prefs
    val help by prefs.state(DevicePrefs.writingHelp)
    fun set(change: (WritingHelp) -> WritingHelp) {
        prefs[DevicePrefs.writingHelp] = change(prefs[DevicePrefs.writingHelp])
    }
    Intro(R.string.phone_helpers)
    Rows {
        ToggleRow(stringResource(R.string.settings_helpers_enable), help.on) { enabled -> set { it.copy(on = enabled) } }
    }
    Reveal(help.on) {
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Rows(title = stringResource(R.string.settings_help_asked)) { RequestedHelpers(help) { set(it) } }
            Rows(title = stringResource(R.string.settings_help_automatic)) { AutomaticHelpers(help, { set(it) }) }
            Rows { DefaultEffort(help) { set(it) } }
        }
    }
}

@Composable
private fun ReviewChoices(edit: (PhoneSection?) -> Unit) {
    val prefs = LocalGraph.current.prefs
    val alerts by prefs.state(AlertPrefs.alerts)
    val language by prefs.state(DevicePrefs.language)
    val mode by prefs.state(AppearancePrefs.mode)
    val waves by prefs.state(WavePrefs.waves)
    val pet by prefs.state(PlayPrefs.pet)
    val hidden by prefs.state(DevicePrefs.hiddenTabs)
    val bubbles by prefs.state(DevicePrefs.chatBubbles)
    val haptics by prefs.state(DevicePrefs.streamingHaptics)
    val followUp by prefs.state(DevicePrefs.followUp)
    val enter by prefs.state(DevicePrefs.returnKey)
    val help by prefs.state(DevicePrefs.writingHelp)
    Intro(R.string.phone_machines)
    Rows {
        fun words(first: String, second: String) = "$first · $second"
        @Composable fun selection(section: PhoneSection?, note: String) =
            OpenRow(
                stringResource(section?.title ?: R.string.settings_page_notifications), note = note,
                trailing = { Icon(Icons.Next, size = 18.dp, color = Vita.colors.muted) },
            ) { edit(section) }
        selection(null, onOff(alerts))
        selection(PhoneSection.Appearance, words(languageName(language), stringResource(mode.title)))
        selection(PhoneSection.Style, words(
            stringResource(if (waves.byDay) R.string.settings_wave_day else waves.at(WavePlace.Home).set.title),
            pet?.title ?: stringResource(R.string.phone_no_pet),
        ))
        val order = stringResource(threadOrder().title)
        val missing = NavigationTabs.filter { it.first in hidden }.map { stringResource(it.second.title) }
        selection(PhoneSection.Home, if (missing.isEmpty()) order else words(
            order, stringResource(R.string.phone_hidden_tabs, missing.joinToString(", ")),
        ))
        selection(PhoneSection.Chat, words(
            stringResource(if (bubbles) R.string.settings_chat_bubbles else R.string.phone_plain),
            stringResource(if (haptics) R.string.phone_haptics else R.string.phone_silent),
        ))
        selection(PhoneSection.Writing, words(
            stringResource(if (followUp == FollowUp.Steer) R.string.settings_steer else R.string.settings_queue),
            stringResource(if (enter == ReturnKey.Send) R.string.phone_enter_send else R.string.phone_enter_break),
        ))
        selection(PhoneSection.Helpers, if (help.on) stringResource(
            R.string.phone_helpers_count, SmartFeature.entries.count { help.chosen(it) }, SmartFeature.entries.size,
        ) else onOff(false))
    }
    if (LocalUpdates.current != null) Rows { UpdateChoice() }
}
