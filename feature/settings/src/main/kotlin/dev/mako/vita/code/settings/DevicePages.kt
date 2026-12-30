package dev.mako.vita.code.settings

import dev.mako.vita.code.ui.kit.ValueRow
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalResources
import androidx.compose.ui.res.stringResource
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.Language
import dev.mako.vita.code.ui.LocalGraph
import dev.mako.vita.code.ui.LocalNavigator

@Composable
fun ChatPage(onBack: (() -> Unit)?) {
    val prefs = LocalGraph.current.prefs
    val resources = LocalResources.current
    val open = openSettings()
    val state by rememberSettingsScope().observe()
    val dictation by prefs.state(DevicePrefs.dictation)
    val aloud by prefs.state(DevicePrefs.readAloud)
    SettingPage(stringResource(R.string.settings_page_chat), onBack) {
        section("sending", resources.getString(R.string.settings_chat_sending)) {
            Setting(Spot.FollowUp)
            Setting(Spot.LastProject)
        }
        section("agents", resources.getString(R.string.settings_group_agents)) {
            Setting(Spot.PastAgents)
            Setting(Spot.CompactAgents)
        }
        section("sample", resources.getString(R.string.settings_sample_title)) { ChatSample() }
        section("reading", resources.getString(R.string.settings_chat_reading)) {
            Setting(Spot.ChatBubbles)
            BubbleColorRows()
            Setting(Spot.CloseReplies)
            Setting(Spot.LargeReplies)
            Setting(Spot.ToolCalls)
            Setting(Spot.FoldTurns)
            Setting(Spot.OpenLast)
            Setting(Spot.Haptics)
        }
        section("pages", resources.getString(R.string.settings_chat_helpers)) {
            OpenRow(stringResource(R.string.settings_page_help), Spot.Help.value(state), note = stringResource(R.string.settings_about_help)) { open(SettingsPages.Help, null, it) }
            OpenRow(stringResource(R.string.settings_dictation), if (dictation) Spot.Transcribe.value(state) else onOff(false)) { open(SettingsPages.Voice, null, it) }
            OpenRow(stringResource(R.string.settings_read_aloud), aloudSource(aloud, state)) { open(SettingsPages.ReadAloud, null, it) }
            TileRows()
        }
        advanced {
            Section {
                Setting(Spot.Math)
                Setting(Spot.ReturnKey)
                Setting(Spot.ResizeImages)
                AllowedPictureHosts()
            }
        }
    }
}

/** Each language by its own name, so anyone finds theirs whatever is set now. */
internal val Languages = listOf(
    "en" to "English", "de" to "Deutsch", "es" to "Español", "fr" to "Français", "pl" to "Polski", "pt-BR" to "Português (Brasil)", "ru" to "Русский", "sv" to "Svenska", "ja" to "日本語", "ko" to "한국어", "zh" to "中文（简体）",
)

/** The language the app speaks now, by its own name. */
@Composable
internal fun languageName(tag: String): String {
    val spoken = if (tag == Language.System) Language.tagOf(LocalResources.current.configuration.locales) else tag
    return Languages.first { it.first == spoken }.second
}

/** Its value is the language's own name, so that anyone finds the way back from a language they can't read. */
@Composable
internal fun LanguageRow() {
    val prefs = LocalGraph.current.prefs
    val navigator = LocalNavigator.current
    val tag by prefs.state(DevicePrefs.language)
    val name = stringResource(R.string.settings_language)
    val phone = Choice(Language.System, stringResource(R.string.settings_language_phone))
    ValueRow(name, languageName(tag), Modifier.spot(Spot.Chosen), note = phone.title.takeIf { tag == Language.System }) {
        val choices = listOf(phone) + Languages.map { (tag, name) -> Choice(tag, name) }
        navigator.pick(name, choices, choices.find { it.value == tag }) { prefs[DevicePrefs.language] = it }
    }
}
