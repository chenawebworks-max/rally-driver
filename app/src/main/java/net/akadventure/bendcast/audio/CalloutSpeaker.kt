package net.akadventure.bendcast.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import net.akadventure.bendcast.core.audio.CalloutQueue
import net.akadventure.bendcast.core.model.AudioFocusMode
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.SpokenCallout
import java.util.Locale

class CalloutSpeaker(context: Context) : TextToSpeech.OnInitListener {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val tts = TextToSpeech(context.applicationContext, this)
    private val queue = CalloutQueue()
    private var ready = false
    private var settings = DriveSettings()
    private var focusRequest: AudioFocusRequest? = null

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    override fun onInit(status: Int) {
        ready = status == TextToSpeech.SUCCESS
        if (!ready) return
        tts.language = Locale.US
        tts.setAudioAttributes(attrs)
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                queue.finished()
                abandonFocus()
                speakNext()
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                queue.finished()
                abandonFocus()
                speakNext()
            }
        })
        applySettings(settings)
    }

    fun applySettings(next: DriveSettings) {
        settings = next
        if (!ready) return
        tts.setSpeechRate(next.speechRate.coerceIn(0.5f, 2.0f))
        val voiceName = next.voiceName
        if (!voiceName.isNullOrBlank()) {
            tts.voices?.firstOrNull { it.name == voiceName }?.let { tts.voice = it }
        }
    }

    fun voices(): List<Voice> {
        if (!ready) return emptyList()
        return tts.voices?.sortedBy { it.name }.orEmpty()
    }

    fun preview(text: String = "Left medium, then gravel") {
        speakNow(text, "preview")
    }

    fun enqueue(callouts: List<SpokenCallout>) {
        queue.enqueue(callouts)
        speakNext()
    }

    fun dropStale(remaining: (SpokenCallout) -> Double?) {
        queue.dropStale(remaining)
    }

    fun shutdown() {
        tts.stop()
        tts.shutdown()
        abandonFocus()
    }

    private fun speakNext() {
        if (!ready) return
        if (queue.peekSpeaking() != null) return
        val next = queue.poll() ?: return
        speakNow(next.text, next.id)
    }

    private fun speakNow(text: String, id: String) {
        requestFocus()
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, settings.speechVolume.coerceIn(0f, 1f))
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
    }

    private fun requestFocus() {
        val gain = if (settings.audioFocus == AudioFocusMode.DUCK) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        }
        val request = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
        focusRequest = request
        audioManager.requestAudioFocus(request)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
    }
}
