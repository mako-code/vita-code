package dev.mako.vita.protocol

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class CommandPreviewTest {
    private fun previews(vararg cases: Pair<String, String>) {
        for ((command, preview) in cases) assertEquals(command, preview, commandPreviewText(command))
    }

    @Test
    fun `says what runs and not what sets it up`() = previews(
        "cd test-ci; export BASE=\"/Users/me\" REPORT=\"beta one\"; ./gradlew :app:test" to "./gradlew :app:test",
        "/bin/zsh -lc 'cd app && export A=1 && npm test -- --watch'" to "npm test -- --watch",
        "cd app\nset -euo pipefail\nsource .env\nnpm test | tail -20" to "npm test | tail -20",
        "cd app || exit 1; npm test" to "npm test",
        "cd app || { echo gone; exit 1; }; npm test" to "npm test",
        "npm test; cd ../web && npm run lint" to "npm test; npm run lint",
        "npm test && cd ../web; npm run lint" to "npm test; npm run lint",
        "export TOKEN=\$(gh auth token); npm test" to "npm test",
        "cd app && bash -c 'export A=secret; npm test'" to "npm test",
        "(cd app && A=1 npm test) 2>&1 | tail" to "(npm test) 2>&1 | tail",
        "cd app && python3 - <<'X'\nprint(1)\nX" to "python3 - <<'X'",
        "cd app && npm start &" to "npm start &",
        "for f in a b; do export A=1; cat \$f; done" to "for f in a b; do cat \$f; done",
        "\$env:TOKEN = 'secret'; npm test" to "npm test",
    )

    @Test
    fun `leaves other commands as they were`() {
        for (command in listOf(
            "git status --short", "rg -n \"foo;  cd bar\" src && git status", "make CC=clang", "echo it's",
            "python3 - <<'X'\nprint(1)\nX", "# Look\nls", "if cd app; then ls; fi", "case \$x in a) ls;; esac", "npm start &",
        )) assertEquals(command, commandDisplayText(command), commandPreviewText(command))
    }

    @Test
    fun `never shows the values of the environment`() {
        previews(
            "cd app" to "cd app",
            "export TOKEN=secret" to "export TOKEN=…",
            "cd app && export TOKEN='secret two'" to "cd app && export TOKEN=…",
            "TOKEN=secret" to "TOKEN=…",
            "set -gx TOKEN secret" to "set -gx TOKEN …",
            "TOKEN=secret npm test" to "npm test",
            "env TOKEN=secret npm test" to "npm test",
            "sudo -u me TOKEN=secret npm test" to "sudo -u me npm test",
            "timeout 60 env TOKEN=secret npm test" to "timeout 60 npm test",
            "2>/dev/null TOKEN=secret npm test" to "2>/dev/null npm test",
            "docker run -e TOKEN=secret --env=KEY=secret web" to "docker run -e TOKEN=… --env=KEY=… web",
        )
        for (command in listOf(
            "/bin/zsh -lc \"cd app; export TOKEN=\"secret; npm test",
            "export TOKEN=\"secret; npm test",
            "npm test; export TOKEN=secret; npm run lint",
            "f() { export TOKEN=secret; npm test; }; f",
            "env -S 'TOKEN=secret npm test'",
            "eval 'export TOKEN=secret'",
            "OUT=\$(TOKEN=secret npm test)",
            "if TOKEN=secret npm test; then ls; fi",
        )) assertFalse("$command: ${commandPreviewText(command)}", "secret" in commandPreviewText(command))
    }

    @Test
    fun `stays quick on long scripts`() {
        val setup = "export A=secret; ".repeat(5_000)
        assertFalse("secret" in commandPreviewText(setup + "npm test"))
        assertFalse("secret" in commandPreviewText("(".repeat(2_000) + setup))
        for (opener in listOf("do ", "{ ", "! ", "f() { ")) assertFalse(opener, "secret" in commandPreviewText(opener.repeat(20_000) + setup))
    }
}
