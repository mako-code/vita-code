package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Test

class CommandLabelTest {
    private fun programs(vararg cases: Pair<String, String?>, windowsHost: Boolean = false) {
        for ((command, program) in cases) assertEquals(command, program, commandProgramName(command, windowsHost))
    }

    @Test
    fun `unwraps shell scripts without executing them`() = programs(
        "bash -euo pipefail -c \"ls -la\"" to "ls",
        "zsh -lc 'CI=1 env -u DEBUG sudo -u root vp test run'" to "vp",
        // A multiline script whose later line quotes again must still label its first program.
        "/bin/zsh -lc 'git status\nsed -n '\"'1,20p' apps/web/src/components/DiffPanel.tsx\"" to "git",
        "powershell -NoP -exec bypass -c \"git status\"" to "git",
        """powershell -Command ".venv\Scripts\python.exe -m pytest"""" to "python.exe",
        """cmd /c "node_modules\.bin\vitest run"""" to "vitest",
        """cmd /c node_modules\.bin\vitest.cmd run""" to "vitest.cmd",
        // cmd strips the outer pair of doubled quotes, leaving the spaced path quoted.
        """cmd /s /c ""C:\Program Files\Git\cmd\git.exe" status"""" to "git.exe",
        // One quoted pair cannot be told from an inline script: the first word is the program.
        """cmd /c "C:\Python312\python scripts\build.bat"""" to "python",
        // cmd reads a payload attached to /c or /k.
        "cmd /c\"npm test\"" to "npm",
        "cmd.exe /s /Kgit status" to "git",
        // POSIX shells read `\` as an escape, not a path separator.
        """bash -c 'my\tool --version'""" to "mytool",
        "fish -C 'set -x CI 1' -c 'git status'" to "git",
        "fish -dcomplete -lc 'git status'" to "git",
        "fish --debug-output fish.log -c 'git status'" to "git",
        // Bash's `-O` takes a shopt name; zsh's is a flag.
        "bash -O extglob -c 'git status'" to "git",
        "zsh -O -c 'git status'" to "git",
        "zsh --emulate sh -c 'git status'" to "git",
    )

    @Test
    fun `keeps ordinary programs and actual shell launches`() = programs(
        "sudo -u root pnpm test" to "pnpm",
        "zsh script.sh -c 'git status'" to "zsh",
        """my\tool --version""" to "mytool",
        """a\b\c --version""" to "abc",
        // PowerShell's call operator needs no space before a quoted executable.
        """&"C:\Program Files\Git\cmd\git.exe" status""" to "git.exe",
        """&'C:\tools\run.exe' -Release""" to "run.exe",
        // A backtick is literal inside PowerShell single quotes.
        """&'C:\tools\my`tool.exe' -Release""" to "my`tool.exe",
    )

    @Test
    fun `reads bare backslash paths as Windows paths on a Windows host`() = programs(
        """.venv\Scripts\python.exe -m pytest""" to "python.exe",
        """node_modules\.bin\vitest run""" to "vitest",
        """bash -c 'my\tool --version'""" to "mytool",
        windowsHost = true,
    )

    @Test
    fun `does not take a PowerShell stdin marker for a program`() = programs(
        "pwsh -NoProfile -Command -" to null,
        "powershell -c -" to null,
        "powershell.exe -File -" to null,
    )

    @Test
    fun `skips shell setup unless an assignment runs a command`() = programs(
        "vp test && git status" to "vp",
        "cd packages/client-runtime && vp test run" to "vp",
        "# first comment\n  # second comment\ngit status" to "git",
        "source ~/.nvm/nvm.sh && nvm use" to "nvm",
        "DIR=\"$(python3 -c \"import sys; print(sys.version)\")\" && pnpm test" to null,
    )

    @Test
    fun `unwraps process launchers`() = programs(
        "timeout 10s python3 script.py" to "python3",
        "script -qec \"cd /app && pytest -q\" /dev/null" to "pytest",
        "script -q -a /dev/null git status" to "git",
        "script --quiet --return -c \"git status\" /dev/null" to "git",
        "script -qc\"npm test\" /dev/null" to "npm",
        "nice make -j8" to "make",
        "nice -n -5 python3 -c \"print(1)\"" to "python3",
        "nice --adjustment=10 cargo test" to "cargo",
        "nice -10 cargo test" to "cargo",
        "nice -n 10 -- git status" to "git",
        "time -p -- git status" to "git",
        "/usr/bin/time 2>time.txt -l cargo test" to "cargo",
        "/usr/bin/time 2> time.txt cargo test" to "cargo",
        "/usr/bin/time -f \"%M KB\" -o time.txt cargo test" to "cargo",
        "gtime --format=%M -v -- npm test" to "npm",
        "stdbuf -oL -e 0 python3 train.py" to "python3",
        "stdbuf --output=L tail -f log" to "tail",
        "setsid -fw -- node server.js" to "node",
        "caffeinate -dims -t 600 make" to "make",
        "caffeinate -it600 make" to "make",
        "ionice -c 2 -n7 rsync -a a b" to "rsync",
        "ionice -c3 nice -n 19 stdbuf -o0 cargo build" to "cargo",
        "setsid --unheard-of cargo" to "setsid",
        "caffeinate" to "caffeinate",
        // Without a valid wrapped command, nice is the program.
        "nice -n 10" to "nice",
        "nice -n invalid cargo" to "nice",
    )

    @Test
    fun `labels a negated pipeline by its own program`() = programs(
        "! git diff --quiet" to "git",
        "bash -c '! grep -q x f && npm test'" to "grep",
        // Negation flips which branch runs, so a later branch must not supply the label.
        "! true || npm test" to null,
    )

    @Test
    fun `does not treat shell syntax and lookups as executions`() = programs(
        "command -v git" to null,
        "command -v rg || exit 1" to null,
        "if test -f package.json; then vp test; fi" to null,
    )

    @Test
    fun `skips redirections before the program`() = programs(
        ">\"\" git status" to "git",
        "2>'' git status" to "git",
        "nohup >\"\" git status" to "git",
        "command sudo >\"\" git status" to "git",
        "command nohup 2>err git status" to "git",
        "command nohup > out git status" to "git",
        "command <<<\"\" -p git status" to "git",
        "builtin <<<\"\" -- echo hi" to "echo",
    )

    @Test
    fun `labels the command after a lookup guard or a heredoc`() = programs(
        "command -v pnpm >/dev/null && pnpm install" to "pnpm",
        "command -pv node && node build.js" to "node",
        "command -V rg >/dev/null 2>&1 || exit 1; rg TODO" to "rg",
        // Bash decodes an ANSI-C quoted delimiter, so the body ends at `EOF`.
        "cd repo <<$'E\\x4fF'\nbody\nEOF\ngit status" to "git",
        // `$$` is literal, so the quote after it is an ordinary one: the delimiter is `$$x`.
        "cd repo <<$$'x'\nbody\n$\$x\ngit status" to "git",
    )

    @Test
    fun `decodes ANSI-C bytes as UTF-8`() {
        for ((command, program, display) in listOf(
            Triple("bash -c $'caf\\xc3\\xa9 --version'", "café", "café --version"),
            Triple("bash -c $'caf\\303\\251 --version'", "café", "café --version"),
            Triple("bash -c $'echo \\xef\\xbb\\xbfhi'", "echo", "echo \uFEFFhi"),
        )) {
            assertEquals(command, program, commandProgramName(command))
            assertEquals(command, display, commandDisplayText(command))
        }
    }

    @Test
    fun `labels and displays fish payloads`() {
        for ((command, program, display) in listOf(
            Triple("fish -c'git status'", "git", "git status"),
            Triple("fish -lc'git status'", "git", "git status"),
            Triple("fish --command='git status'", "git", "git status"),
            Triple("fish -c\"echo a\ngit status\"", "git", "echo a\ngit status"),
            Triple("fish -dcomplete -c'git status'", "git", "git status"),
            Triple("fish -c'git status' extra", "git", "fish -c'git status' extra"),
            Triple("fish -c'echo a' -c'echo b'", "echo", "fish -c'echo a' -c'echo b'"),
            Triple("fish --command=", null, "fish --command="),
        )) {
            assertEquals(command, program, commandProgramName(command))
            assertEquals(command, display, commandDisplayText(command))
        }
    }

    @Test
    fun `deep nesting and long input neither throw nor stall`() {
        val nested = (1..200).fold("git status") { command, _ -> "bash -c '" + command.replace("'", "'\\''").take(5_000) + "'" }
        val inputs = listOf(
            "\"$(".repeat(20_000), "\${a:-".repeat(20_000), "$((".repeat(20_000), "a; ".repeat(50_000), "<<a\n".repeat(20_000),
            "((".repeat(20_000), "`\\".repeat(20_000), "a=[".repeat(20_000), "{a,".repeat(5_000), "cat <<E\n" + "x\\\n".repeat(50_000),
            "C:" + "\\a".repeat(5_000), nested,
        )
        val started = System.nanoTime()
        for (input in inputs) {
            commandProgramName(input)
            commandDisplayText(input)
            commandHighlightLanguage(input)
            embeddedScripts(input)
        }
        val seconds = (System.nanoTime() - started) / 1e9
        assertEquals("took $seconds s", true, seconds < 10)
    }
}
