package dev.mako.vita.protocol

import java.util.concurrent.ConcurrentHashMap

// Codex registers "t3-code-direct" for the server's tools kept out of its code mode.
private val ToolServerAliases = setOf("t3-code", "t3_code", "t3code", "t3-code-direct", "t3_code_direct")

val T3_MCP_TOOL_NAMES: Set<String> get() = ToolDefinitions.keys

fun isT3McpServerName(server: String): Boolean = server.lowercase() in ToolServerAliases

fun resolveT3McpToolId(toolName: String?): String? =
    toolName?.let(::resolveToolName)?.takeIf { it in ToolDefinitions }

// Every tool row resolves its name on each update, and few names are distinct. Agents may put a
// whole command in a title, so long labels are parsed but not kept.
private const val ToolNameCacheLimit = 2_000
private const val ToolNameCacheMaxLength = 256
private const val ToolNameUnknown = ""
private val toolNameCache = ConcurrentHashMap<String, String>()

/** The tool's own name when [value] names one of the server's tools. It may be one this app does not know. */
internal fun resolveToolName(value: String): String? {
    if (value.length > ToolNameCacheMaxLength) return parseToolName(value)
    val name = toolNameCache[value] ?: (parseToolName(value) ?: ToolNameUnknown).also {
        if (toolNameCache.size >= ToolNameCacheLimit) toolNameCache.clear()
        toolNameCache[value] = it
    }
    return name.takeIf { it != ToolNameUnknown }
}

private val ToolMcpName = Regex("mcp__($ToolAnyChar+?)__($ToolAnyChar+)", RegexOption.IGNORE_CASE)
private val ToolNamespacedName = Regex(
    "(?:t3[-_]code[-_]direct|t3-code|t3_code|t3code)(?:[.:/]|[$ToolSpace]*·[$ToolSpace]*)($ToolAnyChar+)",
    RegexOption.IGNORE_CASE,
)
private val ToolPrefixedName = Regex(
    "(?:mcp[-_]{1,2})?t3[-_ ]?code(?:__|[-_.:/ ])($ToolAnyChar+)",
    RegexOption.IGNORE_CASE,
)

/** Prefixes vary between agents, so they match loosely, but then the tool must be a known one. */
private fun parseToolName(value: String): String? {
    val label = value.toolWithoutLastWord("completed", "complete")
    ToolMcpName.matchEntire(label)?.let { match ->
        val (server, tool) = match.destructured
        return tool.takeIf { isT3McpServerName(server) }
    }
    ToolNamespacedName.matchEntire(label)?.let { return it.groupValues[1] }
    val candidate = ToolPrefixedName.matchEntire(label)?.groupValues?.get(1) ?: label
    if (candidate in ToolDefinitions) return candidate
    // A prefix that ends in a thread name can hold underscores itself, so the longest known name wins.
    if (!label.startsWith("t3-code-", ignoreCase = true)) return null
    return ToolDefinitions.keys.filter { label.endsWith("_$it") }.maxByOrNull { it.length }
}
