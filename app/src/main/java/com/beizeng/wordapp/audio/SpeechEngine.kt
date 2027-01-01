package com.beizeng.wordapp.audio

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.beizeng.wordapp.model.AppSettings
import com.beizeng.wordapp.model.PronunciationEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.UUID
import kotlin.coroutines.resume

data class SpeechEngineStatus(
    val neuralReady: Boolean = false,
    val neuralLoading: Boolean = true,
    val systemTtsReady: Boolean = false,
    val bluetoothConnected: Boolean = false,
    val activeEngineLabel: String = "正在加载离线神经语音引擎...",
)

/**
 * Root-level unified offline speech facade:
 * 1. Primary: Piper VITS Neural ONNX engine accepting DIRECT IPA phonemes
 *    (Zero "a", Zero "to", exact noun vs verb stress on EVERY heteronym, 22kHz human voice!)
 * 2. Fallback / Optional: Native Android TextToSpeech (for UK accent or if user disables neural mode)
 * 3. Bluetooth protection: Native AudioTrack keep-alive & cold-wakeup PCM pre-roll
 */
class SpeechEngine(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val piper = PiperNeuralEngine(appContext)
    val phonemizer = EnglishIpaPhonemizer(appContext)
    val player = BluetoothAudioPlayer(appContext)

    private var androidTts: TextToSpeech? = null
    @Volatile
    private var androidTtsReady = false

    private var currentSpeakJob: Job? = null
    private var currentSettings = AppSettings()

    private val _status = MutableStateFlow(SpeechEngineStatus())
    val status: StateFlow<SpeechEngineStatus> = _status.asStateFlow()

    init {
        initAndroidTts()
        scope.launch {
            val ok = piper.initialize()
            phonemizer.ensureLoaded()
            refreshStatus(neuralReady = ok, neuralLoading = false)
        }
    }

    private fun initAndroidTts() {
        androidTts = TextToSpeech(appContext) { code ->
            androidTtsReady = (code == TextToSpeech.SUCCESS)
            if (androidTtsReady) {
                androidTts?.language = Locale.US
            }
            refreshStatus()
        }
    }

    fun updateSettings(settings: AppSettings) {
        currentSettings = settings
        if (!settings.bluetoothKeepAlive) {
            player.stopKeepAlive()
        }
        refreshStatus()
    }

    fun warmUpBluetooth() {
        if (currentSettings.bluetoothKeepAlive && player.isBluetoothOutputConnected()) {
            player.ensureKeepAlive(true)
        }
    }

    fun refreshStatus(
        neuralReady: Boolean = piper.isAvailable,
        neuralLoading: Boolean = !piper.initAttempted,
    ) {
        val bt = player.isBluetoothOutputConnected()
        val useNeural = currentSettings.useNeuralVoice && neuralReady
        val label = when {
            neuralLoading -> "正在初始化离线 IPA 神经语音引擎..."
            useNeural -> "离线神经网络人声就绪（22kHz · IPA 直出，无 to/a）"
            androidTtsReady -> "Android 系统离线语音就绪"
            else -> "语音引擎初始化中..."
        }
        _status.value = SpeechEngineStatus(
            neuralReady = neuralReady,
            neuralLoading = neuralLoading,
            systemTtsReady = androidTtsReady,
            bluetoothConnected = bt,
            activeEngineLabel = label,
        )
    }

    fun playChime(type: String) {
        player.playChime(type, currentSettings.soundEffects)
    }

    fun stopAll() {
        currentSpeakJob?.cancel()
        currentSpeakJob = null
        player.stopPlayback()
        runCatching { androidTts?.stop() }
    }

    /**
     * Fire-and-forget pronunciation playback for flashcards and word lists.
     * Feeds the exact IPA directly into Piper Neural VITS — zero "to" or "a"!
     */
    fun speakPronunciation(
        word: String,
        pron: PronunciationEntry? = null,
        slow: Boolean = false,
    ) {
        currentSpeakJob?.cancel()
        currentSpeakJob = scope.launch {
            speakPronunciationAndWait(word, pron, slow = slow)
        }
    }

    fun speakSentence(sentence: String, slow: Boolean = false) {
        currentSpeakJob?.cancel()
        currentSpeakJob = scope.launch {
            speakSentenceAndWait(sentence, slow = slow)
        }
    }

    /**
     * Background pre-synthesis so tapping an example speaker button plays instantly (0ms wait).
     */
    fun prewarmSentence(sentence: String) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || !currentSettings.useNeuralVoice) return
        scope.launch(Dispatchers.Default) {
            if (piper.initialize()) {
                val ipa = phonemizer.sentenceToPiperIpa(trimmed)
                if (ipa.isNotBlank()) {
                    piper.synthesizePiperIpa(ipa, speed = currentSettings.speechRate.coerceIn(0.6f, 1.4f))
                }
            }
        }
    }

    suspend fun speakPronunciationAndWait(
        word: String,
        pron: PronunciationEntry? = null,
        rateOverride: Float? = null,
        slow: Boolean = false,
    ) {
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.72f).coerceIn(0.6f, 0.8f) else baseRate.coerceIn(0.6f, 1.4f)

        val rawIpa = pron?.displayIpa(settings.speechLang)?.takeIf { it.isNotBlank() }

        if (settings.useNeuralVoice && piper.initialize()) {
            val piperIpa = if (rawIpa != null) {
                IpaToPiperMapper.normalizeToPiperIpa(rawIpa)
            } else {
                phonemizer.sentenceToPiperIpa(word)
            }
            if (piperIpa.isNotBlank()) {
                val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
                if (synth != null) {
                    player.playPcm(
                        pcm = synth.pcm,
                        sampleRate = synth.sampleRate,
                        bluetoothKeepAlive = settings.bluetoothKeepAlive,
                        bluetoothPreRollMs = settings.bluetoothPreRollMs,
                    )
                    return
                }
            }
        }

        // Fallback to native Android TextToSpeech
        speakWithAndroidTtsAndWait(word, settings.speechLang, effectiveRate)
    }

    suspend fun speakSentenceAndWait(
        sentence: String,
        rateOverride: Float? = null,
        slow: Boolean = false,
    ) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty()) return
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.75f).coerceIn(0.6f, 0.85f) else baseRate.coerceIn(0.6f, 1.4f)

        if (settings.useNeuralVoice && piper.initialize()) {
            val piperIpa = phonemizer.sentenceToPiperIpa(trimmed)
            if (piperIpa.isNotBlank()) {
                val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
                if (synth != null) {
                    player.playPcm(
                        pcm = synth.pcm,
                        sampleRate = synth.sampleRate,
                        bluetoothKeepAlive = settings.bluetoothKeepAlive,
                        bluetoothPreRollMs = settings.bluetoothPreRollMs,
                    )
                    return
                }
            }
        }

        speakWithAndroidTtsAndWait(trimmed, settings.speechLang, effectiveRate)
    }

    private suspend fun speakWithAndroidTtsAndWait(
        text: String,
        lang: String,
        rate: Float,
    ) {
        val tts = androidTts ?: return
        if (!androidTtsReady) return

        if (currentSettings.bluetoothKeepAlive && player.isBluetoothOutputConnected()) {
            val wasWarm = player.isKeepAliveWarm()
            player.ensureKeepAlive(true)
            if (!wasWarm && currentSettings.bluetoothPreRollMs > 0) {
                delay(currentSettings.bluetoothPreRollMs.toLong())
            }
        }

        suspendCancellableCoroutine<Unit> { cont ->
            val uttId = "utt-${UUID.randomUUID()}"
            tts.language = if (lang == "en-GB") Locale.UK else Locale.US
            tts.setSpeechRate(rate)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == uttId && cont.isActive) cont.resume(Unit)
                }
                @Deprecated("Deprecated in Android API")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == uttId && cont.isActive) cont.resume(Unit)
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId == uttId && cont.isActive) cont.resume(Unit)
                }
            })
            cont.invokeOnCancellation { runCatching { tts.stop() } }
            val params = Bundle()
            tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, uttId)
        }
    }

    fun release() {
        stopAll()
        player.stopKeepAlive()
        piper.close()
        runCatching { androidTts?.shutdown() }
    }
}
