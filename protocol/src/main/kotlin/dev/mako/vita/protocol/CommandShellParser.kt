package dev.mako.vita.protocol

/** Something in a parsed script that can hold nested scripts. Lists of them are in source order. */
internal sealed interface CommandShellNode

/** A word. Its structure is worked out on first use. */
internal class CommandShellWord(
    private val source: String,
    val start: Int,
    val end: Int,
    private val depth: Int,
) : CommandShellNode {
    val text: String get() = source.commandSlice(start, end)
    val regions: List<CommandShellRegion> get() = structure.second

    /** Null when the word is one plain run of characters. */
    val parts: List<CommandShellPart>? get() = structure.first

    private val structure by lazy(LazyThreadSafetyMode.NONE) {
        val regions = ArrayList<CommandShellRegion>()
        val scanner = CommandShellScanner(source, start, end, depth = depth, regions = regions)
        val opens = source.commandChar(start)
        if ((opens == '<' || opens == '>') && start + 1 < end && source[start + 1] == '(') {
            scanner.readProcessSubstitution()
            val whole = CommandShellPart(CommandShellPart.Kind.Expansion, start, scanner.pos, source.substring(start, scanner.pos))
            listOf(whole) to regions
        } else {
            scanner.readWord().parts to regions
        }
    }

    /** The word with quotes and escapes resolved. Expansions keep their spelling. */
    val value: String by lazy(LazyThreadSafetyMode.NONE) {
        val parts = parts ?: return@lazy withoutEscapes(text)
        buildString {
            for (part in parts) {
                if (part.kind == CommandShellPart.Kind.DoubleQuoted) part.children.forEach { append(it.value) }
                else append(part.value)
            }
        }
    }

    private fun withoutEscapes(text: String): String {
        if ('\\' !in text) return text
        return buildString {
            var at = 0
            while (at < text.length) {
                if (text[at] == '\\' && at + 1 < text.length) {
                    if (text[++at] != '\n') append(text[at])
                } else {
                    append(text[at])
                }
                at++
            }
        }
    }
}

/** Text that is only searched for nested scripts, such as arithmetic or an array value. */
internal class CommandShellSpan(val start: Int, val end: Int, val kind: Kind, val depth: Int) : CommandShellNode {
    enum class Kind { Text, Array, Heredoc }
}

/** [descriptor] is null when it is not written and -1 when it is a variable. */
internal class CommandShellRedirect(
    val operator: String,
    val descriptor: Long?,
    val target: CommandShellWord?,
    val heredoc: CommandShellHeredoc?,
) : CommandShellNode {
    fun isFor(number: Long): Boolean = descriptor == null || descriptor == number
}

internal class CommandShellHeredoc(
    val delimiter: String,
    val stripTabs: Boolean,
    val quoted: Boolean,
    private val depth: Int,
) {
    // The body comes after the rest of its line, so the parser fills these in later.
    var bodyStart = 0
    var bodyEnd = 0

    /** The body when the shell expands it, which a quoted delimiter prevents. */
    val expandedBody: CommandShellSpan
        get() = CommandShellSpan(bodyStart, if (quoted) bodyStart else bodyEnd, CommandShellSpan.Kind.Heredoc, depth)
}

internal class CommandShellCommand(
    val name: CommandShellWord?,
    val prefix: List<CommandShellNode>,
    val suffix: List<CommandShellNode>,
) : CommandShellNode {
    val redirects: List<CommandShellRedirect>
        get() = (prefix + suffix).filterIsInstance<CommandShellRedirect>()
}

/**
 * Parses the bash script in `[start, end)` of [source] and lists its commands and loose words in source
 * order, or returns null when it is not valid. Nested scripts are not parsed; [commandShellRegions] finds them.
 */
internal fun parseCommandShell(
    source: String,
    start: Int = 0,
    end: Int = source.length,
    closedByParen: Boolean = false,
    depth: Int = 0,
): List<CommandShellNode>? {
    if (depth > COMMAND_SHELL_MAX_NESTING) return null
    return try {
        CommandShellParser(source, start, end, closedByParen, depth).parse()
    } catch (_: CommandShellSyntaxError) {
        null
    }
}

/** The nested scripts in [node], in source order. */
internal fun commandShellRegions(source: String, node: CommandShellNode): List<CommandShellRegion> = when (node) {
    is CommandShellWord -> node.regions
    is CommandShellSpan -> spanRegions(source, node)
    is CommandShellRedirect -> node.heredoc?.let { spanRegions(source, it.expandedBody) } ?: node.target?.regions.orEmpty()
    is CommandShellCommand -> emptyList()
}

private fun spanRegions(source: String, span: CommandShellSpan): List<CommandShellRegion> {
    if (span.start >= span.end) return emptyList()
    val regions = ArrayList<CommandShellRegion>()
    val scanner = CommandShellScanner(source, span.start, span.end, depth = span.depth, regions = regions)
    when (span.kind) {
        CommandShellSpan.Kind.Text -> scanner.gather(span.start, span.end)
        CommandShellSpan.Kind.Heredoc -> scanner.readHeredocBody()
        CommandShellSpan.Kind.Array -> {
            val tokens = CommandShellLexer(source, scanner, span.depth)
            do {
                val before = regions.size
                val type = tokens.next(CommandShellContext.ArrayElement).type
                // A redirection has no place in an array value.
                if (type == CommandShellToken.Redirect) regions.subList(before, regions.size).clear()
            } while (type != CommandShellToken.End)
        }
    }
    return regions
}

// Thrown and caught inside parseCommandShell, so it carries no stack trace.
private class CommandShellSyntaxError : Exception(null, null, false, false)

private enum class CommandShellContext {
    Normal,
    CommandStart,
    Test,

    /** After a prefix: assignments are still recognised, reserved words are not. */
    CommandPrefix,
    Declaration,
    ArrayElement,
}

private enum class CommandShellToken(val endsList: Boolean = false, val closesCompound: Boolean = false) {
    Word, Assignment, Redirect,
    Arithmetic(closesCompound = true),
    Semicolon, Newline, Ampersand, Pipe, And, Or,
    OpenParen,
    CloseParen(endsList = true, closesCompound = true),
    CaseEnd(endsList = true),
    OpenTest,
    CloseTest(closesCompound = true),
    End(endsList = true),
    Bang, OpenBrace,
    CloseBrace(endsList = true, closesCompound = true),
    If,
    Then(endsList = true),
    Else(endsList = true),
    Elif(endsList = true),
    Fi(endsList = true, closesCompound = true),
    Do(endsList = true),
    Done(endsList = true, closesCompound = true),
    For, While, Until, In, Case,
    Esac(endsList = true, closesCompound = true),
    Function, Select, Coproc,
    ;

    val separates get() = this == Semicolon || this == Newline || this == Ampersand
}

private val shellReservedWords = mapOf(
    "if" to CommandShellToken.If, "then" to CommandShellToken.Then, "else" to CommandShellToken.Else,
    "elif" to CommandShellToken.Elif, "fi" to CommandShellToken.Fi, "do" to CommandShellToken.Do,
    "done" to CommandShellToken.Done, "for" to CommandShellToken.For, "while" to CommandShellToken.While,
    "until" to CommandShellToken.Until, "in" to CommandShellToken.In, "case" to CommandShellToken.Case,
    "esac" to CommandShellToken.Esac, "function" to CommandShellToken.Function, "select" to CommandShellToken.Select,
    "coproc" to CommandShellToken.Coproc, "!" to CommandShellToken.Bang, "{" to CommandShellToken.OpenBrace,
    "}" to CommandShellToken.CloseBrace, "[[" to CommandShellToken.OpenTest,
)

private class CommandShellLexeme(
    val type: CommandShellToken,
    val start: Int,
    val end: Int,
    /** The text of a word without quotes or expansions, which can be an operator or a keyword. */
    val plain: String? = null,
    val assignmentAt: Int = -1,
    /** Null for a redirection without a target. */
    val redirect: CommandShellRedirect? = null,
)

/** Splits a script into tokens. What a word means depends on where the parser is, so it passes the context. */
private class CommandShellLexer(
    private val source: String,
    val scanner: CommandShellScanner,
    private val depth: Int,
) {
    private val heredocs = ArrayList<CommandShellHeredoc>()
    private var peeked: CommandShellLexeme? = null
    private var lastType: CommandShellToken? = null
    private val end = scanner.limit

    /** The next token. Once read it is kept, whatever context asks for it later. */
    fun peek(context: CommandShellContext): CommandShellLexeme = peeked ?: read(context).also { peeked = it }

    /** Peeks where a reserved word may follow only a token that closes a compound command. */
    fun peekFollowing(): CommandShellLexeme =
        peek(if (lastType?.closesCompound == true) CommandShellContext.CommandStart else CommandShellContext.Normal)

    fun next(context: CommandShellContext): CommandShellLexeme {
        val token = peek(context)
        peeked = null
        lastType = token.type
        return token
    }

    private fun charAt(index: Int): Char = if (index < end) source[index] else COMMAND_END

    private fun token(type: CommandShellToken, start: Int, length: Int): CommandShellLexeme {
        scanner.pos = start + length
        return CommandShellLexeme(type, start, start + length)
    }

    private fun readHeredocBodies() {
        for (heredoc in heredocs) {
            heredoc.bodyStart = scanner.pos
            heredoc.bodyEnd = scanner.skipHeredocBody(heredoc.delimiter, heredoc.stripTabs, heredoc.quoted)
        }
        heredocs.clear()
    }

    private fun read(context: CommandShellContext): CommandShellLexeme {
        val inTest = context == CommandShellContext.Test
        scanner.skipBlanks(newlines = inTest)
        while (charAt(scanner.pos) == '#') {
            scanner.skipComment()
            scanner.skipBlanks(newlines = inTest)
        }
        val start = scanner.pos
        if (start >= end) {
            readHeredocBodies()
            return CommandShellLexeme(CommandShellToken.End, start, start)
        }
        val ch = source[start]
        val next = charAt(start + 1)
        if (inTest && (ch == '<' || ch == '>') && next != '(') {
            scanner.pos++
            return CommandShellLexeme(CommandShellToken.Word, start, start + 1, plain = ch.toString())
        }
        return when (ch) {
            '\n' -> token(CommandShellToken.Newline, start, 1).also { readHeredocBodies() }
            ';' -> when {
                next == ';' && charAt(start + 2) == '&' -> token(CommandShellToken.CaseEnd, start, 3)
                next == ';' || next == '&' -> token(CommandShellToken.CaseEnd, start, 2)
                else -> token(CommandShellToken.Semicolon, start, 1)
            }
            '|' -> when (next) {
                '|' -> token(CommandShellToken.Or, start, 2)
                '&' -> token(CommandShellToken.Pipe, start, 2)
                else -> token(CommandShellToken.Pipe, start, 1)
            }
            '&' -> when (next) {
                '&' -> token(CommandShellToken.And, start, 2)
                '>' -> {
                    val operator = if (charAt(start + 2) == '>') "&>>" else "&>"
                    scanner.pos += operator.length
                    redirection(operator, start, null)
                }
                else -> token(CommandShellToken.Ampersand, start, 1)
            }
            '(' -> {
                if (context == CommandShellContext.CommandStart && next == '(') readArithmetic(start)?.let { return it }
                token(CommandShellToken.OpenParen, start, 1)
            }
            ')' -> token(CommandShellToken.CloseParen, start, 1)
            '<', '>' -> readRedirection(start, null)
            else -> {
                if (ch == '[' && context == CommandShellContext.ArrayElement && scanner.readArrayElement()) {
                    return CommandShellLexeme(CommandShellToken.Word, start, scanner.pos)
                }
                readWord(context, start)
            }
        }
    }

    private fun readArithmetic(start: Int): CommandShellLexeme? {
        val hadFailed = scanner.failed
        when (scanner.skipArithmetic()) {
            CommandShellScanner.Arithmetic.Closed -> Unit
            CommandShellScanner.Arithmetic.Open -> scanner.failed = true
            CommandShellScanner.Arithmetic.No -> {
                scanner.failed = hadFailed
                return null
            }
        }
        return CommandShellLexeme(CommandShellToken.Arithmetic, start, scanner.pos)
    }

    /** Reads the redirection whose operator is at the scanner. [start] is where its descriptor is. */
    private fun readRedirection(start: Int, descriptor: Long?): CommandShellLexeme {
        val at = scanner.pos
        val next = charAt(at + 1)
        if (next == '(') {
            scanner.readProcessSubstitution()
            return CommandShellLexeme(CommandShellToken.Word, start, scanner.pos)
        }
        val length = when {
            source[at] == '<' && next == '<' -> if (charAt(at + 2) == '<' || charAt(at + 2) == '-') 3 else 2
            source[at] == '<' -> if (next == '>' || next == '&') 2 else 1
            else -> if (next == '>' || next == '&' || next == '|') 2 else 1
        }
        val operator = source.substring(at, at + length)
        scanner.pos += length
        return if (operator == "<<" || operator == "<<-") heredoc(operator, start, descriptor)
        else redirection(operator, start, descriptor)
    }

    private fun heredoc(operator: String, start: Int, descriptor: Long?): CommandShellLexeme {
        scanner.skipBlanks()
        val from = scanner.pos
        val delimiter = if (charAt(from) == '#') null else scanner.readHeredocDelimiter()
        if (delimiter == null || scanner.pos == from) {
            return CommandShellLexeme(CommandShellToken.Redirect, start, from)
        }
        val heredoc = CommandShellHeredoc(delimiter.text, operator == "<<-", delimiter.quoted, depth)
        heredocs += heredoc
        val redirect = CommandShellRedirect(operator, descriptor, null, heredoc)
        return CommandShellLexeme(CommandShellToken.Redirect, start, scanner.pos, redirect = redirect)
    }

    private fun redirection(operator: String, start: Int, descriptor: Long?): CommandShellLexeme {
        scanner.skipBlanks()
        val from = scanner.pos
        val opens = charAt(from)
        val hasTarget = if (operator[0] != '&' && operator != "<<<" && (opens == '<' || opens == '>') && charAt(from + 1) == '(') {
            scanner.readProcessSubstitution()
            true
        } else {
            from < end && opens != '#' && scanner.readWord().let { !it.empty || it.quoted }
        }
        if (!hasTarget) return CommandShellLexeme(CommandShellToken.Redirect, start, scanner.pos)
        val target = CommandShellWord(source, from, scanner.pos, depth)
        return CommandShellLexeme(
            CommandShellToken.Redirect, start, scanner.pos,
            redirect = CommandShellRedirect(operator, descriptor, target, null),
        )
    }

    private fun readWord(context: CommandShellContext, start: Int): CommandShellLexeme {
        var word = scanner.readWord()
        val startsCommand = context == CommandShellContext.CommandStart
        val takesPrefix = startsCommand || context == CommandShellContext.CommandPrefix
        if (takesPrefix && word.stoppedInIndex) {
            scanner.pos = start
            word = scanner.readWord(subscripts = true)
        }
        val wordEnd = scanner.pos
        val following = charAt(wordEnd)
        val beforeRedirection = following == '<' || following == '>'
        val plain = when {
            !word.plain -> null
            word.raw -> source.substring(start, wordEnd)
            context == CommandShellContext.Normal || wordEnd - start <= 16 || beforeRedirection ->
                source.substring(start, wordEnd).replace("\\\n", "")
            else -> null
        }
        if (startsCommand) shellReservedWords[plain]?.let { return CommandShellLexeme(it, start, wordEnd, plain) }
        if ((takesPrefix || context == CommandShellContext.Declaration) && word.assignmentAt >= 0) {
            return CommandShellLexeme(CommandShellToken.Assignment, start, wordEnd, plain, word.assignmentAt)
        }
        if ((startsCommand || context == CommandShellContext.Test) && plain == "]]") {
            return CommandShellLexeme(CommandShellToken.CloseTest, start, wordEnd)
        }
        if (beforeRedirection && word.raw && !word.expands) {
            if ((start until wordEnd).all { source[it].isCommandDigit() }) {
                return readRedirection(start, source.substring(start, wordEnd).toLongOrNull() ?: Long.MAX_VALUE)
            }
            if (source[start] == '{' && source[wordEnd - 1] == '}' &&
                scanner.isDescriptorVariable(start + 1, wordEnd - 1)
            ) {
                return readRedirection(start, -1)
            }
        }
        return CommandShellLexeme(CommandShellToken.Word, start, wordEnd, plain)
    }
}

private val shellDeclarations = setOf("local", "alias", "export", "declare", "typeset", "readonly")
private val unaryTests = "abcdefghkprstuvwxznoNSLGOR".mapTo(HashSet()) { "-$it" }
private val binaryTests =
    setOf("==", "!=", "=~", "=", "-eq", "-ne", "-lt", "-le", "-gt", "-ge", "-nt", "-ot", "-ef", "<", ">")

// Each level takes several stack frames, and phone threads have small stacks.
private const val MAX_COMPOUND_NESTING = 64

/** A recursive-descent parser that gives up at the first error. */
private class CommandShellParser(
    private val source: String,
    start: Int,
    private val end: Int,
    closedByParen: Boolean,
    private val depth: Int,
) {
    private val scanner = CommandShellScanner(source, start, end, closedByParen, depth)
    private val lexer = CommandShellLexer(source, scanner, depth)
    private val nodes = ArrayList<CommandShellNode>()
    private var nesting = 0

    private enum class Parsed { Nothing, Simple, Function, Coproc, Compound }

    fun parse(): List<CommandShellNode> {
        list()
        if (peek().type != CommandShellToken.End) fail()
        return nodes
    }

    private fun fail(): Nothing = throw CommandShellSyntaxError()

    private fun checked(token: CommandShellLexeme): CommandShellLexeme = if (scanner.failed) fail() else token

    private fun peek(context: CommandShellContext = CommandShellContext.CommandStart) = checked(lexer.peek(context))

    private fun next(context: CommandShellContext = CommandShellContext.CommandStart) = checked(lexer.next(context))

    private fun accept(type: CommandShellToken, context: CommandShellContext = CommandShellContext.CommandStart): Boolean {
        if (peek(context).type != type) return false
        next(context)
        return true
    }

    private fun expect(type: CommandShellToken, context: CommandShellContext = CommandShellContext.CommandStart) {
        if (!accept(type, context)) fail()
    }

    private fun skipSemicolon() {
        accept(CommandShellToken.Semicolon, CommandShellContext.Normal)
    }

    private fun skipNewlines() {
        while (accept(CommandShellToken.Newline)) Unit
    }

    private fun word(token: CommandShellLexeme) = CommandShellWord(source, token.start, token.end, depth)

    private fun span(start: Int, end: Int, kind: CommandShellSpan.Kind) = CommandShellSpan(start, end, kind, depth)

    private fun addWord(context: CommandShellContext) {
        nodes += word(next(context))
    }

    private inline fun nested(block: () -> Unit) {
        if (nesting >= MAX_COMPOUND_NESTING) fail()
        nesting++
        block()
        nesting--
    }

    private fun startsCommand(type: CommandShellToken): Boolean = !type.endsList && !type.separates && when (type) {
        CommandShellToken.Pipe, CommandShellToken.And, CommandShellToken.Or, CommandShellToken.In,
        CommandShellToken.CloseTest,
        -> false
        else -> true
    }

    /** Reads commands up to a token that ends the list. Returns false when there are none. */
    private fun list(): Boolean {
        skipNewlines()
        if (!startsCommand(peek().type)) return false
        do {
            andOr()
            if (!checked(lexer.peekFollowing()).type.separates) break
            next()
            skipNewlines()
        } while (startsCommand(peek().type))
        return true
    }

    private fun andOr() {
        pipeline()
        while (accept(CommandShellToken.And, CommandShellContext.Normal) || accept(CommandShellToken.Or, CommandShellContext.Normal)) {
            skipNewlines()
            if (!pipeline()) fail()
        }
    }

    private fun pipeline(): Boolean {
        var prefixes = 0
        while (true) {
            val token = peek()
            val isTime = token.type == CommandShellToken.Word && token.plain == "time"
            if (token.type != CommandShellToken.Bang && !isTime) break
            if (++prefixes + nesting > MAX_COMPOUND_NESTING) fail()
            next()
            if (isTime && isWord("-p")) next()
            if (isTime && isWord("--")) next()
        }
        nesting += prefixes
        val found = command() != Parsed.Nothing
        while (found && accept(CommandShellToken.Pipe, CommandShellContext.Normal)) {
            skipNewlines()
            if (command() == Parsed.Nothing) fail()
        }
        nesting -= prefixes
        return found || prefixes > 0
    }

    private fun isWord(plain: String): Boolean = peek().let { it.type == CommandShellToken.Word && it.plain == plain }

    private fun command(): Parsed {
        when (peek().type) {
            CommandShellToken.OpenParen -> {
                next()
                subshellBody()
            }
            CommandShellToken.OpenBrace -> braceGroup()
            CommandShellToken.If -> ifClause()
            CommandShellToken.For -> forClause()
            CommandShellToken.While, CommandShellToken.Until -> whileClause()
            CommandShellToken.Case -> caseClause()
            CommandShellToken.Select -> selectClause()
            CommandShellToken.OpenTest -> {
                next()
                testOr()
                expect(CommandShellToken.CloseTest, CommandShellContext.Test)
            }
            CommandShellToken.Arithmetic -> {
                val token = next()
                nodes += span(token.start + 2, token.end - 2, CommandShellSpan.Kind.Text)
            }
            CommandShellToken.Function -> return functionDefinition()
            CommandShellToken.Coproc -> return coprocess()
            CommandShellToken.Word, CommandShellToken.Assignment, CommandShellToken.Redirect -> return simpleCommand()
            else -> return Parsed.Nothing
        }
        trailingRedirects()
        return Parsed.Compound
    }

    private fun trailingRedirects() {
        while (checked(lexer.peekFollowing()).type == CommandShellToken.Redirect) {
            nodes += redirect(next(CommandShellContext.Normal))
        }
    }

    private fun redirect(token: CommandShellLexeme): CommandShellRedirect = token.redirect ?: fail()

    private fun subshellBody() = nested {
        if (!list()) fail()
        expect(CommandShellToken.CloseParen, CommandShellContext.Normal)
    }

    private fun braceGroup() = nested {
        next()
        if (!list()) fail()
        expect(CommandShellToken.CloseBrace, CommandShellContext.Normal)
    }

    private fun ifClause() = nested {
        next()
        do {
            list()
            skipSemicolon()
            expect(CommandShellToken.Then)
            if (!list()) fail()
            skipSemicolon()
        } while (accept(CommandShellToken.Elif))
        if (accept(CommandShellToken.Else)) {
            list()
            skipSemicolon()
        }
        expect(CommandShellToken.Fi)
    }

    private fun forClause() {
        next()
        if (peek(CommandShellContext.Normal).type != CommandShellToken.OpenParen) {
            loopWords()
            return
        }
        next(CommandShellContext.Normal)
        for (range in scanner.readArithmeticForHeader()) {
            nodes += span(range.first, range.last + 1, CommandShellSpan.Kind.Text)
        }
        accept(CommandShellToken.Semicolon)
        loopBody(allowsSemicolon = false)
    }

    private fun selectClause() {
        next()
        loopWords()
    }

    private fun loopWords() {
        addWord(CommandShellContext.Normal)
        skipNewlines()
        if (accept(CommandShellToken.In)) {
            while (peek(CommandShellContext.Normal).type == CommandShellToken.Word) addWord(CommandShellContext.Normal)
        }
        skipSemicolon()
        loopBody()
    }

    private fun loopBody(allowsSemicolon: Boolean = true) {
        skipNewlines()
        if (peek().type == CommandShellToken.OpenBrace) braceGroup() else nested { doGroup(allowsSemicolon) }
    }

    /** [allowsSemicolon] is about a stray one after a newline, as after a heredoc. */
    private fun doGroup(allowsSemicolon: Boolean = true) {
        expect(CommandShellToken.Do)
        list()
        if (allowsSemicolon) skipSemicolon()
        expect(CommandShellToken.Done)
    }

    private fun whileClause() = nested {
        next()
        list()
        skipSemicolon()
        doGroup()
    }

    private fun caseClause() = nested {
        next()
        addWord(CommandShellContext.Normal)
        skipNewlines()
        expect(CommandShellToken.In)
        skipNewlines()
        while (peek().type != CommandShellToken.Esac && peek().type != CommandShellToken.End) {
            accept(CommandShellToken.OpenParen, CommandShellContext.Normal)
            while (true) {
                val type = peek(CommandShellContext.Normal).type
                if (type == CommandShellToken.CloseParen || type == CommandShellToken.End) break
                if (type == CommandShellToken.Pipe) next(CommandShellContext.Normal) else addWord(CommandShellContext.Normal)
            }
            accept(CommandShellToken.CloseParen, CommandShellContext.Normal)
            list()
            accept(CommandShellToken.CaseEnd)
            skipNewlines()
        }
        expect(CommandShellToken.Esac)
    }

    private fun testOr() {
        do testAnd() while (accept(CommandShellToken.Or, CommandShellContext.Test))
    }

    private fun testAnd() {
        do test() while (accept(CommandShellToken.And, CommandShellContext.Test))
    }

    private fun test() {
        while (peek(CommandShellContext.Test).let { it.type == CommandShellToken.Word && it.plain == "!" }) {
            next(CommandShellContext.Test)
        }
        if (accept(CommandShellToken.OpenParen, CommandShellContext.Test)) {
            nested {
                testOr()
                expect(CommandShellToken.CloseParen, CommandShellContext.Test)
            }
            return
        }
        val first = next(CommandShellContext.Test)
        if (first.type == CommandShellToken.Word && first.plain in unaryTests) {
            if (peek(CommandShellContext.Test).type != CommandShellToken.Word) fail()
            addWord(CommandShellContext.Test)
            return
        }
        nodes += word(first)
        val operator = peek(CommandShellContext.Test)
        if (operator.type != CommandShellToken.Word || operator.plain !in binaryTests) return
        next(CommandShellContext.Test)
        if (operator.plain == "=~") {
            scanner.skipBlanks()
            val start = scanner.pos
            scanner.readTestRegex()
            nodes += span(start, scanner.pos, CommandShellSpan.Kind.Text)
        } else {
            addWord(CommandShellContext.Test)
        }
    }

    private fun functionDefinition(): Parsed {
        next()
        addWord(CommandShellContext.Normal)
        if (accept(CommandShellToken.OpenParen) && !accept(CommandShellToken.CloseParen)) {
            subshellBody()
            trailingRedirects()
        } else {
            functionBody()
        }
        return Parsed.Function
    }

    private fun functionBody() {
        skipNewlines()
        // Checked first so that `f() f() f() …` does not recurse.
        when (peek().type) {
            CommandShellToken.Word, CommandShellToken.Assignment, CommandShellToken.Redirect,
            CommandShellToken.Function, CommandShellToken.Coproc,
            -> fail()
            else -> if (command() != Parsed.Compound) fail()
        }
    }

    private fun coprocess(): Parsed {
        next()
        val first = peek()
        if (first.type == CommandShellToken.Word && opensNamedCoprocess(first.end)) addWord(CommandShellContext.CommandStart)
        if (peek().type == CommandShellToken.Coproc) fail()
        val body = command()
        if (body != Parsed.Simple && body != Parsed.Compound) fail()
        return Parsed.Coproc
    }

    /** Only a compound command can follow a coprocess name, so look one token further. */
    private fun opensNamedCoprocess(from: Int): Boolean {
        val ahead = CommandShellLexer(source, CommandShellScanner(source, from, end, depth = depth), depth)
        return when (ahead.next(CommandShellContext.CommandStart).type) {
            CommandShellToken.OpenBrace, CommandShellToken.If, CommandShellToken.For, CommandShellToken.While,
            CommandShellToken.Until, CommandShellToken.Case, CommandShellToken.Select, CommandShellToken.OpenTest,
            CommandShellToken.Arithmetic,
            -> true
            // `name ( )` opens a function definition, not a subshell after a name.
            CommandShellToken.OpenParen -> ahead.peek(CommandShellContext.Normal).type != CommandShellToken.CloseParen
            else -> false
        }
    }

    private fun simpleCommand(): Parsed {
        val prefix = ArrayList<CommandShellNode>()
        var context = CommandShellContext.CommandStart
        while (true) {
            when (peek(context).type) {
                CommandShellToken.Assignment -> addAssignment(next(context), prefix)
                CommandShellToken.Redirect -> prefix += redirect(next(context))
                else -> break
            }
            context = CommandShellContext.CommandPrefix
        }
        if (peek(CommandShellContext.Normal).type != CommandShellToken.Word) {
            nodes += CommandShellCommand(null, prefix, emptyList())
            return Parsed.Simple
        }
        val nameToken = next(CommandShellContext.Normal)
        val name = word(nameToken)
        context = if (nameToken.plain in shellDeclarations) CommandShellContext.Declaration else CommandShellContext.Normal
        if (accept(CommandShellToken.OpenParen, context) && accept(CommandShellToken.CloseParen, CommandShellContext.Normal)) {
            nodes += name
            functionBody()
            return Parsed.Function
        }
        val suffix = ArrayList<CommandShellNode>()
        while (true) {
            when (peek(context).type) {
                CommandShellToken.Word -> suffix += word(next(context))
                CommandShellToken.Assignment -> addAssignment(next(context), suffix)
                CommandShellToken.Redirect -> suffix += redirect(next(context))
                else -> break
            }
        }
        nodes += CommandShellCommand(name, prefix, suffix)
        return Parsed.Simple
    }

    private fun addAssignment(token: CommandShellLexeme, into: MutableList<CommandShellNode>) {
        val equal = token.assignmentAt
        val bracket = (token.start + 1 until equal).firstOrNull { source[it] == '[' }
        if (bracket != null) {
            val close = (equal downTo bracket).first { source[it] == ']' || it == bracket }
            into += span(bracket + 1, close, CommandShellSpan.Kind.Text)
        }
        var start = equal + 1
        while (start + 1 < token.end && source[start] == '\\' && source[start + 1] == '\n') start += 2
        into += if (source.commandChar(start) == '(' && source[token.end - 1] == ')') {
            span(start + 1, token.end - 1, CommandShellSpan.Kind.Array)
        } else {
            CommandShellWord(source, equal + 1, token.end, depth)
        }
    }
}
