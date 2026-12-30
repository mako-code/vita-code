package dev.mako.vita.code.data

import dev.mako.vita.protocol.WireJson
import dev.mako.vita.protocol.long
import dev.mako.vita.protocol.obj
import dev.mako.vita.protocol.str
import java.util.UUID
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

/** What a file of saved prompts and settings holds, as it was read. */
class Carried(val prompts: List<SavedPrompt>, val settings: JsonObject) {
    val empty: Boolean get() = prompts.isEmpty() && settings.isEmpty()
}

/**
 * Prompts and settings in a file, to have them on another phone or after a new install. Only what [Names] lists goes in:
 * a setting that knows a sign-in, an address, a chat or what somebody has done stays on the phone, and so does a new one
 * until it is written here. Alerts and pushes are left out, too, since each phone has to be asked for them.
 */
object CarriedFile {
    const val Name = "vita-code-settings.json"
    const val Type = "application/json"

    /** More than anybody's prompts. A larger file is something else. */
    const val MaxBytes = 2 * 1024 * 1024
    private const val Kind = "vita-code-settings"
    private const val Version = 1L

    val Names: Set<String> = setOf(
        // Looks
        "themeMode", "lightTint", "darkTint", "tintPerMode", "saturation", "baseFontSize", "textFont", "codeFont", "codeFontSize", "terminalFontSize", "codeWordBreak", "waves", "waveRate",
        "bubbleColors", "tileShow", "tilePictures", "playPet", "playCelebrations", "playOthersWait", "playSnow",
        // Lists
        "projectGroupingMode", "workingShelfEnabled", "boringSidebarEnabled", "sidebarThreadGroupTint", "hiddenNavigationTabs", "threadSwipes",
        "threadRowLayout", "threadRowLayoutSetAt", "threadRowLayoutOwn",
        // Chats
        "chatBubbles", "closeReplies", "largeReplies", "toolCallVisibility", "foldTurnsAfter", "modelUsageRing", "pastAgents", "compactAgents",
        "mathRenderingEnabled", "openThreadsAtLastUserMessage", "streamingHapticsEnabled", "usageLimitsShowUsed",
        // Writing
        "followUpBehavior", "composerEnterBehavior", "resizeImageAttachments", "useLastProjectForNewThreads", "dictationEnabled", "rawAudioEnabled", "writingHelp",
        // Alerts, once they are on
        "agentAlertsWhenNeeded", "agentAlertsOnlyWhenNeeded", "agentAlertsMainSession", "agentAlertsPicture", "quietHours", "quietHoursFrom", "quietHoursUntil",
        // Reviews
        "reviewIgnoreWhitespace", "hideTestFiles", "hideViewedFiles", "markdownPreview", "pullRequestShowBots", "pullRequestShowResolved", "pullRequestNewestFirst",
        "reviewDefaultSection", "pullRequestMergeMethod",
    )

    fun write(prefs: Prefs): String = buildJsonObject {
        put("kind", Kind)
        put("version", Version)
        put("prompts", WireJson.encodeToJsonElement(ListSerializer(SavedPrompt.serializer()), prefs[SavedPrompts.all]))
        put("settings", portable(prefs.named(Names)))
    }.toString()

    /** Null when it is no such file, or one of a later version of the app. */
    fun read(text: String): Carried? {
        val file = runCatching { WireJson.parseToJsonElement(text).obj() }.getOrNull() ?: return null
        if (file["kind"].str() != Kind || (file["version"].long() ?: return null) > Version) return null
        val prompts = file["prompts"]?.let { runCatching { WireJson.decodeFromJsonElement(ListSerializer(SavedPrompt.serializer()), it) }.getOrNull() }.orEmpty()
        return Carried(prompts.filter { it.text.isNotBlank() }, portable(JsonObject(file["settings"].obj().orEmpty().filterKeys { it in Names })))
    }

    /** Takes over the settings in [file] and adds the prompts that are not there yet. What the file does not name stays. */
    fun take(prefs: Prefs, file: Carried) {
        val have = prefs[SavedPrompts.all]
        val texts = have.mapTo(HashSet()) { it.text }
        val ids = have.mapTo(HashSet()) { it.id }
        val more = file.prompts.filter { texts.add(it.text) }.map { if (ids.add(it.id)) it else it.copy(id = UUID.randomUUID().toString()) }
        if (more.isNotEmpty()) prefs[SavedPrompts.all] = have + more
        prefs.take(file.settings)
    }

    /** The computer that may read a thread to help with another one was allowed to on one phone, and has to be again on the next. */
    private fun portable(settings: JsonObject): JsonObject {
        val help = settings[DevicePrefs.writingHelp.name].obj() ?: return settings
        return JsonObject(settings + (DevicePrefs.writingHelp.name to JsonObject(help - "environmentId")))
    }
}
