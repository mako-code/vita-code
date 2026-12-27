package dev.mako.vita.protocol

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put

data class SkillInvocation(val name: String, val args: String?)

fun claudeSkillInvocation(toolName: String?, input: JsonElement?): SkillInvocation? {
    if (toolName != "Skill") return null
    val fields = input.obj()
    val name = fields?.get("skill").toolText() ?: return null
    return SkillInvocation(name, fields?.get("args").toolText())
}

fun isJavaScriptReplTool(toolName: String?): Boolean =
    toolName == "js" || toolName == "cua_repl.js" || toolName == "node_repl.js"

/** In the shape of [TurnItem.toolSource]. */
val COMPUTER_USE_TOOL_SOURCE: JsonObject = buildJsonObject {
    put("key", "computer-use")
    put("name", "Computer Use")
    put("kind", "computer")
}

private val ToolComputerUseCode = Regex("""(?<![A-Za-z0-9_])sky[$ToolSpace]*\.|["']@oai/sky["']""")

/** `computer` when the call drives a computer, otherwise null. */
fun dynamicToolSurface(toolName: String?, input: JsonElement?): String? {
    if (toolName == "cua_repl.js") return "computer"
    if (!isJavaScriptReplTool(toolName)) return null
    val code = input.obj()?.get("code").str() ?: return null
    return if (ToolComputerUseCode.containsMatchIn(code)) "computer" else null
}

fun dynamicToolTitle(toolName: String?, input: JsonElement?, retainedTitle: String? = null): String? {
    if (isJavaScriptReplTool(toolName)) {
        val retained = retainedTitle.toolText()?.takeIf {
            it.lowercase() != "js" && it.lowercase() != toolName?.lowercase()
        }
        return input.obj()?.get("title").toolText()
            ?: retained
            ?: if (dynamicToolSurface(toolName, input) == "computer") threadWords.computerUse() else threadWords.runJavaScript()
    }
    return claudeSkillInvocation(toolName, input)?.let { threadWords.skill(it.name) }
}

private const val ToolMaxPaths = 8
private const val ToolMaxPathDepth = 4
private val ToolPathKeys =
    listOf("path", "filePath", "file_path", "relativePath", "filename", "fileName", "newPath", "oldPath")
private val ToolPathContainers = listOf("locations", "item", "input", "result", "rawInput", "data", "changes")

/** The distinct files a call names, at most eight, in the order they appear. */
fun collectToolFilePaths(data: JsonElement?): List<String> =
    LinkedHashSet<String>().also { collectPaths(data, it, 0) }.toList()

private fun collectPaths(value: JsonElement?, paths: MutableSet<String>, depth: Int) {
    if (depth > ToolMaxPathDepth || paths.size >= ToolMaxPaths) return
    when (value) {
        is JsonArray -> for (entry in value) {
            collectPaths(entry, paths, depth + 1)
            if (paths.size >= ToolMaxPaths) return
        }
        is JsonObject -> {
            for (key in ToolPathKeys) {
                val path = value[key].str() ?: continue
                if (path.toolText() != null) paths += path
                if (paths.size >= ToolMaxPaths) return
            }
            for (key in ToolPathContainers) collectPaths(value[key], paths, depth + 1)
        }
        else -> Unit
    }
}

private val ToolQualifiedName = Regex("__|[./]")
private val ToolNameSeparators = Regex("[_$ToolSpace\\-]")

private fun toolNameToken(name: String?): String? =
    name?.takeUnless(ToolQualifiedName::containsMatchIn)?.replace(ToolNameSeparators, "")?.lowercase()

private val ToolFileChangeKinds = setOf("edit", "move", "delete", "write")
private val ToolSearchNames = setOf("find", "grep", "glob", "rg", "ls")
private val ToolShellNames = setOf("terminal", "bash", "shell")

/** One of `command`, `read`, `file_change`, `search` and `other`. A [title] never decides it. */
@Suppress("UNUSED_PARAMETER")
fun classifyToolActivity(
    itemType: String? = null,
    requestKind: String? = null,
    title: String? = null,
    data: JsonElement? = null,
): String {
    when (itemType) {
        "command_execution" -> return "command"
        "image_view" -> return "read"
        "file_change" -> return "file_change"
        "web_search" -> return "search"
    }
    val fields = data.obj()
    val request = requestKind.toolText()?.lowercase()
    val kind = fields?.get("kind").toolText()?.lowercase()
    val tool = toolNameToken(fields?.get("toolName").toolText() ?: fields?.get("item").obj()?.get("tool").toolText())
    return when {
        request == "command" || kind == "execute" -> "command"
        request == "file-change" || kind in ToolFileChangeKinds -> "file_change"
        kind == "search" || tool in ToolSearchNames -> "search"
        request == "file-read" || kind == "read" -> "read"
        tool in ToolShellNames -> "command"
        tool == "read" || tool == "readfile" -> "read"
        else -> "other"
    }
}
