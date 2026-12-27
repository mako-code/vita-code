package dev.mako.vita.protocol

/** What a piece of code is, for its color. */
enum class CodeToken { Keyword, Type, Function, Text, Number, Comment, Tag, Attribute, Meta, Added, Removed }

/** The colored pieces of one line as start, end and token, three numbers each, and the state the next line starts in. */
class CodeLine(val marks: IntArray, val next: Int) {
    val size get() = marks.size / 3
    fun start(at: Int) = marks[at * 3]
    fun end(at: Int) = marks[at * 3 + 1]
    fun token(at: Int) = CodeToken.entries[marks[at * 3 + 2]]
}

/**
 * Colors code a line at a time. All it needs to know about the lines above is one number, so code
 * that is still being written, or a slice from the middle, never has to be read from its start.
 */
fun interface CodeLexer {
    /** 0 is the state at the start of a file. */
    fun line(text: String, state: Int): CodeLine
}

/** The lexer for the name after a fence, or null when the code stays plain. */
fun codeLexer(language: String?): CodeLexer? = language?.let { lexers[aliases[it.lowercase()] ?: it.lowercase()] }

private val aliases = mapOf(
    "kt" to "kotlin", "kts" to "kotlin", "gradle" to "kotlin", "ts" to "typescript", "tsx" to "typescript", "js" to "typescript", "jsx" to "typescript", "javascript" to "typescript", "mjs" to "typescript",
    "cjs" to "typescript", "mts" to "typescript", "cts" to "typescript", "vue" to "html", "svelte" to "html", "astro" to "html", "py" to "python", "python3" to "python", "rs" to "rust", "golang" to "go",
    "h" to "c", "cc" to "cpp", "cxx" to "cpp", "hpp" to "cpp", "c++" to "cpp", "objc" to "cpp", "objective-c" to "cpp", "m" to "cpp", "cs" to "csharp", "c#" to "csharp", "sh" to "bash", "shell" to "bash",
    "zsh" to "bash", "fish" to "bash", "console" to "bash", "shellscript" to "bash", "sh-session" to "bash", "jsonc" to "json", "json5" to "json", "jsonl" to "json", "yml" to "yaml", "ini" to "toml",
    "properties" to "toml", "env" to "toml", "dotenv" to "toml", "xml" to "html", "svg" to "html", "xhtml" to "html", "plist" to "html", "scss" to "css", "sass" to "css", "less" to "css", "postcss" to "css",
    "postgres" to "sql", "postgresql" to "sql", "mysql" to "sql", "sqlite" to "sql", "patch" to "diff", "md" to "markdown", "mdx" to "markdown", "rb" to "ruby", "docker" to "dockerfile", "make" to "makefile",
    "hcl" to "terraform", "tf" to "terraform", "ps1" to "powershell",
)

private val lexers: Map<String, CodeLexer> by lazy {
    val c = "auto break case const continue default do else enum extern for goto if inline register restrict return sizeof static struct switch typedef union volatile while NULL true false"
    val cTypes = "bool char double float int long short signed size_t ssize_t uint8_t uint16_t uint32_t uint64_t int8_t int16_t int32_t int64_t unsigned void"
    val slashes = listOf("//")
    val stars = "/*" to "*/"
    val double = CodeQuote("\"")
    val single = CodeQuote("'")
    val character = CodeQuote("'", character = true)
    val typescript = WordLexer(
        "abstract any as asserts async await break case catch class const constructor continue debugger declare default delete do else enum export extends false finally for from function get if implements import in " +
            "infer instanceof interface is keyof let namespace new null of override private protected public readonly require return satisfies set static super switch this throw true try type typeof undefined unique " +
            "using var void while with yield",
        "bigint boolean never number object string symbol unknown", slashes, stars, listOf(double, single, CodeQuote("`", lines = true)), extra = "$", tags = true, regex = true, decorators = true,
    )
    val css = CssLexer()
    mapOf(
        "kotlin" to WordLexer(
            "abstract actual annotation as break by catch class companion const constructor continue crossinline data do dynamic else enum expect external false final finally for fun get if import in infix init inline " +
                "inner interface internal is lateinit noinline null object open operator out override package private protected public reified return sealed set super suspend tailrec this throw true try typealias " +
                "typeof val value var vararg when where while",
            "", slashes, stars, listOf(CodeQuote("\"\"\"", lines = true, escapes = false), double, character), nested = true, decorators = true,
        ),
        "java" to WordLexer(
            "abstract assert break case catch class const continue default do else enum exports extends final finally for if implements import instanceof interface module native new non-sealed null package permits " +
                "private protected public record requires return sealed static strictfp super switch synchronized this throw throws transient true false try var void volatile while yield",
            "boolean byte char double float int long short", slashes, stars, listOf(CodeQuote("\"\"\"", lines = true), double, character), decorators = true,
        ),
        "swift" to WordLexer(
            "actor any as associatedtype async await break case catch class continue convenience default defer deinit didSet do dynamic else enum extension fallthrough false fileprivate final for func get guard if import " +
                "in indirect infix init inout internal is isolated lazy let mutating nil nonisolated nonmutating open operator optional override postfix precedencegroup prefix private protocol public repeat required " +
                "rethrows return self Self set some static struct subscript super switch throw throws true try typealias unowned var weak where while willSet",
            "", slashes, stars, listOf(CodeQuote("\"\"\"", lines = true), double), nested = true, decorators = true, meta = '#',
        ),
        "typescript" to typescript,
        "python" to WordLexer(
            "and as assert async await break case class continue def del elif else except False finally for from global if import in is lambda match None nonlocal not or pass raise return self True try type while with yield",
            "bool bytes dict float frozenset int list object set str tuple", listOf("#"), null, listOf(CodeQuote("\"\"\"", lines = true), CodeQuote("'''", lines = true), double, single), decorators = true,
        ),
        "rust" to WordLexer(
            "as async await box break const continue crate dyn else enum extern false fn for if impl in let loop macro_rules match mod move mut pub ref return self Self static struct super trait true type union unsafe use " +
                "where while yield",
            "bool char f32 f64 i8 i16 i32 i64 i128 isize str u8 u16 u32 u64 u128 usize", slashes, stars, listOf(CodeQuote("r#\"", "\"#", lines = true, escapes = false), CodeQuote("\"", lines = true), character), nested = true, attributes = true,
        ),
        "go" to WordLexer(
            "break case chan const continue default defer else fallthrough false for func go goto if import interface iota map nil package range return select struct switch true type var",
            "any bool byte comparable complex64 complex128 error float32 float64 int int8 int16 int32 int64 rune string uint uint8 uint16 uint32 uint64 uintptr", slashes, stars,
            listOf(double, CodeQuote("`", lines = true, escapes = false), character),
        ),
        "c" to WordLexer(c, cTypes, slashes, stars, listOf(double, character), meta = '#'),
        "cpp" to WordLexer(
            "$c alignas alignof and catch class co_await co_return co_yield concept consteval constexpr constinit const_cast decltype delete dynamic_cast explicit export final friend import module mutable namespace new " +
                "noexcept not nullptr operator or override private protected public reinterpret_cast requires static_assert static_cast template this thread_local throw try typeid typename using virtual nil self id",
            "$cTypes wchar_t char8_t char16_t char32_t", slashes, stars, listOf(double, character), meta = '#', decorators = true,
        ),
        "csharp" to WordLexer(
            "abstract as async await base break case catch checked class const continue default delegate do else enum event explicit extern false finally fixed for foreach get if implicit in init interface internal is " +
                "lock namespace new not null operator or and out override params partial private protected public readonly record ref required return sealed set sizeof stackalloc static struct switch this throw true try " +
                "typeof unchecked unsafe using value var virtual void volatile when where while with yield",
            "bool byte char decimal double dynamic float int long nint object sbyte short string uint ulong ushort", slashes, stars,
            listOf(CodeQuote("\"\"\"", lines = true, escapes = false), CodeQuote("@\"", "\"", lines = true, escapes = false), double, character), meta = '#',
        ),
        "bash" to WordLexer(
            "alias break case cd continue declare do done echo elif else esac eval exec exit export false fi for function if in local printf read readonly return select set shift source sudo test then trap true unset until while",
            "", listOf("#"), null, listOf(CodeQuote("\"", lines = true), CodeQuote("'", lines = true, escapes = false)), extra = "-", variables = true, capitals = false, functions = false, wordComments = true,
        ),
        "json" to JsonLexer(),
        "yaml" to KeyLexer(':'),
        "toml" to KeyLexer('='),
        "html" to HtmlLexer(typescript, css),
        "css" to css,
        "sql" to WordLexer(
            "add all alter and any as asc begin between by cascade case cast check column commit conflict constraint create cross current_timestamp database default delete desc distinct do drop else end except exists explain " +
                "false fetch filter for foreign from full function grant group having if ilike in index inner insert intersect into is join key left like limit materialized natural not nothing null nulls of offset on or " +
                "order outer over partition primary recursive references rename replace returning revoke right rollback row rows schema select set table temporary then to transaction trigger true truncate union unique " +
                "update using values view when where window with",
            "bigint bigserial blob boolean bytea char date decimal double int integer interval json jsonb numeric real serial smallint text time timestamp timestamptz uuid varchar", listOf("--"), stars,
            listOf(CodeQuote("'", lines = true), double), ignoreCase = true, capitals = false,
        ),
        "diff" to DiffLexer,
        "markdown" to MarkdownLexer,
        "ruby" to WordLexer(
            "alias and begin break case class def defined? do else elsif end ensure extend false for if in include loop module next nil not or private protected public raise redo require require_relative rescue retry " +
                "return self super then true undef unless until when while yield attr_accessor attr_reader attr_writer",
            "", listOf("#"), null, listOf(double, single), variables = true,
        ),
        "php" to WordLexer(
            "abstract and array as break callable case catch class clone const continue declare default do echo else elseif empty enum extends false final finally fn for foreach function global if implements include " +
                "instanceof insteadof interface isset list match namespace new null or print private protected public readonly require require_once return static switch throw trait true try unset use var while yield",
            "bool float int iterable mixed never object string void", listOf("//", "#"), stars, listOf(double, single), variables = true,
        ),
        "lua" to WordLexer(
            "and break do else elseif end false for function goto if in local nil not or repeat return self then true until while", "", listOf("--"), "--[[" to "]]", listOf(double, single, CodeQuote("[[", "]]", lines = true, escapes = false)),
        ),
        "dart" to WordLexer(
            "abstract as assert async await base break case catch class const continue covariant default deferred do dynamic else enum export extends extension external factory false final finally for get hide if " +
                "implements import in interface is late library mixin new null on operator part required rethrow return sealed set show static super switch sync this throw true try typedef var void when while with yield",
            "bool double int num", slashes, stars, listOf(CodeQuote("'''", lines = true), CodeQuote("\"\"\"", lines = true), double, single), decorators = true,
        ),
        "scala" to WordLexer(
            "abstract case catch class def do else enum export extends extension false final finally for given if implicit import inline lazy match new null object opaque override package private protected return sealed " +
                "super then this throw trait transparent true try type using val var while with yield",
            "", slashes, stars, listOf(CodeQuote("\"\"\"", lines = true, escapes = false), double, character), decorators = true,
        ),
        "zig" to WordLexer(
            "align allowzero and anyerror anytype asm break catch comptime const continue defer else enum errdefer error export extern false fn for if inline noalias null opaque or orelse packed pub return struct switch " +
                "test threadlocal true try undefined union unreachable usingnamespace var volatile while",
            "bool f16 f32 f64 i8 i16 i32 i64 isize type u8 u16 u32 u64 usize void", slashes, null, listOf(double, character), decorators = true,
        ),
        "elixir" to WordLexer(
            "after alias and case catch cond def defimpl defmacro defmodule defp defprotocol defstruct do else end false fn for if import in nil not or quote raise receive require rescue true try unless unquote use when with",
            "", listOf("#"), null, listOf(CodeQuote("\"\"\"", lines = true), double, single), decorators = true,
        ),
        "terraform" to WordLexer(
            "data dynamic false for for_each if in locals module null output provider resource terraform true variable", "any bool list map number object set string", listOf("#", "//"), stars, listOf(double), extra = "-",
        ),
        "dockerfile" to WordLexer(
            "ADD ARG AS CMD COPY ENTRYPOINT ENV EXPOSE FROM HEALTHCHECK LABEL ONBUILD RUN SHELL STOPSIGNAL USER VOLUME WORKDIR", "", listOf("#"), null, listOf(double, single), variables = true, capitals = false, functions = false,
        ),
        "makefile" to WordLexer("define else endef endif export ifdef ifeq ifndef ifneq include override unexport", "", listOf("#"), null, listOf(double, single), variables = true, capitals = false, functions = false),
        "powershell" to WordLexer(
            "begin break catch class continue do else elseif end enum exit filter finally for foreach function if in param process return switch throw trap try until using while", "", listOf("#"), "<#" to "#>",
            listOf(double, single), extra = "-", variables = true, ignoreCase = true, capitals = false,
        ),
        "graphql" to WordLexer("directive enum extend false fragment implements input interface mutation null on query scalar schema subscription true type union", "Boolean Float ID Int String", listOf("#"), null, listOf(CodeQuote("\"\"\"", lines = true), double), decorators = true),
    )
}

/** Words that a function's name follows. */
private val definers = setOf("fun", "fn", "func", "def", "function")

private class CodeMarks {
    private var marks = IntArray(24)
    private var size = 0

    fun add(from: Int, to: Int, token: CodeToken) {
        if (to <= from) return
        if (size > 0 && marks[size - 1] == token.ordinal && marks[size - 2] == from) {
            marks[size - 2] = to
            return
        }
        if (size + 3 > marks.size) marks = marks.copyOf(marks.size * 2)
        marks[size++] = from
        marks[size++] = to
        marks[size++] = token.ordinal
    }

    fun addAll(line: CodeLine, shift: Int) = repeat(line.size) { add(line.start(it) + shift, line.end(it) + shift, line.token(it)) }

    fun line(next: Int) = CodeLine(marks.copyOf(size), next)
}

private class CodeQuote(val open: String, val close: String = open, val lines: Boolean = false, val escapes: Boolean = true, val character: Boolean = false) {
    /** The index after the closing mark, or -1. */
    fun end(text: String, from: Int): Int {
        var at = from
        while (at < text.length) {
            if (escapes && text[at] == '\\') at += 2 else if (text.startsWith(close, at)) return at + close.length else at++
        }
        return -1
    }
}

/** Languages made of words, strings, numbers and comments. The state is 0, a string's place in the list from 1, or 100 plus the depth of a comment. */
private class WordLexer(
    keywords: String,
    types: String,
    private val comments: List<String>,
    private val block: Pair<String, String>?,
    private val quotes: List<CodeQuote>,
    private val extra: String = "",
    private val nested: Boolean = false,
    private val ignoreCase: Boolean = false,
    /** Capitalised names are types. */
    private val capitals: Boolean = true,
    private val functions: Boolean = true,
    /** `$name` is a variable. */
    private val variables: Boolean = false,
    /** `@name` is an annotation. */
    private val decorators: Boolean = false,
    /** `#[name]` is an attribute. */
    private val attributes: Boolean = false,
    /** The mark a line starts with that is for the compiler. */
    private val meta: Char? = null,
    /** `<Name` can open a tag. */
    private val tags: Boolean = false,
    /** `/…/` can be a pattern. */
    private val regex: Boolean = false,
    /** A comment starts only where a word could. */
    private val wordComments: Boolean = false,
) : CodeLexer {
    private val keywords = keywords.split(' ').filter { it.isNotEmpty() }.toHashSet()
    private val types = types.split(' ').filter { it.isNotEmpty() }.toHashSet()

    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        var at = 0
        if (state >= 100) {
            val (end, depth) = comment(text, 0, state - 99)
            marks.add(0, end, CodeToken.Comment)
            if (depth > 0) return marks.line(99 + depth)
            at = end
        } else if (state > 0) {
            val end = quotes[state - 1].end(text, 0)
            if (end == -1) {
                marks.add(0, text.length, CodeToken.Text)
                return marks.line(state)
            }
            marks.add(0, end, CodeToken.Text)
            at = end
        }
        var before = ' '
        var names = false
        while (at < text.length) {
            val c = text[at]
            if (c == ' ' || c == '\t') {
                at++
                continue
            }
            if (block != null && text.startsWith(block.first, at)) {
                val (end, depth) = comment(text, at + block.first.length, 1)
                marks.add(at, end, CodeToken.Comment)
                if (depth > 0) return marks.line(99 + depth)
                at = end
                continue
            }
            if (comments.any { text.startsWith(it, at) } && (!wordComments || at == 0 || text[at - 1].isWhitespace())) {
                marks.add(at, text.length, CodeToken.Comment)
                return marks.line(0)
            }
            if (c == meta && text.substring(0, at).isBlank()) {
                var end = at + 1
                while (end < text.length && (text[end].isLetter() || text[end] == ' ' && text.substring(at + 1, end).isBlank())) end++
                marks.add(at, end, CodeToken.Meta)
                at = end
                continue
            }
            if (attributes && c == '#' && (text.startsWith("#[", at) || text.startsWith("#![", at))) {
                val end = text.indexOf(']', at).let { if (it == -1) text.length else it + 1 }
                marks.add(at, end, CodeToken.Meta)
                at = end
                continue
            }
            val quote = quotes.indexOfFirst { text.startsWith(it.open, at) }
            if (quote != -1) {
                val kind = quotes[quote]
                val from = at + kind.open.length
                val end = kind.end(text, from)
                // `'a` is a lifetime in Rust and an apostrophe elsewhere, unless its partner is near.
                if (kind.character && (end == -1 || end - from > 11 || end - from > 2 && text[from] != '\\' && !text[from].isSurrogate())) {
                    at++
                    continue
                }
                marks.add(at, if (end == -1) text.length else end, CodeToken.Text)
                if (end == -1) return marks.line(if (kind.lines) quote + 1 else 0)
                at = end
                before = '"'
                continue
            }
            if (regex && c == '/' && before in " (,=:[!&|?{};>") {
                val end = pattern(text, at + 1)
                if (end != -1) {
                    marks.add(at, end, CodeToken.Text)
                    at = end
                    before = '"'
                    continue
                }
            }
            if (tags && c == '<' && !before.isLetterOrDigit() && before != ')' && before != '_') {
                val from = if (text.getOrNull(at + 1) == '/') at + 2 else at + 1
                var end = from
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "._-")) end++
                if (end > from && text[from].isLetter()) {
                    marks.add(from, end, CodeToken.Tag)
                    at = end
                    before = 'a'
                    continue
                }
            }
            if (variables && c == '$' || decorators && c == '@') {
                var end = at + 1
                if (text.getOrNull(end) == '{') end = text.indexOf('}', end).let { if (it == -1) text.length else it + 1 } else while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "_.")) end++
                if (end > at + 1) {
                    marks.add(at, end, if (c == '$') CodeToken.Attribute else CodeToken.Meta)
                    at = end
                    before = 'a'
                    continue
                }
            }
            if (c.isDigit() || c == '.' && text.getOrNull(at + 1)?.isDigit() == true && !before.isLetterOrDigit()) {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_' || text[end] == '.' && text.getOrNull(end + 1)?.isDigit() == true)) end++
                marks.add(at, end, CodeToken.Number)
                at = end
                before = '0'
                continue
            }
            if (c.isLetter() || c == '_' || c in extra) {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_' || text[end] in extra)) end++
                if (text.getOrNull(end) == '?' && text.substring(at, end + 1) in keywords) end++
                val word = text.substring(at, end).let { if (ignoreCase) it.lowercase() else it }
                val token = when {
                    // `it.class` and `obj.type` are names.
                    before == '.' && word != "class" -> if (functions && text.getOrNull(end) == '(') CodeToken.Function else null
                    word in keywords -> CodeToken.Keyword
                    word in types -> CodeToken.Type
                    names && functions -> CodeToken.Function
                    functions && (text.getOrNull(end) == '(' || attributes && text.getOrNull(end) == '!') -> if (capitals && c.isUpperCase()) CodeToken.Type else CodeToken.Function
                    capitals && c.isUpperCase() && end - at > 1 && word.any { it.isLowerCase() } -> CodeToken.Type
                    else -> null
                }
                if (token != null) marks.add(at, end, token)
                at = end
                names = token == CodeToken.Keyword && word in definers
                before = if (token == CodeToken.Keyword) ' ' else 'a'
                continue
            }
            before = c
            at++
        }
        return marks.line(0)
    }

    private fun comment(text: String, from: Int, open: Int): Pair<Int, Int> {
        var depth = open
        var at = from
        while (at < text.length) {
            if (text.startsWith(block!!.second, at)) {
                at += block.second.length
                if (--depth == 0) return at to 0
            } else if (nested && text.startsWith(block.first, at)) {
                depth++
                at += block.first.length
            } else {
                at++
            }
        }
        return text.length to depth
    }

    private fun pattern(text: String, from: Int): Int {
        var at = from
        var inSet = false
        if (text.getOrNull(from).let { it == null || it == ' ' || it == '/' || it == '*' }) return -1
        while (at < text.length) {
            when (text[at]) {
                '\\' -> at++
                '[' -> inSet = true
                ']' -> inSet = false
                '/' -> if (!inSet) {
                    at++
                    while (at < text.length && text[at].isLetter()) at++
                    return at
                }
            }
            at++
        }
        return -1
    }
}

private val plainQuote = CodeQuote("\"")
private val bareQuote = CodeQuote("'")
private val literals = setOf("true", "false", "null", "yes", "no", "on", "off", "~", "undefined")
private val numberPattern = Regex("[-+]?(?:0x[0-9a-fA-F_]+|\\d[\\d_]*(?:\\.\\d+)?(?:[eE][-+]?\\d+)?(?:%|[A-Za-z]{1,4}\\b)?)")

private class JsonLexer : CodeLexer {
    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        var at = 0
        if (state == 1) {
            val end = text.indexOf("*/")
            marks.add(0, if (end == -1) text.length else end + 2, CodeToken.Comment)
            if (end == -1) return marks.line(1)
            at = end + 2
        }
        while (at < text.length) {
            val c = text[at]
            when {
                c == '"' || c == '\'' -> {
                    val end = (if (c == '"') plainQuote else bareQuote).end(text, at + 1).let { if (it == -1) text.length else it }
                    val key = text.substring(end).trimStart().startsWith(":")
                    marks.add(at, end, if (key) CodeToken.Attribute else CodeToken.Text)
                    at = end
                }
                text.startsWith("//", at) -> {
                    marks.add(at, text.length, CodeToken.Comment)
                    return marks.line(0)
                }
                text.startsWith("/*", at) -> {
                    val end = text.indexOf("*/", at + 2)
                    marks.add(at, if (end == -1) text.length else end + 2, CodeToken.Comment)
                    if (end == -1) return marks.line(1)
                    at = end + 2
                }
                c.isDigit() || c == '-' -> {
                    val end = numberPattern.matchAt(text, at)?.range?.last?.plus(1) ?: (at + 1)
                    marks.add(at, end, CodeToken.Number)
                    at = end
                }
                c.isLetter() -> {
                    var end = at
                    while (end < text.length && text[end].isLetterOrDigit()) end++
                    if (text.substring(at, end) in literals) marks.add(at, end, CodeToken.Keyword) else if (text.substring(end).trimStart().startsWith(":")) marks.add(at, end, CodeToken.Attribute)
                    at = end
                }
                else -> at++
            }
        }
        return marks.line(0)
    }
}

/** YAML, TOML and the like: a name, a sign and a value on each line. State 1 is inside a text of several lines. */
private class KeyLexer(private val sign: Char) : CodeLexer {
    private val key = if (sign == ':') Regex("^\\s*(?:- +)*(\"[^\"]*\"|'[^']*'|[^\\s#:\\-\"'\\[{&*!|>][^#:]*|-[^\\s:#][^#:]*)(?=:(?:\\s|$))") else Regex("^\\s*(?:export +)?(\"[^\"]*\"|[\\w.\\-]+(?: *\\. *[\\w\"\\-]+)*)(?=\\s*=)")

    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        var at = 0
        if (state == 1) {
            val end = text.indexOf("\"\"\"").let { if (it == -1) text.indexOf("'''") else it }
            marks.add(0, if (end == -1) text.length else end + 3, CodeToken.Text)
            return marks.line(if (end == -1) 1 else 0)
        }
        val start = text.trimStart()
        if (sign == '=' && start.startsWith("[")) {
            val end = text.lastIndexOf(']').let { if (it == -1) text.length else it + 1 }
            marks.add(text.length - start.length, end, CodeToken.Tag)
            at = end
        } else {
            key.find(text)?.groups?.get(1)?.let {
                marks.add(it.range.first, it.range.last + 1, CodeToken.Attribute)
                at = it.range.last + 1
            }
        }
        while (at < text.length) {
            val c = text[at]
            val fresh = at == 0 || text[at - 1].isWhitespace() || text[at - 1] in "[,=:{"
            when {
                c == '#' && (at == 0 || text[at - 1].isWhitespace()) || c == ';' && start.startsWith(";") -> {
                    marks.add(at, text.length, CodeToken.Comment)
                    return marks.line(0)
                }
                text.startsWith("\"\"\"", at) || text.startsWith("'''", at) -> {
                    val end = text.indexOf(text.substring(at, at + 3), at + 3)
                    marks.add(at, if (end == -1) text.length else end + 3, CodeToken.Text)
                    if (end == -1) return marks.line(1)
                    at = end + 3
                }
                (c == '"' || c == '\'') && fresh -> {
                    val end = (if (c == '"') plainQuote else bareQuote).end(text, at + 1).let { if (it == -1) text.length else it }
                    marks.add(at, end, CodeToken.Text)
                    at = end
                }
                (c == '&' || c == '*' || c == '!') && fresh && sign == ':' -> {
                    var end = at + 1
                    while (end < text.length && !text[end].isWhitespace()) end++
                    marks.add(at, end, CodeToken.Meta)
                    at = end
                }
                fresh && !c.isWhitespace() -> {
                    var end = at
                    while (end < text.length && !text[end].isWhitespace() && text[end] !in ",]}") end++
                    end = maxOf(end, at + 1)
                    val word = text.substring(at, end)
                    if (word.lowercase() in literals) marks.add(at, end, CodeToken.Keyword) else if (numberPattern.matches(word)) marks.add(at, end, CodeToken.Number)
                    at = end
                }
                else -> at++
            }
        }
        return marks.line(0)
    }
}

/** States: 0 between tags, 1 in a comment, 2 in a tag, 3 and 4 in its `"` or `'`, and from 8 on inside a script (even) or style (odd), with the inner state times two. */
private class HtmlLexer(private val script: CodeLexer, private val style: CodeLexer) : CodeLexer {
    private val name = Regex("</?([A-Za-z][\\w:.-]*)|<[!?]([A-Za-z]+)")

    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        var now = state
        var at = 0
        var inner = 0
        while (at < text.length || now >= 8) {
            when {
                now >= 8 -> {
                    val isStyle = now % 2 == 1
                    val end = text.indexOf(if (isStyle) "</style" else "</script", at, ignoreCase = true)
                    val part = text.substring(at, if (end == -1) text.length else end)
                    val line = (if (isStyle) style else script).line(part, (now - 8) / 2)
                    marks.addAll(line, at)
                    if (end == -1) return marks.line(8 + line.next * 2 + if (isStyle) 1 else 0)
                    now = 0
                    at = end
                }
                now == 1 -> {
                    val end = text.indexOf("-->", at)
                    marks.add(at, if (end == -1) text.length else end + 3, CodeToken.Comment)
                    if (end == -1) return marks.line(1)
                    at = end + 3
                    now = 0
                }
                now == 3 || now == 4 -> {
                    val end = text.indexOf(if (now == 3) '"' else '\'', at)
                    marks.add(at, if (end == -1) text.length else end + 1, CodeToken.Text)
                    if (end == -1) return marks.line(now)
                    at = end + 1
                    now = 2
                }
                now == 2 -> {
                    val c = text[at]
                    if (c == '>') {
                        at++
                        now = if (inner != 0) inner else 0
                        inner = 0
                    } else if (c == '"' || c == '\'') {
                        marks.add(at, at + 1, CodeToken.Text)
                        at++
                        now = if (c == '"') 3 else 4
                    } else if (c.isLetter() || c in ":@_") {
                        var end = at + 1
                        while (end < text.length && text[end].let { !it.isWhitespace() && it !in "=>/\"'" }) end++
                        marks.add(at, end, CodeToken.Attribute)
                        at = end
                    } else {
                        at++
                    }
                }
                text.startsWith("<!--", at) -> now = 1
                text[at] == '<' -> {
                    val tag = name.matchAt(text, at)
                    if (tag == null) {
                        at++
                    } else {
                        val word = tag.groups[1] ?: tag.groups[2]!!
                        marks.add(word.range.first, word.range.last + 1, if (tag.groups[1] != null) CodeToken.Tag else CodeToken.Meta)
                        if (text.getOrNull(at + 1) != '/') inner = when (word.value.lowercase()) { "script" -> 8; "style" -> 9; else -> 0 }
                        at = word.range.last + 1
                        now = 2
                    }
                }
                text[at] == '&' -> {
                    val end = text.indexOf(';', at)
                    if (end != -1 && end - at < 12) marks.add(at, end + 1, CodeToken.Number)
                    at = if (end != -1 && end - at < 12) end + 1 else at + 1
                }
                else -> at = text.indexOfAny(charArrayOf('<', '&'), at).let { if (it == -1) text.length else it }
            }
            if (now >= 8 && at >= text.length) return marks.line(now)
        }
        return marks.line(now)
    }
}

/** State: 1 for a comment, and the depth of braces times two. */
private class CssLexer : CodeLexer {
    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        var depth = state / 2
        var at = 0
        if (state % 2 == 1) {
            val end = text.indexOf("*/")
            marks.add(0, if (end == -1) text.length else end + 2, CodeToken.Comment)
            if (end == -1) return marks.line(state)
            at = end + 2
        }
        var value = false
        while (at < text.length) {
            val c = text[at]
            when {
                text.startsWith("/*", at) -> {
                    val end = text.indexOf("*/", at + 2)
                    marks.add(at, if (end == -1) text.length else end + 2, CodeToken.Comment)
                    if (end == -1) return marks.line(depth * 2 + 1)
                    at = end + 2
                }
                text.startsWith("//", at) && (at == 0 || text[at - 1] != ':') -> {
                    marks.add(at, text.length, CodeToken.Comment)
                    return marks.line(depth * 2)
                }
                c == '"' || c == '\'' -> {
                    val end = (if (c == '"') plainQuote else bareQuote).end(text, at + 1).let { if (it == -1) text.length else it }
                    marks.add(at, end, CodeToken.Text)
                    at = end
                }
                c == '{' -> { depth++; value = false; at++ }
                c == '}' -> { depth = maxOf(0, depth - 1); value = false; at++ }
                c == ';' -> { value = false; at++ }
                c == ':' && depth > 0 -> { value = true; at++ }
                c == '#' && value || c == '#' && depth == 0 || c == '.' && !value || c == '@' || c == '$' || c == '-' && text.startsWith("--", at) || c.isLetter() -> {
                    var end = at + 1
                    while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "-_%")) end++
                    // `a:hover {` inside a nested rule is a selector, not a property.
                    val rest = text.substring(end)
                    val selector = !value && (depth == 0 || rest.contains('{'))
                    val token = when {
                        c == '@' -> CodeToken.Keyword
                        c == '$' -> CodeToken.Attribute
                        c == '#' && value -> CodeToken.Number
                        selector -> CodeToken.Tag
                        !value && rest.trimStart().startsWith(":") -> CodeToken.Attribute
                        c == '-' && value -> CodeToken.Attribute
                        rest.startsWith("(") -> CodeToken.Function
                        else -> null
                    }
                    if (token != null) marks.add(at, end, token)
                    at = end
                }
                c.isDigit() || c == '-' && text.getOrNull(at + 1)?.isDigit() == true -> {
                    val end = numberPattern.matchAt(text, at)?.range?.last?.plus(1) ?: (at + 1)
                    marks.add(at, end, CodeToken.Number)
                    at = end
                }
                else -> at++
            }
        }
        return marks.line(depth * 2)
    }
}

private object DiffLexer : CodeLexer {
    override fun line(text: String, state: Int): CodeLine {
        val token = when {
            text.startsWith("+++") || text.startsWith("---") || text.startsWith("diff ") || text.startsWith("index ") || text.startsWith("new file") || text.startsWith("deleted file") || text.startsWith("rename ") -> CodeToken.Comment
            text.startsWith("@@") -> CodeToken.Meta
            text.startsWith("+") -> CodeToken.Added
            text.startsWith("-") -> CodeToken.Removed
            else -> null
        }
        return CodeMarks().apply { if (token != null) add(0, text.length, token) }.line(0)
    }
}

private val markdownHeading = Regex("^#{1,6}\\s")

/** State 1 is inside a fence. */
private object MarkdownLexer : CodeLexer {
    private val inline = Regex("(`+)(?:.*?)\\1|\\*\\*[^*]+\\*\\*|\\[[^\\]]*](?:\\([^)]*\\))?|https?://\\S+|<!--.*?-->")
    private val start = Regex("^\\s*(?:[-*+]|\\d+[.)]|>)(?=\\s)")

    override fun line(text: String, state: Int): CodeLine {
        val marks = CodeMarks()
        val bare = text.trimStart()
        if (bare.startsWith("```") || bare.startsWith("~~~")) {
            marks.add(0, text.length, CodeToken.Meta)
            return marks.line(1 - state)
        }
        if (state == 1) {
            marks.add(0, text.length, CodeToken.Text)
            return marks.line(1)
        }
        if (markdownHeading.containsMatchIn(bare)) {
            marks.add(0, text.length, CodeToken.Keyword)
            return marks.line(0)
        }
        start.find(text)?.let { marks.add(it.range.first, it.range.last + 1, CodeToken.Number) }
        for (found in inline.findAll(text)) {
            val token = when (found.value[0]) {
                '`' -> CodeToken.Text
                '*' -> CodeToken.Type
                '<' -> CodeToken.Comment
                else -> CodeToken.Attribute
            }
            marks.add(found.range.first, found.range.last + 1, token)
        }
        return marks.line(0)
    }
}
