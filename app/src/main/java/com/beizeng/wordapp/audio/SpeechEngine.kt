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
import java.util.concurrent.atomic.AtomicLong
import kotlin.coroutines.resume

data class SpeechEngineStatus(
    val neuralReady: Boolean = false,
    val neuralLoading: Boolean = true,
    val systemTtsReady: Boolean = false,
    val bluetoothConnected: Boolean = false,
    val activeEngineLabel: String = "正在加载离线神经语音引擎...",
)

/**
 * Root-level unified offline speech facade with strict monotonic generation tokens:
 * - Switching to a new word immediately cuts off old AudioTrack & cancels stale prewarm/synthesis
 * - Stale synthesis can NEVER play over or swallow a newly selected word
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

    private val speechGen = AtomicLong(0L)
    private var currentSpeakJob: Job? = null
    private var prewarmJob: Job? = null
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

    /**
     * Synchronously invalidates and stops ALL active speech & background prewarm.
     */
    fun stopAll() {
        speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        currentSpeakJob = null
        prewarmJob?.cancel()
        prewarmJob = null
        player.stopPlayback()
        runCatching { androidTts?.stop() }
    }

    /**
     * Fire-and-forget pronunciation playback for flashcards and word lists.
     * Immediately interrupts any previous speech so rapid switching never bleeds or skips.
     */
    fun speakPronunciation(
        word: String,
        pron: PronunciationEntry? = null,
        slow: Boolean = false,
    ) {
        val myGen = speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        prewarmJob?.cancel()
        player.stopPlayback()
        runCatching { androidTts?.stop() }

        currentSpeakJob = scope.launch {
            speakPronunciationInternal(
                word = word,
                pron = pron,
                rateOverride = null,
                slow = slow,
                expectedGen = myGen,
            )
        }
    }

    fun speakSentence(sentence: String, slow: Boolean = false) {
        val myGen = speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        prewarmJob?.cancel()
        player.stopPlayback()
        runCatching { androidTts?.stop() }

        currentSpeakJob = scope.launch {
            speakSentenceInternal(
                sentence = sentence,
                rateOverride = null,
                slow = slow,
                expectedGen = myGen,
            )
        }
    }

    /**
     * Background pre-synthesis so tapping an example speaker button plays instantly (0ms wait).
     * Automatically yields/cancels whenever user starts speaking or switches cards.
     */
    fun prewarmSentence(sentence: String) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || !currentSettings.useNeuralVoice) return
        val capturedGen = speechGen.get()
        prewarmJob?.cancel()
        prewarmJob = scope.launch(Dispatchers.Default) {
            delay(180L) // Let any active word audio start cleanly first
            if (speechGen.get() != capturedGen) return@launch
            if (piper.initialize() && speechGen.get() == capturedGen) {
                val ipa = phonemizer.sentenceToPiperIpa(trimmed)
                if (ipa.isNotBlank() && speechGen.get() == capturedGen) {
                    piper.synthesizePiperIpa(ipa, speed = currentSettings.speechRate.coerceIn(0.6f, 1.4f))
                }
            }
        }
    }

    /**
     * Suspending pronunciation playback for Walkman Radio.
     * Returns `true` ONLY if playback completed naturally without being stopped/interrupted.
     */
    suspend fun speakPronunciationAndWait(
        word: String,
        pron: PronunciationEntry? = null,
        rateOverride: Float? = null,
        slow: Boolean = false,
    ): Boolean {
        val myGen = speechGen.incrementAndGet()
        prewarmJob?.cancel()
        return speakPronunciationInternal(word, pron, rateOverride, slow, expectedGen = myGen)
    }

    suspend fun speakSentenceAndWait(
        sentence: String,
        rateOverride: Float? = null,
        slow: Boolean = false,
    ): Boolean {
        val myGen = speechGen.incrementAndGet()
        prewarmJob?.cancel()
        return speakSentenceInternal(sentence, rateOverride, slow, expectedGen = myGen)
    }

    private suspend fun speakPronunciationInternal(
        word: String,
        pron: PronunciationEntry?,
        rateOverride: Float?,
        slow: Boolean,
        expectedGen: Long,
    ): Boolean {
        if (speechGen.get() != expectedGen) return false
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.72f).coerceIn(0.6f, 0.8f) else baseRate.coerceIn(0.6f, 1.4f)
        val rawIpa = pron?.displayIpa(settings.speechLang)?.takeIf { it.isNotBlank() }

        if (settings.useNeuralVoice && piper.initialize()) {
            if (speechGen.get() != expectedGen) return false
            val piperIpa = if (rawIpa != null) {
                IpaToPiperMapper.normalizeToPiperIpa(rawIpa)
            } else {
                phonemizer.sentenceToPiperIpa(word)
            }
            if (piperIpa.isNotBlank()) {
                val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
                if (synth != null) {
                    if (speechGen.get() != expectedGen) return false
                    return player.playPcm(
                        pcm = synth.pcm,
                        sampleRate = synth.sampleRate,
                        bluetoothKeepAlive = settings.bluetoothKeepAlive,
                        bluetoothPreRollMs = settings.bluetoothPreRollMs,
                    )
                }
            }
        }

        if (speechGen.get() != expectedGen) return false
        return speakWithAndroidTtsAndWait(word, settings.speechLang, effectiveRate, expectedGen)
    }

    private suspend fun speakSentenceInternal(
        sentence: String,
        rateOverride: Float?,
        slow: Boolean,
        expectedGen: Long,
    ): Boolean {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || speechGen.get() != expectedGen) return false
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.75f).coerceIn(0.6f, 0.85f) else baseRate.coerceIn(0.6f, 1.4f)

        if (settings.useNeuralVoice && piper.initialize()) {
            if (speechGen.get() != expectedGen) return false
            val piperIpa = phonemizer.sentenceToPiperIpa(trimmed)
            if (piperIpa.isNotBlank()) {
                val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
                if (synth != null) {
                    if (speechGen.get() != expectedGen) return false
                    return player.playPcm(
                        pcm = synth.pcm,
                        sampleRate = synth.sampleRate,
                        bluetoothKeepAlive = settings.bluetoothKeepAlive,
                        bluetoothPreRollMs = settings.bluetoothPreRollMs,
                    )
                }
            }
        }

        if (speechGen.get() != expectedGen) return false
        return speakWithAndroidTtsAndWait(trimmed, settings.speechLang, effectiveRate, expectedGen)
    }

    private suspend fun speakWithAndroidTtsAndWait(
        text: String,
        lang: String,
        rate: Float,
        expectedGen: Long,
    ): Boolean {
        val tts = androidTts ?: return false
        if (!androidTtsReady || speechGen.get() != expectedGen) return false

        if (currentSettings.bluetoothKeepAlive && player.isBluetoothOutputConnected()) {
            val wasWarm = player.isKeepAliveWarm()
            player.ensureKeepAlive(true)
            if (!wasWarm && currentSettings.bluetoothPreRollMs > 0) {
                delay(currentSettings.bluetoothPreRollMs.toLong())
            }
        }
        if (speechGen.get() != expectedGen) return false

        return suspendCancellableCoroutine { cont ->
            val uttId = "utt-${UUID.randomUUID()}"
            tts.language = if (lang == "en-GB") Locale.UK else Locale.US
            tts.setSpeechRate(rate)
            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) {}
                override fun onDone(utteranceId: String?) {
                    if (utteranceId == uttId && cont.isActive) {
                        cont.resume(speechGen.get() == expectedGen)
                    }
                }
                @Deprecated("Deprecated in Android API")
                override fun onError(utteranceId: String?) {
                    if (utteranceId == uttId && cont.isActive) cont.resume(false)
                }
                override fun onError(utteranceId: String?, errorCode: Int) {
                    if (utteranceId == uttId && cont.isActive) cont.resume(false)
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
