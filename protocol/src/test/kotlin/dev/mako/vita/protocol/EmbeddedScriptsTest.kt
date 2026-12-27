package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class EmbeddedScriptsTest {
    /** Language, text and original spelling of each script. */
    private fun scriptsOf(command: String): List<Triple<String, String, String>> = embeddedScripts(command).map { script ->
        script.starts.forEachIndexed { index, start ->
            assertTrue(start < script.ends[index])
            if (index > 0) assertTrue(start >= script.ends[index - 1])
        }
        Triple(script.language, script.text, command.substring(script.starts.first(), script.ends.last()))
    }

    private val pythonScript = """
        from pathlib import Path
        import json

        # print every package.json name and version
        for p in sorted(Path('.').glob('**/package.json')):
            data = json.loads(p.read_text())
            print(f"{data['name']:16} {data.get('version', '?')}")

    """.trimIndent()

    @Test
    fun `finds the script inside a login shell and the script inside that`() {
        val inner = "console.log('interrupt fixture tool started'); setTimeout(() => {}, 30000)"
        assertEquals(
            listOf(
                Triple("shellscript", "node -e \"$inner\"", "node -e \\\"$inner\\\""),
                Triple("javascript", inner, inner),
            ),
            scriptsOf("/bin/bash -lc \"node -e \\\"$inner\\\"\""),
        )
    }

    @Test
    fun `reads a heredoc in the language of the interpreter it feeds`() {
        assertEquals(listOf(Triple("python", pythonScript, pythonScript)), scriptsOf("python3 - <<'PY'\n${pythonScript}PY"))
    }

    @Test
    fun `finds inline scripts`() {
        for ((command, language, script) in listOf(
            Triple("bash -euo pipefail -c 'echo hi'", "shellscript", "echo hi"),
            Triple("python3 -c 'print(1)'", "python", "print(1)"),
            Triple("node --eval \"process.exit(0)\"", "javascript", "process.exit(0)"),
            Triple("sqlite3 app.db \"select * from users\"", "sql", "select * from users"),
            Triple("env FOO=1 sudo -u bob python3 -c 'print(1)'", "python", "print(1)"),
            Triple("timeout 30 python3 -c 'print(1)'", "python", "print(1)"),
            Triple("arch -arch x86_64 node -e 'console.log(1)'", "javascript", "console.log(1)"),
            Triple("arch -d DEBUG -e FOO=1 -arm64 ruby -e 'puts 1'", "ruby", "puts 1"),
            Triple("pwsh -NoP -exec bypass -c \"Get-Date\"", "powershell", "Get-Date"),
            Triple("pwsh -SettingsFile s.json -c \"Get-Date\"", "powershell", "Get-Date"),
            Triple("powershell.exe -NoProfile -Comm \"Get-Date\"", "powershell", "Get-Date"),
            Triple("bun --cwd dir -e 'console.log(1)'", "typescript", "console.log(1)"),
            Triple("bun -d FOO:3 -l .js:jsx -e 'console.log(FOO)'", "typescript", "console.log(FOO)"),
            Triple("zsh +bc 'echo hi'", "shellscript", "echo hi"),
            Triple("FOO=$(python3 -c 'print(1)')", "python", "print(1)"),
            Triple("export FOO=$(node -e 'console.log(1)')", "javascript", "console.log(1)"),
            Triple("ARR=($(python3 -c 'print(1)'))", "python", "print(1)"),
            Triple("a[$(python3 -c 'print(1)')]=2", "python", "print(1)"),
            Triple("(( x = $(python3 -c 'print(1)') ))", "python", "print(1)"),
            Triple("for (( i = $(python3 -c 'print(0)'); i < 1; i++ )); do :; done", "python", "print(0)"),
        )) {
            assertEquals(command, listOf(Triple(language, script, script)), scriptsOf(command))
        }
    }

    @Test
    fun `takes a heredoc's language from the written file or the delimiter`() {
        assertEquals("typescript", scriptsOf("cat > src/app.ts <<'EOF'\nconst a = 1;\nEOF").single().first)
        assertEquals("yaml", scriptsOf("kubectl apply -f - <<'YAML'\nkind: Pod\nYAML").single().first)
    }

    @Test
    fun `reads CRLF as line breaks and keeps source spans`() {
        assertEquals(
            listOf(
                Triple("typescript", "const a = 1;\n", "const a = 1;\r\n"),
                Triple("python", "print(1)", "print(1)"),
            ),
            scriptsOf("cat <<'EOF' > x.ts\r\nconst a = 1;\r\nEOF\r\npython3 -c 'print(1)'\r\necho done"),
        )
    }

    @Test
    fun `finds nothing where no script is inline`() {
        for (command in listOf(
            "python3 build.py <<EOF\ndata\nEOF",
            "rg -n \"foo\" src && git status",
            "bun run dev -p 3000",
            "pwsh ./build.ps1 -c Release",
            // `-b` ends zsh's options.
            "zsh -b -c 'echo hi'",
            "echo $(( $(python3 -c 'print(1)' | ) ))",
        )) {
            assertEquals(command, emptyList<Any>(), scriptsOf(command))
        }
    }

    private fun tokenize(text: String, language: String): List<List<SyntaxToken>> {
        require(language != "unknown")
        var lineStart = 0
        return text.split(Regex("\r?\n")).map { line ->
            val tokens = Regex("\\S+|\\s+").findAll(line)
                .map { SyntaxToken(it.value, lineStart + it.range.first, language) }.toList()
            lineStart += line.length
            if (text.startsWith("\r\n", lineStart)) lineStart += 2 else if (text.startsWith("\n", lineStart)) lineStart++
            tokens
        }
    }

    private fun colorsOf(code: String, scripts: List<EmbeddedScript> = embeddedScripts(code)): List<Pair<String, String?>> {
        val lines = withEmbeddedScripts(code, tokenize(code, "shellscript"), scripts, ::tokenize)
        assertEquals(code.replace("\r\n", "\n"), lines.joinToString("\n") { line -> line.joinToString("") { it.content } })
        return lines.flatten().map { it.content to it.color }
    }

    @Test
    fun `colors each nested script with its own grammar`() {
        assertEquals(
            listOf("bash -lc \"python3 -c '" to "shellscript", "print(1)" to "python", "'\"" to "shellscript"),
            colorsOf("bash -lc \"python3 -c 'print(1)'\""),
        )
    }

    @Test
    fun `keeps the surrounding colors where a grammar is missing`() {
        val code = "cat > x.ts <<'EOF'\r\nbody\r\nEOF"
        fun characterColors(scripts: List<EmbeddedScript>) =
            colorsOf(code, scripts).flatMap { (content, color) -> content.map { color } }
        val script = embeddedScripts(code).single()
        assertEquals(characterColors(emptyList()), characterColors(listOf(script.copy(language = "unknown"))))
    }

    private fun tokensOf(vararg contents: String): List<SyntaxToken> {
        var offset = 0
        return contents.map { content -> SyntaxToken(content, offset).also { offset += content.length } }
    }

    @Test
    fun `a word keeps each piece's own token`() {
        val word = wordsOf(tokensOf("\"", "\$HOME", "\"")).single() as SyntaxPart.Word
        assertEquals(listOf("\"", "\$HOME", "\""), word.pieces.map { it.token.content })
    }

    @Test
    fun `keyed lines render the same text as the source`() {
        for (code in listOf(
            "git status\ngit diff",
            "Get-ChildItem\r\nWrite-Output done\r\n",
            "mixed\r\nendings\n\nlone \r stays",
        )) {
            val lines = code.split(Regex("\r?\n")).map { tokensOf(it) }
            assertEquals(code, keyedLines(code, lines).joinToString("") { line -> line.tokens.joinToString("") { it.content } + line.ending })
        }
    }
}
