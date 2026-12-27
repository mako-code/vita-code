package dev.mako.vita.protocol

import kotlin.random.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HighlightLexersTest {
    /** The code with a letter for the token before each colored piece. */
    private fun marked(language: String, code: String): String {
        var state = 0
        return code.lines().joinToString("\n") { text ->
            val line = codeLexer(language)!!.line(text, state)
            state = line.next
            buildString {
                var at = 0
                repeat(line.size) {
                    append(text, at, line.start(it)).append(line.token(it).name[0]).append('{').append(text, line.start(it), line.end(it)).append('}')
                    at = line.end(it)
                }
                append(text, at, text.length)
            }
        }
    }

    @Test fun kotlin() = assertEquals(
        "M{@Composable} K{private} K{fun} F{name}(a: T{Int} = N{0x1F}, b: T{String}?) = T{\"a \\\" \$b\"} C{// end}\nC{/* a /* b */}\nC{c */} K{val} c = T{'x'}",
        marked("kt", "@Composable private fun name(a: Int = 0x1F, b: String?) = \"a \\\" \$b\" // end\n/* a /* b */\nc */ val c = 'x'"),
    )

    @Test fun textOverSeveralLines() = assertEquals("K{val} a = T{\"\"\"x}\nT{// y}\nT{\"\"\"}.F{trim}()", marked("kotlin", "val a = \"\"\"x\n// y\n\"\"\".trim()"))

    @Test fun typescript() = assertEquals(
        "K{const} x: T{Map}<T{string}, T{number}> = K{new} T{Map}(); K{return} <T{Button} onClick={() => F{go}(T{`a \${b}`})}>hi</T{Button}>; x.F{replace}(T{/[/]a/g}, T{''}) / N{2}",
        marked("tsx", "const x: Map<string, number> = new Map(); return <Button onClick={() => go(`a \${b}`)}>hi</Button>; x.replace(/[/]a/g, '') / 2"),
    )

    @Test fun rustAndPython() {
        assertEquals("M{#[derive(Debug)]}\nK{fn} F{a}<'a>(x: &'a T{str}) -> T{u8} { F{println}!(T{\"{}\"}, T{'c'}) }", marked("rust", "#[derive(Debug)]\nfn a<'a>(x: &'a str) -> u8 { println!(\"{}\", 'c') }"))
        assertEquals("M{@cache}\nK{def} F{f}(x): C{# no}\n    T{\"\"\"doc}\nT{    more\"\"\"}\n    K{return} fT{'{x}'}", marked("py", "@cache\ndef f(x): # no\n    \"\"\"doc\n    more\"\"\"\n    return f'{x}'"))
    }

    @Test fun shell() = assertEquals("K{if} [ A{\$A} = T{\"b c\"} ]; K{then} curl -s a#b A{\${URL}} C{# get}", marked("sh", "if [ \$A = \"b c\" ]; then curl -s a#b \${URL} # get"))

    @Test fun data() {
        assertEquals("{A{\"a\"}: T{\"b\"}, A{\"c\"}: [N{1}, N{-2.5e3}, K{true}]}", marked("json", "{\"a\": \"b\", \"c\": [1, -2.5e3, true]}"))
        assertEquals("A{name}: Build it C{# x}\nA{on}:\n  - A{run}: T{\"npm ci\"}\n    A{port}: N{8080}\n    A{ok}: K{true}", marked("yml", "name: Build it # x\non:\n  - run: \"npm ci\"\n    port: 8080\n    ok: true"))
        assertEquals("T{[a.b]}\nA{key} = T{\"v\"} C{# c}\nA{n} = N{3}", marked("toml", "[a.b]\nkey = \"v\" # c\nn = 3"))
    }

    @Test fun web() {
        assertEquals(
            "<T{div} A{class}=T{\"a}\nT{b\"}>x C{<!-- y} \nC{z -->}</T{div}>\n<T{script}>\nK{let} a = N{1}\n</T{script}>".replace("C{<!-- y} ", "C{<!-- y }"),
            marked("html", "<div class=\"a\nb\">x <!-- y \nz --></div>\n<script>\nlet a = 1\n</script>"),
        )
        assertEquals("T{.a}:T{hover} {\n  A{color}: N{#fff};\n  A{margin}: N{0} N{4px} F{var}(A{--x}); C{/* c */}\n}", marked("css", ".a:hover {\n  color: #fff;\n  margin: 0 4px var(--x); /* c */\n}"))
    }

    @Test fun sqlAndDiff() {
        assertEquals("K{SELECT} F{count}(*) K{FROM} t K{WHERE} a = T{'x'} C{-- y}", marked("sql", "SELECT count(*) FROM t WHERE a = 'x' -- y"))
        assertEquals("M{@@ -1 +1 @@}\nR{-a}\nA{+b}\n c", marked("diff", "@@ -1 +1 @@\n-a\n+b\n c"))
    }

    @Test fun namesFromFences() {
        for (name in listOf("Kotlin", "java", "swift", "js", "python", "rust", "go", "c", "c++", "C#", "bash", "json", "yaml", "toml", "xml", "css", "sql", "diff", "md")) assertNotNull(name, codeLexer(name))
        assertNull(codeLexer("text"))
        assertNull(codeLexer(null))
    }

    @Test fun anyTextStaysInsideItsLine() {
        val random = Random(3)
        val pieces = listOf("\"", "'", "`", "/*", "*/", "//", "<", ">", "</script>", "<style>", "a", "Name", " ", "1", ".", "#", "$", "{", "}", "\\", "@", "-", ":", "=", "\"\"\"", "é", "😀", "<!--", "-->", "&")
        for (language in listOf("kotlin", "tsx", "rust", "python", "bash", "json", "yaml", "toml", "html", "css", "sql", "diff", "md", "php", "lua", "csharp", "powershell")) {
            var state = 0
            repeat(400) {
                val text = buildString { repeat(random.nextInt(12)) { append(pieces.random(random)) } }
                val line = codeLexer(language)!!.line(text, state)
                state = line.next
                var at = 0
                repeat(line.size) {
                    assertTrue("$language: $text", line.start(it) >= at && line.end(it) > line.start(it) && line.end(it) <= text.length)
                    at = line.end(it)
                }
            }
        }
    }
}
