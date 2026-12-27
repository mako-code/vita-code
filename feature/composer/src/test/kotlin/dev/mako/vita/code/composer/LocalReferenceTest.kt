package dev.mako.vita.code.composer

import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Why tools/check-references.py exists. Once such references are told apart, this fails and the rule can go. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class LocalReferenceTest {
    private val stage = Stage()
    private var word by mutableStateOf("old")
    private val heard = HashMap<String, () -> String>()

    @After fun end() = stage.end()

    /** Uses what it is given as it is. Compose compares functions by identity here, so it gets the new one. */
    @Composable
    private fun Using(name: String, ask: () -> String) {
        heard[name] = ask
    }

    /** Keeps the latest one for later, which compares with equals. */
    @Composable
    private fun Keeping(name: String, ask: () -> String) {
        val latest by rememberUpdatedState(ask)
        heard[name] = { latest() }
    }

    @Composable
    private fun Parent() {
        val now = word
        fun say() = now
        Column {
            Using("reference, used", ::say)
            Using("lambda, used") { say() }
            Keeping("reference, kept", ::say)
            Keeping("lambda, kept") { say() }
        }
    }

    @Test
    fun `a kept reference to a local function stays at what it captured first`() {
        stage.show { Parent() }
        assertEquals(setOf("old"), heard.values.map { it() }.toSet())
        word = "new"
        stage.turn(200)
        assertEquals(
            mapOf("reference, used" to "new", "lambda, used" to "new", "reference, kept" to "old", "lambda, kept" to "new"),
            heard.mapValues { it.value() },
        )
    }
}
