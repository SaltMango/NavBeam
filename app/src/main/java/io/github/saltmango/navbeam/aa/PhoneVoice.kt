package io.github.saltmango.navbeam.aa

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Build

/**
 * Captures 16 kHz mono voice for Gemini/Assistant using the connected Bluetooth headset microphone
 * when available, falling back to the phone's built-in microphone.
 */
class PhoneVoice(
    private val context: Context,
    private val log: (String) -> Unit,
) : VoiceSource {
    private val audio = context.getSystemService(AudioManager::class.java)
    @Volatile private var recorder: AudioRecord? = null
    private var routed = false

    fun permitted(): Boolean =
        context.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    @Synchronized
    override fun open(): Boolean {
        if (!permitted()) {
            log("microphone: no permission to record, Gemini cannot hear")
            return false
        }
        val headset = preferHeadset()
        val started = newRecorder()?.let { start(it, headset) }
        if (started == null) {
            releaseHeadset()
        } else {
            recorder = started
            log(CallAudioRoute.microphoneLine(headset?.type))
        }
        return started != null
    }

    @SuppressLint("MissingPermission") // open() verifies RECORD_AUDIO permission first
    private fun newRecorder(): AudioRecord? {
        val min = AudioRecord.getMinBufferSize(AaMicrophone.SAMPLE_RATE, CHANNEL, ENCODING)
        val size = maxOf(min, AaMicrophone.CHUNK_SAMPLES * 2 * MIN_CHUNKS)
        val r = runCatching {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                AaMicrophone.SAMPLE_RATE,
                CHANNEL,
                ENCODING,
                size,
            )
        }.onFailure {
            log("microphone: the recorder could not be made: $it")
        }.getOrNull()
        if (r != null && r.state != AudioRecord.STATE_INITIALIZED) r.release()
        return r?.takeIf { it.state == AudioRecord.STATE_INITIALIZED }
    }

    private fun start(r: AudioRecord, headset: AudioDeviceInfo?): AudioRecord? {
        headset?.let { device -> inputOf(device)?.let { r.preferredDevice = it } }
        runCatching { r.startRecording() }
        if (r.recordingState == AudioRecord.RECORDSTATE_RECORDING) return r
        log("microphone: the recorder did not start (microphone busy?)")
        r.release()
        return null
    }

    override fun read(into: ShortArray): Int = try {
        recorder?.read(into, 0, into.size) ?: -1
    } catch (_: IllegalStateException) {
        // Expected if close() concurrently stops/releases AudioRecord to unblock the mic thread.
        -1
    }

    @Synchronized
    override fun close() {
        recorder?.let { r ->
            runCatching { r.stop() }
            r.release()
        }
        recorder = null
        releaseHeadset()
    }

    private fun preferHeadset(): AudioDeviceInfo? = runCatching {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val headset = audio.availableCommunicationDevices.firstOrNull {
                it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            if (headset != null) routed = audio.setCommunicationDevice(headset)
            headset?.takeIf { routed }
        } else {
            @Suppress("DEPRECATION")
            if (audio.isBluetoothScoAvailableOffCall) {
                audio.startBluetoothSco()
                routed = true
            }
            null
        }
    }.onFailure {
        log("microphone: headset could not be chosen ($it), falling back to phone mic")
    }.getOrNull()

    private fun inputOf(device: AudioDeviceInfo): AudioDeviceInfo? =
        audio.getDevices(AudioManager.GET_DEVICES_INPUTS).firstOrNull {
            it.type == device.type && it.address == device.address
        }

    private fun releaseHeadset() {
        if (!routed) return
        routed = false
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                audio.clearCommunicationDevice()
            } else {
                @Suppress("DEPRECATION")
                audio.stopBluetoothSco()
            }
        }
    }

    private companion object {
        const val CHANNEL = AudioFormat.CHANNEL_IN_MONO
        const val ENCODING = AudioFormat.ENCODING_PCM_16BIT
        const val MIN_CHUNKS = 4
    }
}
