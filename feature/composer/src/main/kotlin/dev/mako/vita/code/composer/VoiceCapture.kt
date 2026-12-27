package dev.mako.vita.code.composer

import dev.mako.vita.code.data.Language
import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import dev.mako.vita.code.data.DevicePrefs
import dev.mako.vita.code.data.MicrophoneEntry
import dev.mako.vita.code.data.MicrophoneKind
import dev.mako.vita.code.data.Prefs
import java.io.ByteArrayOutputStream
import kotlin.math.log10
import kotlin.math.sqrt

internal const val SampleRate = 16_000

private fun kind(device: AudioDeviceInfo): MicrophoneKind? = when (device.type) {
    AudioDeviceInfo.TYPE_BUILTIN_MIC -> MicrophoneKind.BuiltIn
    AudioDeviceInfo.TYPE_WIRED_HEADSET, AudioDeviceInfo.TYPE_USB_DEVICE, AudioDeviceInfo.TYPE_USB_HEADSET, AudioDeviceInfo.TYPE_USB_ACCESSORY -> MicrophoneKind.Wired
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO, AudioDeviceInfo.TYPE_BLE_HEADSET -> MicrophoneKind.Bluetooth
    else -> null
}

private fun uid(device: AudioDeviceInfo) = "${device.type}:${device.productName}:${device.address}"

/** The first microphone in the user's order that is plugged in now. New ones join the end of the list. */
internal fun chooseMicrophone(audio: AudioManager, prefs: Prefs): AudioDeviceInfo? {
    val devices = audio.getDevices(AudioManager.GET_DEVICES_INPUTS).filter { kind(it) != null }
    val order = prefs[DevicePrefs.microphones]
    val unknown = devices.filter { device -> kind(device) != MicrophoneKind.BuiltIn && order.none { it.uid == uid(device) } }
    if (unknown.isNotEmpty()) prefs[DevicePrefs.microphones] = order + unknown.map { MicrophoneEntry(kind(it)!!, uid(it), it.productName.toString()) }
    for (entry in order) {
        devices.firstOrNull { if (entry.uid != null) uid(it) == entry.uid else kind(it) == entry.kind }?.let { return it }
    }
    val natural = listOf(MicrophoneKind.Wired, MicrophoneKind.Bluetooth, MicrophoneKind.BuiltIn)
    return devices.minByOrNull { natural.indexOf(kind(it)) }
}

/** The microphone can't be used. The message is for the user. */
internal class MicrophoneException(message: String) : IllegalStateException(message)

/** Sound from the microphone as 16-bit samples, with how loud it is. Read on a thread of its own. */
internal class Microphone(context: Context, private val prefs: Prefs) : AutoCloseable {
    private val audio = context.getSystemService(AudioManager::class.java)
    private var routed = false

    @SuppressLint("MissingPermission")
    private val recorder: AudioRecord = run {
        val smallest = AudioRecord.getMinBufferSize(SampleRate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        AudioRecord.Builder().setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
            .setAudioFormat(AudioFormat.Builder().setSampleRate(SampleRate).setChannelMask(AudioFormat.CHANNEL_IN_MONO).setEncoding(AudioFormat.ENCODING_PCM_16BIT).build())
            .setBufferSizeInBytes(maxOf(smallest, SampleRate)).build()
    }

    fun start() {
        val device = chooseMicrophone(audio, prefs)
        if (device != null) {
            recorder.preferredDevice = device
            if (kind(device) == MicrophoneKind.Bluetooth) {
                audio.availableCommunicationDevices.firstOrNull { it.type == device.type && it.address == device.address }?.let { routed = audio.setCommunicationDevice(it) }
            }
        }
        recorder.startRecording()
        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) throw MicrophoneException(Language.resources.getString(R.string.composer_the_microphone_is_in_use_by_another))
    }

    /** Fills [buffer] and returns how many bytes there are, or a negative number when the microphone is gone. */
    fun read(buffer: ByteArray): Int = recorder.read(buffer, 0, buffer.size)

    override fun close() {
        runCatching { recorder.stop() }
        recorder.release()
        if (routed) audio.clearCommunicationDevice()
    }
}

/** From 0 in a quiet room to 1 for someone speaking up. */
internal fun loudness(buffer: ByteArray, count: Int): Float {
    var sum = 0.0
    for (index in 0 until count / 2) {
        val sample = (buffer[index * 2].toInt() and 0xff) or (buffer[index * 2 + 1].toInt() shl 8)
        sum += sample.toDouble() * sample
    }
    val level = sqrt(sum / (count / 2).coerceAtLeast(1)) / 32768.0
    return ((20 * log10(level.coerceAtLeast(1e-5)) + 52) / 40).coerceIn(0.0, 1.0).toFloat()
}

/** A recording other apps can play. */
internal fun wav(pcm: ByteArray): ByteArray = ByteArrayOutputStream(pcm.size + 44).apply {
    fun number(value: Int, bytes: Int) = repeat(bytes) { write(value shr (8 * it)) }
    write("RIFF".toByteArray()); number(36 + pcm.size, 4); write("WAVEfmt ".toByteArray()); number(16, 4)
    number(1, 2); number(1, 2); number(SampleRate, 4); number(SampleRate * 2, 4); number(2, 2); number(16, 2)
    write("data".toByteArray()); number(pcm.size, 4); write(pcm)
}.toByteArray()
