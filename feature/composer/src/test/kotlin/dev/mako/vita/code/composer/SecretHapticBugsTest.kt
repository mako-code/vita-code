package dev.mako.vita.code.composer

import dev.mako.vita.code.testing.Refusal
import dev.mako.vita.code.testing.json
import dev.mako.vita.code.ui.Feel
import dev.mako.vita.code.ui.Haptics
import org.junit.Assert.assertEquals
import org.junit.Test

internal class SecretHapticBugsTest : LongCards() {
    @Test
    fun `only a successful save gives one commit haptic`() = with(stage) {
        mac.answers["secrets.answerRequest"] = { throw Refusal("OrchestrationDispatchError", "Save failed") }
        asks("v", """"type":"secret_request","secretStatus":"pending","label":"Deploy key"""")
        until("the field") { sees("Deploy key") }; turn(600)
        type("sample", into = "Deploy key")
        var commits = 0
        Haptics.listener = { feel, _ -> if (feel == Feel.Commit) commits++ }
        try {
            tap("Save"); until("the error") { sees("Save failed") }
            assertEquals(0, commits)
            mac.answers["secrets.answerRequest"] = { json("{}") }
            tap("Save"); until("saved") { sees("Saved") }; turn(300)
            assertEquals(1, commits)
        } finally {
            Haptics.listener = null
        }
    }
}
