package dev.mako.vita.code.ui.sign

import androidx.compose.ui.graphics.Color
import dev.mako.vita.code.ui.Icons

/** A plain sign for each kind of agent, told apart by its shape. None is round: in a window it would become a target with the stream around it. */
enum class AgentSign(val path: String, private val night: Color? = null, private val day: Color? = null) {
    Asterisk(Icons.Asterisk, Color(0xFFE8A27C), Color(0xFFB4582F)),
    Hexagon(Icons.Hexagon),
    Diamond(Icons.Diamond);

    /** Its own color, where it has one. */
    fun color(dark: Boolean): Color? = if (dark) night else day

    companion object {
        fun of(driver: String?): AgentSign = when (driver) {
            "claudeAgent" -> Asterisk
            "codex" -> Hexagon
            else -> Diamond
        }
    }
}
