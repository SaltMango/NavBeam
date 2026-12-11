package io.github.saltmango.navbeam.nav.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.ToneGenerator
import android.speech.tts.TextToSpeech
import io.github.saltmango.navbeam.core.AppLog
import io.github.saltmango.navbeam.nav.routing.Maneuver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale

enum class VoiceMode { OFF, TONE, FULL }

/**
 * Turn-by-turn voice guidance controller (OFF, TONE beep, or FULL spoken TTS).
 * Routes audio through `USAGE_ASSISTANCE_NAVIGATION_GUIDANCE` so prompts reach connected Bluetooth helmets.
 */
class VoiceManager(context: Context) {

    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences("voice", Context.MODE_PRIVATE)

    private val _mode = MutableStateFlow(
        runCatching { VoiceMode.valueOf(prefs.getString(KEY_MODE, VoiceMode.TONE.name)!!) }
            .getOrDefault(VoiceMode.TONE)
    )
    val mode = _mode.asStateFlow()

    fun setMode(m: VoiceMode) {
        prefs.edit().putString(KEY_MODE, m.name).apply()
        _mode.value = m
        if (m == VoiceMode.OFF) {
            tts?.stop()
        } else if (m == VoiceMode.FULL) {
            ensureTts()
        }
    }

    @Volatile private var tts: TextToSpeech? = null
    @Volatile private var ttsReady = false
    private var tone: ToneGenerator? = null

    private fun ensureTts() {
        if (tts != null) return
        tts = TextToSpeech(app) { status ->
            ttsReady = status == TextToSpeech.SUCCESS
            if (ttsReady) {
                tts?.language = Locale.getDefault()
                tts?.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
            } else {
                AppLog.w(TAG, "TextToSpeech init failed: $status")
            }
        }
    }

    private fun playTone() {
        runCatching {
            if (tone == null) tone = ToneGenerator(AudioManager.STREAM_MUSIC, 80)
            tone?.startTone(ToneGenerator.TONE_PROP_BEEP, 180)
        }.onFailure { AppLog.w(TAG, "playTone failed: ${it.message}") }
    }

    /** One-off spoken status alert (e.g. "Dash disconnected") even in TONE mode; silent when OFF. */
    fun alert(text: String) {
        if (_mode.value == VoiceMode.OFF) return
        speak(text)
    }

    private fun speak(text: String) {
        ensureTts()
        if (ttsReady) tts?.speak(text, TextToSpeech.QUEUE_FLUSH, null, text.hashCode().toString())
        else playTone()
    }

    private var lastManeuverKey = -1.0
    private var farDone = false
    private var nearDone = false
    private var arrived = false

    fun maybeAnnounce(maneuver: Maneuver?, distanceM: Double, remainingM: Double) {
        if (_mode.value == VoiceMode.OFF) return

        if (remainingM in 0.0..ARRIVE_M && !arrived) {
            arrived = true
            if (_mode.value == VoiceMode.FULL) speak("You have arrived at your destination") else playTone()
            return
        }
        if (remainingM > ARRIVE_M) arrived = false

        if (maneuver == null) return
        if (maneuver.cumulativeMeters != lastManeuverKey) {
            lastManeuverKey = maneuver.cumulativeMeters
            farDone = false
            nearDone = false
        }
        when {
            distanceM < NEAR_M && !nearDone -> {
                nearDone = true
                farDone = true
                if (_mode.value == VoiceMode.FULL) {
                    speak(VoicePhraseFormatter.formatNearPhrase(maneuver))
                } else {
                    playTone()
                }
            }
            distanceM in NEAR_M..FAR_M && !farDone -> {
                farDone = true
                if (_mode.value == VoiceMode.FULL) {
                    speak(VoicePhraseFormatter.formatFarPhrase(maneuver, distanceM))
                } else {
                    playTone()
                }
            }
        }
    }

    fun resetTrip() {
        lastManeuverKey = -1.0
        farDone = false
        nearDone = false
        arrived = false
    }

    fun shutdown() {
        runCatching { tts?.stop(); tts?.shutdown() }
        tts = null
        ttsReady = false
        runCatching { tone?.release() }
        tone = null
    }

    companion object {
        private const val TAG = "VoiceManager"
        private const val FAR_M = 450.0
        private const val NEAR_M = 60.0
        private const val ARRIVE_M = 30.0
        private const val KEY_MODE = "mode"

        @Volatile private var instance: VoiceManager? = null
        fun get(context: Context): VoiceManager =
            instance ?: synchronized(this) {
                instance ?: VoiceManager(context).also { instance = it }
            }
    }
}
