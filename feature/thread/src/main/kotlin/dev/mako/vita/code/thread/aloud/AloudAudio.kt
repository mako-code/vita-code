package dev.mako.vita.code.thread

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import androidx.core.content.ContextCompat

/** The phone's sound, shared with other apps: asked for before reading, given back after it. */
internal class AloudAudio(private val context: Context, private val onLost: (forNow: Boolean) -> Unit, private val onBack: () -> Unit) {
    private val manager = context.getSystemService(AudioManager::class.java)
    private var held = false
    private val request = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
        .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
        // Words spoken more quietly under something else are words missed.
        .setWillPauseWhenDucked(true)
        .setOnAudioFocusChangeListener { change ->
            when (change) {
                AudioManager.AUDIOFOCUS_LOSS -> onLost(false)
                AudioManager.AUDIOFOCUS_LOSS_TRANSIENT, AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> onLost(true)
                AudioManager.AUDIOFOCUS_GAIN -> onBack()
            }
        }.build()

    /** Headphones came out, or their connection dropped. */
    private val unplugged = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) onLost(false)
        }
    }

    /** False while something that can't be interrupted has the sound, such as a call. */
    fun take(): Boolean {
        if (manager.requestAudioFocus(request) != AudioManager.AUDIOFOCUS_REQUEST_GRANTED) return false
        if (!held) ContextCompat.registerReceiver(context, unplugged, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY), ContextCompat.RECEIVER_NOT_EXPORTED)
        held = true
        return true
    }

    fun give() {
        if (!held) return
        held = false
        manager.abandonAudioFocusRequest(request)
        context.unregisterReceiver(unplugged)
    }
}
