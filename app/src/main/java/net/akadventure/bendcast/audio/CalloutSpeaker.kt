package net.akadventure.bendcast.audio

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import net.akadventure.bendcast.core.audio.CalloutQueue
import net.akadventure.bendcast.core.model.AudioFocusMode
import net.akadventure.bendcast.core.model.DriveSettings
import net.akadventure.bendcast.core.model.SpokenCallout
import net.akadventure.bendcast.core.voice.VoiceCatalog
import net.akadventure.bendcast.core.voice.VoiceChoice
import net.akadventure.bendcast.core.voice.VoiceInfo
import java.util.Locale

data class EngineOption(
    val packageName: String,
    val label: String,
)

class CalloutSpeaker(private val context: Context) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val queue = CalloutQueue()
    private var tts: TextToSpeech? = null
    private var ready = false
    private var settings = DriveSettings()
    private var focusRequest: AudioFocusRequest? = null
    private var focusHeld = false
    private var activeUtterance: String? = null
    private val main = Handler(Looper.getMainLooper())
    private val focusWatchdog = Runnable { releaseStuckSpeech() }
    private var generation = 0
    private var activeEngine: String? = null
    private var fallbackUsed = false
    var onReady: (() -> Unit)? = null

    private val attrs: AudioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_ASSISTANCE_NAVIGATION_GUIDANCE)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    fun applySettings(next: DriveSettings) {
        settings = next
        val wanted = VoiceCatalog.preferredEngine(next.ttsEngine, googleInstalled())
        if (tts == null || activeEngine != wanted) {
            startEngine(wanted, allowFallback = next.ttsEngine.isNullOrBlank() || next.ttsEngine == VoiceCatalog.GOOGLE_ENGINE)
        } else if (ready) {
            applyVoice()
        }
    }

    fun resolvedSettings(): DriveSettings {
        if (!ready) return settings
        val engine = tts?.defaultEngine ?: activeEngine
        val voice = settings.voiceName?.takeIf { name -> voices().any { it.name == name } }
            ?: VoiceCatalog.defaultAmericanVoice(voiceInfos())?.name
        return settings.copy(
            ttsEngine = engine ?: settings.ttsEngine,
            voiceName = voice ?: settings.voiceName,
            speechPitch = settings.speechPitch,
        )
    }

    fun engines(): List<EngineOption> {
        val pm = context.packageManager
        val intent = Intent(TextToSpeech.Engine.INTENT_ACTION_TTS_SERVICE)
        val found = pm.queryIntentServices(intent, PackageManager.MATCH_ALL)
        val options = found.map { resolve ->
            val pkg = resolve.serviceInfo.packageName
            val label = resolve.loadLabel(pm)?.toString()?.ifBlank { null }
                ?: if (pkg == VoiceCatalog.GOOGLE_ENGINE) "Google text-to-speech" else pkg
            EngineOption(pkg, label)
        }.distinctBy { it.packageName }
        val google = options.filter { it.packageName == VoiceCatalog.GOOGLE_ENGINE }
        val rest = options.filterNot { it.packageName == VoiceCatalog.GOOGLE_ENGINE }.sortedBy { it.label.lowercase() }
        return google + rest
    }

    fun googleInstalled(): Boolean {
        return engines().any { it.packageName == VoiceCatalog.GOOGLE_ENGINE } ||
            runCatching {
                context.packageManager.getPackageInfo(VoiceCatalog.GOOGLE_ENGINE, 0)
                true
            }.getOrDefault(false)
    }

    fun voiceChoices(): List<VoiceChoice> = VoiceCatalog.installedChoices(voiceInfos())

    fun downloadableVoices(): List<VoiceChoice> = VoiceCatalog.downloadableAmerican(voiceInfos())

    fun currentVoiceLabel(): String {
        val match = voiceChoices().firstOrNull { VoiceCatalog.matchesChoice(it, settings.voiceName, settings.speechPitch) }
        return match?.label ?: settings.voiceName?.let { "Selected voice" } ?: "American English"
    }

    fun ttsSettingsIntent(): Intent {
        val settingsIntent = Intent("com.android.settings.TTS_SETTINGS")
        if (settingsIntent.resolveActivity(context.packageManager) != null) return settingsIntent
        return installVoiceDataIntent()
    }

    fun installVoiceDataIntent(): Intent {
        val intent = Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
        val engine = settings.ttsEngine ?: activeEngine
        if (!engine.isNullOrBlank()) intent.setPackage(engine)
        if (intent.resolveActivity(context.packageManager) != null) return intent
        return Intent(TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA)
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

    fun stopNow() {
        main.removeCallbacks(focusWatchdog)
        tts?.stop()
        queue.clear()
        activeUtterance = null
        abandonFocus()
    }

    fun shutdown() {
        stopNow()
        tts?.shutdown()
        tts = null
        ready = false
    }

    private fun startEngine(engine: String?, allowFallback: Boolean) {
        generation += 1
        val gen = generation
        ready = false
        fallbackUsed = !allowFallback
        activeEngine = engine
        tts?.stop()
        tts?.shutdown()
        tts = if (engine.isNullOrBlank()) {
            TextToSpeech(context.applicationContext, { status -> onEngineInit(gen, status, allowFallback) })
        } else {
            TextToSpeech(context.applicationContext, { status -> onEngineInit(gen, status, allowFallback) }, engine)
        }
    }

    private fun onEngineInit(gen: Int, status: Int, allowFallback: Boolean) {
        if (gen != generation) return
        if (status != TextToSpeech.SUCCESS) {
            if (allowFallback && !fallbackUsed) {
                fallbackUsed = true
                startEngine(null, allowFallback = false)
            }
            return
        }
        val engine = tts ?: return
        ready = true
        engine.language = Locale.US
        engine.setAudioAttributes(attrs)
        engine.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) = Unit
            override fun onDone(utteranceId: String?) {
                finishUtterance(utteranceId)
            }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) {
                finishUtterance(utteranceId)
            }
        })
        applyVoice()
        onReady?.invoke()
        speakNext()
    }

    private fun applyVoice() {
        val engine = tts ?: return
        if (!ready) return
        engine.setSpeechRate(settings.speechRate.coerceIn(0.5f, 2.0f))
        engine.setPitch(settings.speechPitch.coerceIn(0.5f, 2.0f))
        val chosen = settings.voiceName?.let { name -> engine.voices?.firstOrNull { it.name == name } }
            ?: VoiceCatalog.defaultAmericanVoice(voiceInfos())?.let { info -> engine.voices?.firstOrNull { it.name == info.name } }
        if (chosen != null) {
            engine.voice = chosen
            if (settings.voiceName.isNullOrBlank()) {
                settings = settings.copy(voiceName = chosen.name, ttsEngine = engine.defaultEngine ?: activeEngine)
            } else if (settings.ttsEngine.isNullOrBlank()) {
                settings = settings.copy(ttsEngine = engine.defaultEngine ?: activeEngine)
            }
        } else {
            engine.language = Locale.US
        }
    }

    private fun voices(): List<Voice> {
        if (!ready) return emptyList()
        return tts?.voices?.toList().orEmpty()
    }

    private fun voiceInfos(): List<VoiceInfo> {
        return voices().map { voice ->
            val features = voice.features.orEmpty()
            VoiceInfo(
                name = voice.name,
                language = voice.locale?.language.orEmpty(),
                country = voice.locale?.country.orEmpty(),
                notInstalled = features.contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED),
                networkRequired = voice.isNetworkConnectionRequired,
            )
        }
    }

    private fun speakNext() {
        if (!ready) return
        if (queue.peekSpeaking() != null) return
        val next = queue.poll() ?: return
        speakNow(next.text, next.id)
    }

    private fun speakNow(text: String, id: String) {
        val engine = tts ?: return
        if (!ready) return
        applyVoice()
        requestFocus()
        val params = Bundle()
        params.putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, settings.speechVolume.coerceIn(0f, 1f))
        activeUtterance = id
        val spoken = engine.speak(text, TextToSpeech.QUEUE_FLUSH, params, id)
        if (spoken == TextToSpeech.ERROR) {
            finishUtterance(id)
            return
        }
        main.removeCallbacks(focusWatchdog)
        main.postDelayed(focusWatchdog, 12_000)
    }

    private fun requestFocus() {
        abandonFocus()
        val gain = if (settings.audioFocus == AudioFocusMode.DUCK) {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
        } else {
            AudioManager.AUDIOFOCUS_GAIN_TRANSIENT
        }
        val request = AudioFocusRequest.Builder(gain)
            .setAudioAttributes(attrs)
            .setAcceptsDelayedFocusGain(false)
            .setWillPauseWhenDucked(false)
            .setOnAudioFocusChangeListener({ change -> onFocusChange(change) }, main)
            .build()
        focusRequest = request
        val result = audioManager.requestAudioFocus(request)
        focusHeld = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        // If Maps or another app refuses focus, still speak the callout and do not hold music paused.
    }

    private fun onFocusChange(change: Int) {
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            -> {
                // Maps or music may take focus. Keep the callout playing and release focus when it ends.
                focusHeld = false
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> Unit
            AudioManager.AUDIOFOCUS_GAIN -> {
                if (queue.peekSpeaking() == null) abandonFocus()
            }
        }
    }

    private fun finishUtterance(utteranceId: String?) {
        if (utteranceId != null && activeUtterance != null && utteranceId != activeUtterance) return
        if (activeUtterance == null && queue.peekSpeaking() == null) {
            abandonFocus()
            return
        }
        activeUtterance = null
        main.removeCallbacks(focusWatchdog)
        queue.finished()
        abandonFocus()
        speakNext()
    }

    private fun releaseStuckSpeech() {
        if (queue.peekSpeaking() == null) {
            abandonFocus()
            return
        }
        tts?.stop()
        finishUtterance(activeUtterance)
    }

    private fun abandonFocus() {
        focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        focusRequest = null
        focusHeld = false
    }
}
