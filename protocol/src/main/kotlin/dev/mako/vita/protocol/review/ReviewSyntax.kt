package dev.mako.vita.protocol.review

/** What a stretch of code is. The app decides how each looks. */
object Syntax {
    const val Comment = 1
    const val Text = 2
    const val Number = 3
    const val Keyword = 4
    const val Type = 5
    const val Call = 6
    const val Name = 7
    const val Note = 8
}

/** Stretches of one line as start, end and kind triples. */
typealias Tokens = IntArray

private val noTokens = IntArray(0)

private class Rules(
    val line: List<String> = emptyList(),
    val block: Pair<String, String>? = null,
    val quotes: String = "\"'",
    /** Quotes that may run over several lines, longest first. */
    val long: List<String> = emptyList(),
    words: String = "",
    val ignoreCase: Boolean = false,
    /** Names starting with a capital are types. */
    val types: Boolean = true,
    val calls: Boolean = true,
    /** Extra characters a name may contain. */
    val nameChars: String = "_$",
    /** A name before one of these is a key. */
    val keyBefore: Char = '\u0000',
    val annotations: Boolean = false,
    /** A comment mark only counts at the start of a word, as `#` does in a shell. */
    val looseComment: Boolean = false,
    val nested: Boolean = false,
    val regex: Boolean = false,
    val markup: Boolean = false,
    val markdown: Boolean = false,
) {
    val words: Set<String> = words.split(' ').filterTo(HashSet()) { it.isNotEmpty() }
}

private val slash = listOf("//")
private val hash = listOf("#")
private val star = "/*" to "*/"

private val kotlin = Rules(slash, star, "\"'", listOf("\"\"\""), "abstract actual annotation as break by catch class companion const constructor continue crossinline data do dynamic else enum expect external false final finally for fun get if import in infix init inline inner interface internal is it lateinit noinline null object open operator out override package private protected public reified return sealed set super suspend tailrec this throw true try typealias typeof val var vararg when where while value", annotations = true, nested = true)
private val java = Rules(slash, star, "\"'", listOf("\"\"\""), "abstract assert boolean break byte case catch char class const continue default do double else enum exports extends false final finally float for goto if implements import instanceof int interface long module native new non-sealed null package permits private protected public record requires return sealed short static strictfp super switch synchronized this throw throws transient true try var void volatile while with yield", annotations = true)
private val script = Rules(slash, star, "\"'", listOf("`"), "abstract any as asserts async await bigint boolean break case catch class const constructor continue debugger declare default delete do else enum export extends false finally for from function get if implements import in infer instanceof interface is keyof let module namespace never new null number object of override package private protected public readonly require return satisfies set static string super switch symbol this throw true try type typeof undefined unique unknown using var void while with yield", annotations = true, regex = true)
private val swift = Rules(slash, star, "\"", listOf("\"\"\""), "actor any as associatedtype async await break case catch class continue convenience default defer deinit do dynamic else enum extension fallthrough false fileprivate final for func get guard if import in indirect infix init inout internal is isolated lazy let mutating nil nonisolated nonmutating open operator optional override postfix precedencegroup prefix private protocol public repeat required rethrows return self Self set some static struct subscript super switch throw throws true try typealias unowned var weak where while", annotations = true, nested = true)
private val go = Rules(slash, star, "\"'", listOf("`"), "any bool break byte case chan complex64 complex128 const continue default defer else error fallthrough false float32 float64 for func go goto if import int int8 int16 int32 int64 interface iota map nil package range return rune select string struct switch true type uint uint8 uint16 uint32 uint64 uintptr var")
private val rust = Rules(slash, star, "\"", emptyList(), "as async await bool break char const continue crate dyn else enum extern f32 f64 false fn for i8 i16 i32 i64 i128 if impl in isize let loop match mod move mut pub ref return self Self static str struct super trait true type u8 u16 u32 u64 u128 union unsafe use usize where while", nested = true)
private val cLike = Rules(slash, star, "\"'", emptyList(), "alignas alignof and asm auto bool break case catch char char8_t char16_t char32_t class co_await co_return co_yield concept const consteval constexpr constinit const_cast continue decltype default define delete do double dynamic_cast elif else endif enum error explicit export extern false final float for friend goto if ifdef ifndef include inline int long mutable namespace new noexcept not nullptr NULL operator or override pragma private protected public register reinterpret_cast requires return short signed sizeof static static_assert static_cast struct switch template this thread_local throw true try typedef typeid typename undef union unsigned using virtual void volatile wchar_t while id nil YES NO self super")
private val sharp = Rules(slash, star, "\"'", listOf("\"\"\""), "abstract add as async await base bool break byte case catch char checked class const continue decimal default delegate do double dynamic else enum event explicit extern false file finally fixed float for foreach get global goto if implicit in init int interface internal is lock long nameof namespace new null object operator out override params partial private protected public readonly record ref remove required return sbyte sealed set short sizeof stackalloc static string struct switch this throw true try typeof uint ulong unchecked unsafe ushort using value var virtual void volatile when where while with yield")
private val dart = Rules(slash, star, "\"'", listOf("\"\"\"", "'''"), "abstract as assert async await base bool break case catch class const continue covariant default deferred do double dynamic else enum export extends extension external factory false final finally for Function get hide if implements import in int interface is late library mixin new null num on operator part required rethrow return sealed set show static String super switch sync this throw true try typedef var void when while with yield", annotations = true)
private val scala = Rules(slash, star, "\"'", listOf("\"\"\""), "abstract case catch class def do else enum export extends extension false final finally for forSome given if implicit import infix inline lazy match new null object open opaque override package private protected return sealed super then this throw trait transparent true try type using val var while with yield", annotations = true, nested = true)
private val groovy = Rules(slash, star, "\"'", listOf("\"\"\"", "'''"), "abstract as assert boolean break byte case catch char class const continue def default do double else enum extends false final finally float for if implements import in instanceof int interface long native new null package private protected public return short static super switch synchronized this throw throws trait transient true try var void volatile while", annotations = true)
private val python = Rules(hash, null, "\"'", listOf("\"\"\"", "'''"), "and as assert async await break case class continue def del elif else except False finally for from global if import in is lambda match None nonlocal not or pass raise return self True try type while with yield", annotations = true)
private val ruby = Rules(hash, null, "\"'`", emptyList(), "alias and attr_accessor attr_reader attr_writer begin BEGIN break case class def defined? do else elsif end END ensure extend false for if in include loop module next nil not or prepend private protected public raise redo require require_relative rescue retry return self super then true undef unless until when while yield", nameChars = "_?!", looseComment = true)
private val shell = Rules(hash, null, "\"'`", emptyList(), "alias break case cd continue declare do done echo elif else esac eval exec exit export false fi for function if in local read readonly return select set shift source then time trap true unset until while", types = false, calls = false, nameChars = "_", looseComment = true)
private val php = Rules(listOf("//", "#"), star, "\"'`", emptyList(), "abstract and array as bool break callable case catch class clone const continue declare default do echo else elseif empty enum extends false final finally float fn for foreach function global goto if implements import include include_once instanceof insteadof int interface isset iterable list match mixed namespace never new null object or parent print private protected public readonly require require_once return self static string switch throw trait true try unset use var void while xor yield")
private val lua = Rules(listOf("--"), "--[[" to "]]", "\"'", emptyList(), "and break do else elseif end false for function goto if in local nil not or repeat return self then true until while")
private val sql = Rules(listOf("--"), star, "'\"`", emptyList(), "add all alter and any as asc begin between by case cast check column commit constraint create cross current_timestamp database default delete desc distinct drop else end exists explain false foreign from full group having if in index inner insert integer into is join key left like limit not null offset on or order outer over partition primary references returning right rollback row rows select set table text then transaction true truncate union unique update using values varchar view when where with", ignoreCase = true, types = false)
private val css = Rules(slash, star, "\"'", emptyList(), "important from to and not only screen media supports import include mixin extend if else for each while return function use forward", types = false, nameChars = "_-", keyBefore = ':', annotations = true)
private val json = Rules(slash, star, "\"", emptyList(), "true false null", types = false, calls = false, keyBefore = ':')
private val yaml = Rules(hash, null, "\"'", emptyList(), "true false null yes no on off", types = false, calls = false, nameChars = "_-./", keyBefore = ':', looseComment = true)
private val toml = Rules(listOf("#", ";"), null, "\"'", listOf("\"\"\"", "'''"), "true false", types = false, calls = false, nameChars = "_-.", keyBefore = '=', looseComment = true)
private val docker = Rules(hash, null, "\"'", emptyList(), "ADD ARG AS CMD COPY ENTRYPOINT ENV EXPOSE FROM HEALTHCHECK LABEL ONBUILD RUN SHELL STOPSIGNAL USER VOLUME WORKDIR", types = false, calls = false, looseComment = true)
private val make = Rules(hash, null, "\"'", emptyList(), "define else endef endif export ifdef ifeq ifndef ifneq include override unexport", types = false, calls = false, nameChars = "_-.", keyBefore = ':', looseComment = true)
private val haskell = Rules(listOf("--"), "{-" to "-}", "\"", emptyList(), "as case class data default deriving do else family forall foreign hiding if import in infix infixl infixr instance let module newtype of qualified then type where", nameChars = "_'", calls = false)
private val elixir = Rules(hash, null, "\"'", listOf("\"\"\""), "after alias and case catch cond def defdelegate defexception defguard defimpl defmacro defmodule defp defprotocol defstruct do else end false fn for if import in nil not or quote raise receive require rescue super true try unless unquote use when with", nameChars = "_?!", annotations = true)
private val zig = Rules(slash, null, "\"'", emptyList(), "align allowzero and anyerror anyframe anytype asm async await bool break callconv catch comptime const continue defer else enum errdefer error export extern false fn for if inline noalias noreturn null opaque or orelse packed pub resume return struct suspend switch test threadlocal true try type undefined union unreachable usize usingnamespace var void volatile while", annotations = true)
private val proto = Rules(slash, star, "\"'", emptyList(), "bool bytes double enum extend extensions false fixed32 fixed64 float import int32 int64 map message oneof option optional package public repeated required reserved returns rpc service sint32 sint64 stream string syntax true uint32 uint64")
private val graphql = Rules(hash, null, "\"", listOf("\"\"\""), "directive enum extend false fragment implements input interface mutation null on query scalar schema subscription true type union", annotations = true)
private val terraform = Rules(listOf("#", "//"), star, "\"", emptyList(), "data dynamic false for for_each if in locals module moved null output provider resource terraform true variable", types = false)
private val markupRules: Rules = Rules(markup = true, block = "<!--" to "-->")
private val markdownRules: Rules = Rules(markdown = true)

private val byExtension: Map<String, Rules> = buildMap {
    fun use(names: String, rules: Rules) = names.split(' ').forEach { put(it, rules) }
    use("kt kts kotlin", kotlin); use("java", java); use("js jsx ts tsx mjs cjs mts cts javascript typescript", script); use("swift", swift); use("go", go); use("rs rust", rust)
    use("c h cc cpp cxx hpp hh hxx m mm ino glsl frag vert metal", cLike); use("cs csharp", sharp); use("dart", dart); use("scala sc sbt", scala); use("groovy gradle", groovy)
    use("py pyi pyw python bzl star", python); use("rb rake gemspec podspec ruby", ruby); use("sh bash zsh fish ksh shell env", shell); use("php", php); use("lua luau", lua); use("sql", sql)
    use("css scss sass less", css); use("json jsonc json5 webmanifest ipynb", json); use("yml yaml", yaml); use("toml ini cfg conf properties editorconfig lock", toml); use("mk", make)
    use("hs lhs elm", haskell); use("ex exs", elixir); use("zig", zig); use("proto", proto); use("graphql gql", graphql); use("tf hcl tfvars", terraform)
    use("html htm xml svg vue svelte astro plist xaml xhtml storyboard xib", markupRules); use("md mdx markdown mdown mkd", markdownRules)
}
private val byName = mapOf(
    "dockerfile" to docker, "containerfile" to docker, "makefile" to make, "gnumakefile" to make, "gemfile" to ruby, "rakefile" to ruby, "podfile" to ruby, "fastfile" to ruby,
    "jenkinsfile" to groovy, "cmakelists.txt" to shell, ".gitignore" to shell, ".env" to shell, ".bashrc" to shell, ".zshrc" to shell, "build" to python, "workspace" to python,
    ".prettierrc" to json, ".eslintrc" to json, ".babelrc" to json, "package.resolved" to json, "bun.lock" to json, "composer.lock" to json, "pnpm-lock.yaml" to yaml, "yarn.lock" to yaml,
)

/**
 * Colors code line by line. It knows words, strings, numbers and comments of each language and
 * carries open comments and strings from line to line, which is enough to read by and fast enough
 * to run over a large change while it is being scrolled.
 */
class Highlighter private constructor(private val rules: Rules) {
    /** 0 is plain code. Anything else is the index of what is still open, plus one. */
    private var open = 0
    private var depth = 0
    private val out = Buffer()

    fun reset() {
        open = 0
        depth = 0
    }

    fun line(source: String): Tokens {
        if (source.length > MaxLine) return noTokens
        out.clear()
        when {
            rules.markup -> markupLine(source)
            rules.markdown -> markdownLine(source)
            else -> codeLine(source)
        }
        return out.take()
    }

    private fun closeOpen(text: String): Int {
        if (open == 1) {
            val (start, end) = rules.block!!
            var at = 0
            while (at < text.length) {
                if (text.startsWith(end, at)) {
                    at += end.length
                    if (--depth <= 0) {
                        open = 0
                        out.add(0, at, Syntax.Comment)
                        return at
                    }
                } else if (rules.nested && text.startsWith(start, at)) {
                    depth++
                    at += start.length
                } else {
                    at++
                }
            }
            out.add(0, text.length, Syntax.Comment)
            return text.length
        }
        if (open > 1) {
            val quote = rules.long[open - 2]
            val end = endOfLong(text, 0, quote)
            out.add(0, if (end == -1) text.length else end, Syntax.Text)
            if (end == -1) return text.length
            open = 0
            return end
        }
        return 0
    }

    private fun endOfLong(text: String, from: Int, quote: String): Int {
        var at = from
        while (at < text.length) {
            if (text[at] == '\\') { at += 2; continue }
            if (text.startsWith(quote, at)) return at + quote.length
            at++
        }
        return -1
    }

    private fun codeLine(text: String) {
        var at = closeOpen(text)
        // Where a slash starts a pattern and where it divides depends on what came before it.
        var operand = false
        while (at < text.length) {
            val c = text[at]
            if (c == ' ' || c == '\t') { at++; continue }
            if (rules.line.any { text.startsWith(it, at) } && (!rules.looseComment || at == 0 || text[at - 1].isWhitespace()) &&
                (rules.block == null || !text.startsWith(rules.block.first, at) || rules.block.first.length <= 2)
            ) {
                out.add(at, text.length, Syntax.Comment)
                return
            }
            if (rules.block != null && text.startsWith(rules.block.first, at)) {
                val start = at
                open = 1
                depth = 1
                at += rules.block.first.length
                while (at < text.length && open == 1) {
                    if (text.startsWith(rules.block.second, at)) {
                        at += rules.block.second.length
                        if (--depth == 0) open = 0
                    } else if (rules.nested && text.startsWith(rules.block.first, at)) {
                        depth++
                        at += rules.block.first.length
                    } else {
                        at++
                    }
                }
                out.add(start, at, Syntax.Comment)
                continue
            }
            val long = rules.long.indexOfFirst { text.startsWith(it, at) }
            if (long >= 0) {
                val quote = rules.long[long]
                val end = endOfLong(text, at + quote.length, quote)
                out.add(at, if (end == -1) text.length else end, Syntax.Text)
                if (end == -1) {
                    open = long + 2
                    return
                }
                at = end
                operand = true
                continue
            }
            if (c in rules.quotes) {
                // An apostrophe in Rust or a lone quote in prose is not a string.
                var end = at + 1
                while (end < text.length && text[end] != c) end += if (text[end] == '\\') 2 else 1
                end = minOf(end + 1, text.length)
                var after = end
                while (after < text.length && text[after] == ' ') after++
                val key = rules.keyBefore != '\u0000' && after < text.length && text[after] == rules.keyBefore
                out.add(at, end, if (key) Syntax.Name else Syntax.Text)
                at = end
                operand = true
                continue
            }
            if (rules.regex && c == '/' && !operand) {
                val end = pattern(text, at)
                if (end > 0) {
                    out.add(at, end, Syntax.Text)
                    at = end
                    operand = true
                    continue
                }
            }
            if (c.isDigit() || (c == '#' && rules === css && at + 1 < text.length && text[at + 1].isLetterOrDigit())) {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_' || text[end] == '%' || (text[end] == '.' && end + 1 < text.length && text[end + 1].isDigit()))) end++
                out.add(at, end, Syntax.Number)
                at = end
                operand = true
                continue
            }
            if (c == '@' && rules.annotations) {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] == '_' || text[end] == '.' || (rules === css && text[end] == '-'))) end++
                if (end > at + 1) out.add(at, end, Syntax.Note)
                at = end
                continue
            }
            if (c.isLetter() || c in rules.nameChars) {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] in rules.nameChars)) end++
                val word = text.substring(at, end)
                var after = end
                while (after < text.length && text[after] == ' ') after++
                val next = if (after < text.length) text[after] else '\u0000'
                val member = at > 0 && text[at - 1] == '.'
                val known = !member && (if (rules.ignoreCase) word.lowercase() else word) in rules.words
                val kind = when {
                    rules.keyBefore != '\u0000' && next == rules.keyBefore && (after + 1 >= text.length || rules.keyBefore != ':' || text[after + 1] != ':') -> Syntax.Name
                    known -> Syntax.Keyword
                    rules.types && c.isUpperCase() && word.any { it.isLowerCase() } -> Syntax.Type
                    rules.calls && next == '(' && after == end -> Syntax.Call
                    else -> 0
                }
                if (kind != 0) out.add(at, end, kind)
                operand = !(known && word in operatorWords)
                at = end
                continue
            }
            operand = c == ')' || c == ']' || c == '}'
            at++
        }
    }

    private fun pattern(text: String, from: Int): Int {
        var at = from + 1
        var group = false
        if (at >= text.length || text[at] == ' ' || text[at] == '*' || text[at] == '/' || text[at] == '>') return -1
        while (at < text.length) {
            when (text[at]) {
                '\\' -> at++
                '[' -> group = true
                ']' -> group = false
                '/' -> if (!group) {
                    at++
                    while (at < text.length && text[at].isLetter()) at++
                    return at
                }
            }
            at++
        }
        return -1
    }

    private fun markupLine(text: String) {
        var at = 0
        if (open == 1) at = closeOpen(text)
        var inTag = open == 9
        while (at < text.length) {
            if (!inTag) {
                val start = text.indexOf('<', at)
                if (start == -1) return
                if (text.startsWith("<!--", start)) {
                    val end = text.indexOf("-->", start)
                    out.add(start, if (end == -1) text.length else end + 3, Syntax.Comment)
                    if (end == -1) {
                        open = 1
                        depth = 1
                        return
                    }
                    at = end + 3
                    continue
                }
                var end = start + 1
                if (end < text.length && (text[end] == '/' || text[end] == '!' || text[end] == '?')) end++
                val name = end
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "-_:.")) end++
                if (end > name) out.add(name, end, Syntax.Keyword)
                at = maxOf(end, start + 1)
                inTag = end > name
                continue
            }
            val c = text[at]
            if (c == '>') {
                inTag = false
                open = 0
                at++
            } else if (c == '"' || c == '\'') {
                val end = text.indexOf(c, at + 1).let { if (it == -1) text.length else it + 1 }
                out.add(at, end, Syntax.Text)
                at = end
            } else if (c.isLetter() || c in "@:_#") {
                var end = at + 1
                while (end < text.length && (text[end].isLetterOrDigit() || text[end] in "-_:.@")) end++
                out.add(at, end, Syntax.Name)
                at = end
            } else {
                at++
            }
        }
        open = if (inTag) 9 else 0
    }

    private fun markdownLine(text: String) {
        val trimmed = text.trimStart()
        if (trimmed.startsWith("```") || trimmed.startsWith("~~~")) {
            open = if (open == 7) 0 else 7
            out.add(0, text.length, Syntax.Comment)
            return
        }
        if (open == 7) {
            out.add(0, text.length, Syntax.Text)
            return
        }
        if (trimmed.startsWith("#")) {
            out.add(0, text.length, Syntax.Keyword)
            return
        }
        if (trimmed.startsWith(">")) {
            out.add(0, text.length, Syntax.Comment)
            return
        }
        var at = 0
        while (at < text.length) {
            if (text[at] == '`') {
                val end = text.indexOf('`', at + 1)
                if (end == -1) return
                out.add(at, end + 1, Syntax.Text)
                at = end + 1
            } else if (text[at] == '[') {
                val close = text.indexOf("](", at)
                val end = if (close == -1) -1 else text.indexOf(')', close)
                if (end == -1) { at++; continue }
                out.add(at, close + 1, Syntax.Name)
                at = end + 1
            } else {
                at++
            }
        }
    }

    private class Buffer {
        private var values = IntArray(48)
        private var size = 0
        fun clear() { size = 0 }
        fun add(start: Int, end: Int, kind: Int) {
            if (end <= start) return
            if (size + 3 > values.size) values = values.copyOf(size * 2)
            values[size++] = start
            values[size++] = end
            values[size++] = kind
        }
        fun take(): IntArray = if (size == 0) noTokens else values.copyOf(size)
    }

    companion object {
        /** A longer line is data or minified code. */
        private const val MaxLine = 5_000
        private val operatorWords = setOf("return", "typeof", "case", "in", "of", "delete", "void", "throw", "new", "else", "do", "await", "yield")

        private fun rules(name: String): Rules? {
            val leaf = name.replace('\\', '/').substringAfterLast('/').lowercase()
            return byName[leaf] ?: byExtension[leaf.substringAfterLast('.')] ?: if (leaf.startsWith("dockerfile")) docker else null
        }

        /** For a path or the name of a language. Null for text that has no rules. */
        fun of(name: String): Highlighter? = rules(name)?.let(::Highlighter)
    }
}

/**
 * Colors for every line of a changed file. Both sides are read apart, because an opened comment on
 * the old side says nothing about the new one. With the whole files at hand, a hunk that starts
 * inside a comment is colored right as well.
 */
fun highlight(file: DiffFile, contents: FileContents? = null): Array<Tokens?> {
    val result = arrayOfNulls<Tokens>(file.lines.size)
    val name = file.path
    val old = Highlighter.of(file.previousPath ?: name) ?: return result
    val new = Highlighter.of(name) ?: return result
    if (contents != null && contents.oldContents.length + contents.newContents.length < 2_000_000) {
        val oldTokens = whole(old, contents.oldContents)
        val newTokens = whole(new, contents.newContents)
        file.lines.forEachIndexed { index, line ->
            result[index] = if (line.new != null) newTokens.getOrNull(line.new - 1) else oldTokens.getOrNull((line.old ?: 0) - 1)
        }
        return result
    }
    for (hunk in file.hunks) {
        old.reset()
        new.reset()
        for (index in hunk.from until hunk.until) {
            val line = file.lines[index]
            if (line.old != null) result[index] = old.line(line.text)
            if (line.new != null) result[index] = new.line(line.text)
        }
    }
    return result
}

private fun whole(lexer: Highlighter, text: String): List<Tokens> {
    lexer.reset()
    return text.split('\n').map { lexer.line(it.removeSuffix("\r")) }
}
