package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandDisplayTest {
    private fun displays(vararg cases: Pair<String, String>) {
        for ((command, display) in cases) assertEquals(command, display, commandDisplayText(command))
    }

    @Test
    fun `hides the shell launch around a script`() = displays(
        "bash -eo pipefail -c \"printf ok\"" to "printf ok",
        "zsh --emulate sh -c 'printf ok'" to "printf ok",
        // Codex replaces secrets before sending a command. Usually the quoting survives.
        "/bin/zsh -lc 'curl -H \"Authorization: Bearer [REDACTED_SECRET]\" https://example.com'" to
            "curl -H \"Authorization: Bearer [REDACTED_SECRET]\" https://example.com",
        """"C:\Program Files\PowerShell\7\pwsh.exe" -Command "Get-Date -Format 'yyyy-MM-dd HH:mm:ss'"""" to
            "Get-Date -Format 'yyyy-MM-dd HH:mm:ss'",
        "cmd.exe /c \"npm test\"" to "npm test",
        "cmd.exe /c\"npm test\"" to "npm test",
        "pwsh -NoProfile -Command -" to "pwsh -NoProfile -Command -",
    )

    @Test
    fun `shows control characters`() {
        assertEquals("a␛[1m␡␀\t\r\n", withVisibleControlCharacters("a\u001B[1m\u007F\u0000\t\r\n"))
    }

    @Test
    fun `picks the grammar`() {
        for ((command, language) in listOf(
            "& ./build.ps1 -Release" to "powershell",
            """&'C:\tools\run.ps1'""" to "powershell",
            "&>/dev/null npm test" to "shellscript",
            "&>>build.log make" to "shellscript",
            """cd C:\repo; & ./build.ps1""" to "powershell",
            "case \$x in a) echo a;& b) echo b;; esac" to "shellscript",
        )) {
            assertEquals(command, language, commandHighlightLanguage(command))
        }
    }
}
