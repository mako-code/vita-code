package dev.mako.vita.protocol

/** The most one `terminal.write` carries, in UTF-16 units. */
const val TerminalWriteMax = 65_536
const val PasteStart = "\u001b[200~"
const val PasteEnd = "\u001b[201~"

/** Pieces that each fit one write and never split a surrogate pair. */
fun chunkTerminalWrite(data: String): List<String> {
    if (data.length <= TerminalWriteMax) return if (data.isEmpty()) emptyList() else listOf(data)
    val chunks = ArrayList<String>()
    var start = 0
    while (start < data.length) {
        var end = minOf(start + TerminalWriteMax, data.length)
        if (end < data.length && data[end - 1].isHighSurrogate()) end--
        chunks += data.substring(start, end)
        start = end
    }
    return chunks
}

/** How a split write names its parts. A write that fits in one call has none. */
fun terminalWritePhase(index: Int, count: Int): String? = when {
    count <= 1 -> null
    index == 0 -> "start"
    index == count - 1 -> "end"
    else -> "continue"
}

/** A key held for the next input. Meta is Cmd on a Mac and Alt elsewhere. */
enum class TerminalModifier { Ctrl, Meta }

enum class HostPlatform { Mac, Linux, Windows, Unknown }

/** The server says what it runs on. An older one is guessed from the name it was given. */
fun hostPlatform(os: String?, label: String): HostPlatform = when (os) {
    "darwin" -> HostPlatform.Mac
    "linux" -> HostPlatform.Linux
    "windows" -> HostPlatform.Windows
    else -> {
        val name = label.lowercase()
        when {
            "mac" in name || "darwin" in name -> HostPlatform.Mac
            "win" in name -> HostPlatform.Windows
            "linux" in name || "ubuntu" in name || "debian" in name -> HostPlatform.Linux
            else -> HostPlatform.Unknown
        }
    }
}

sealed interface ModifiedInput {
    data class Write(val data: String) : ModifiedInput

    /** The host's paste chord means this phone's clipboard, not the machine's. */
    data object Paste : ModifiedInput
}

fun modifiedInput(data: String, modifier: TerminalModifier, host: HostPlatform): ModifiedInput {
    val pasteModifier = if (host == HostPlatform.Mac) TerminalModifier.Meta else TerminalModifier.Ctrl
    if (modifier == pasteModifier && data.equals("v", ignoreCase = true)) return ModifiedInput.Paste
    if (data.length == 3 && data.startsWith("\u001b[") && data[2] in 'A'..'D') {
        return ModifiedInput.Write("\u001b[1;${if (modifier == TerminalModifier.Ctrl) 5 else 3}${data[2]}")
    }
    return ModifiedInput.Write(if (modifier == TerminalModifier.Ctrl) ctrl(data) else "\u001b$data")
}

/** The control code of a key held with Ctrl. */
fun ctrl(input: String): String {
    val first = input.firstOrNull() ?: return input
    // Only a key on its own: suggestions and pasted words can start with a digit or a slash.
    if (input.length == 1) when (first) {
        '/' -> return "\u001f"
        in '2'..'8' -> return "\u0000\u001b\u001c\u001d\u001e\u001f\u007f"[first - '2'].toString()
    }
    return when (val lower = first.lowercaseChar()) {
        in 'a'..'z' -> (lower.code - 96).toChar().toString()
        '@', ' ' -> "\u0000"
        '[' -> "\u001b"
        '\\' -> "\u001c"
        ']' -> "\u001d"
        '^' -> "\u001e"
        '_' -> "\u001f"
        '?' -> "\u007f"
        else -> input
    }
}

private val unsafeInPaste = Regex("[\\u0000-\\u0008\\u000b\\u000c\\u000e-\\u001f\\u007f]")
private val lineBreak = Regex("\\r\\n|\\n")

/**
 * Text from the clipboard, made safe to type. Lines end in CR, because programs in raw mode read LF
 * as Ctrl+J. The markers go around it only when the program asked for them.
 */
fun encodeTerminalPaste(text: String, bracketed: Boolean): String {
    val clean = text.replace(unsafeInPaste, " ").replace(lineBreak, "\r")
    return if (bracketed && clean.isNotEmpty()) PasteStart + clean + PasteEnd else clean
}

/** What a saved script types. The leading space keeps it out of most shell histories. */
fun scriptInput(command: String): String = " ${command.replace(Regex("\\r?\\n"), "\r")}\r"

/** Keys of a hardware keyboard that programs know by a sequence. */
enum class TerminalKey(internal val code: String, internal val letter: Boolean) {
    Up("A", true), Down("B", true), Right("C", true), Left("D", true), Home("H", true), End("F", true),
    Insert("2", false), Delete("3", false), PageUp("5", false), PageDown("6", false),
    F1("P", true), F2("Q", true), F3("R", true), F4("S", true),
    F5("15", false), F6("17", false), F7("18", false), F8("19", false),
    F9("20", false), F10("21", false), F11("23", false), F12("24", false),
    ;

    fun sequence(shift: Boolean = false, alt: Boolean = false, ctrl: Boolean = false): String {
        val held = 1 + (if (shift) 1 else 0) + (if (alt) 2 else 0) + (if (ctrl) 4 else 0)
        return when {
            letter && held > 1 -> "\u001b[1;$held$code"
            letter -> if (this in F1..F4) "\u001bO$code" else "\u001b[$code"
            held > 1 -> "\u001b[$code;$held~"
            else -> "\u001b[$code~"
        }
    }
}
