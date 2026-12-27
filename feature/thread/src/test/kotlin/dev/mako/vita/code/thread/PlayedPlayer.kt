package dev.mako.vita.code.thread

import androidx.media3.common.FlagSet
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import java.lang.reflect.Proxy

/** A player that plays nothing and is where the test says. */
internal class PlayedPlayer(private val playback: Playback, private val lengthMs: Long) {
    var at = 0L
    val sought = ArrayList<Long>()

    private val player = Proxy.newProxyInstance(javaClass.classLoader, arrayOf(ExoPlayer::class.java)) { self, method, given ->
        when (method.name) {
            "getCurrentPosition" -> at
            "getDuration" -> lengthMs
            "getPlaybackState" -> Player.STATE_READY
            "isPlaying" -> true
            "seekTo" -> { if (given.size == 1) { at = given[0] as Long; sought += at }; null }
            "hashCode" -> 1
            "equals" -> given[0] === self
            "toString" -> "played"
            else -> when (method.returnType) {
                Boolean::class.javaPrimitiveType -> false
                Int::class.javaPrimitiveType -> 0
                Long::class.javaPrimitiveType -> 0L
                Float::class.javaPrimitiveType -> 0f
                else -> null
            }
        }
    } as ExoPlayer

    init {
        Playback::class.java.getDeclaredField("made").apply { isAccessible = true }.set(playback, player)
    }

    /** Lets it have begun. */
    fun begins() = playback.onEvents(player, Player.Events(FlagSet.Builder().build()))
}
