package dev.mako.vita.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject

/** A command saved for a project, such as starting its development server. */
@Serializable
data class ProjectScript(
    val id: String,
    val name: String,
    val command: String,
    val icon: String = "play",
    val runOnWorktreeCreate: Boolean = false,
    val runOnSettle: Boolean? = null,
    val stopOnSettle: Boolean? = null,
    val async: Boolean? = null,
    val previewUrl: String? = null,
    val autoOpenPreview: Boolean? = null,
)

/** The scripts a project offers: its own, or the machine's defaults when it has none. */
fun projectScripts(settings: JsonObject, project: ProjectShell): List<ProjectScript> {
    fun decode(json: JsonElement?): List<ProjectScript> = json.arr().orEmpty()
        .mapNotNull { runCatching { WireJson.decodeFromJsonElement(ProjectScript.serializer(), it) }.getOrNull() }

    val defaults by lazy { decode(settings["defaultProjectScripts"]) }
    settings["projectSettingsOverrides"].obj()?.get(project.id).obj()?.get("defaultProjectScripts")?.let { return decode(it) }
    if (settings["projectSettingsFolded"].bool() == true) return defaults
    return when (val legacy = settings["projectScriptOverrides"].obj()?.get(project.id)) {
        null -> project.scripts.ifEmpty { defaults }
        JsonNull -> defaults
        else -> decode(legacy)
    }
}

/** What a script finds in its environment about where it runs. */
fun scriptLaunch(script: ProjectScript, root: String, worktree: String?): TerminalLaunch {
    val preview = script.previewUrl?.let(::loopbackAddress)
    return TerminalLaunch(
        cwd = worktree ?: root,
        worktreePath = worktree,
        env = buildMap {
            put("T3CODE_PROJECT_ROOT", root)
            if (worktree != null) put("T3CODE_WORKTREE_PATH", worktree)
        },
        input = scriptInput(script.command),
        stopOnSettle = script.stopOnSettle ?: false,
        preview = preview,
        opensPreview = preview != null && script.autoOpenPreview == true,
    )
}
