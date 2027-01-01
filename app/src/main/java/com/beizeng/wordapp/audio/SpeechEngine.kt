package com.beizeng.wordapp.audio

import android.content.Context
import com.beizeng.wordapp.model.AppSettings
import com.beizeng.wordapp.model.PronunciationEntry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.atomic.AtomicLong

enum class AudioOwner {
    NONE,
    STUDY,
    REVIEW,
    RADIO,
    PREVIEW,
}

data class SpeechEngineStatus(
    val neuralReady: Boolean = false,
    val neuralLoading: Boolean = true,
    val bluetoothConnected: Boolean = false,
    val errorMessage: String? = null,
    val activeEngineLabel: String = "正在加载离线 IPA 神经语音引擎...",
)

/**
 * 100% pure offline IPA neural speech engine with strict AudioOwner arbitration (P0-08, P0-09):
 * - ZERO system TextToSpeech silent fallback (strictly preserves pure direct-IPA offline redline!)
 * - Whenever foreground Study/Review/Preview claims audio, any active Walkman Radio is cleanly paused
 *   so radio UI/notification NEVER lies about playing while muted.
 * - Monotonic `speechGen` guarantees switching cards immediately cuts old audio and never skips new words.
 */
class SpeechEngine(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val piper = PiperNeuralEngine(appContext)
    val phonemizer = EnglishIpaPhonemizer(appContext)
    val player = BluetoothAudioPlayer(appContext)

    private val speechGen = AtomicLong(0L)
    private var currentSpeakJob: Job? = null
    private var prewarmJob: Job? = null
    private var currentSettings = AppSettings()

    @Volatile
    var currentOwner: AudioOwner = AudioOwner.NONE
        private set

    @Volatile
    private var radioPreemptListener: (() -> Unit)? = null

    private val _status = MutableStateFlow(SpeechEngineStatus())
    val status: StateFlow<SpeechEngineStatus> = _status.asStateFlow()

    init {
        player.setListeners(
            onFocusLost = {
                if (currentOwner == AudioOwner.RADIO) {
                    radioPreemptListener?.invoke()
                }
            },
            onBecomingNoisy = {
                if (currentOwner == AudioOwner.RADIO) {
                    radioPreemptListener?.invoke()
                }
            },
            onDeviceChanged = { refreshStatus() },
        )
        initOfflineEngine(forceRetry = false)
    }

    private fun initOfflineEngine(forceRetry: Boolean) {
        scope.launch {
            refreshStatus(neuralReady = piper.isAvailable, neuralLoading = true)
            val ok = piper.initialize(forceRetry = forceRetry)
            // Load 126k lexicon asynchronously after Piper is ready so first word speaks immediately
            if (ok) {
                launch(Dispatchers.IO) { phonemizer.ensureLoaded() }
            }
            refreshStatus(neuralReady = ok, neuralLoading = false)
        }
    }

    fun retryInitialize() {
        initOfflineEngine(forceRetry = true)
    }

    fun setRadioPreemptListener(listener: (() -> Unit)?) {
        radioPreemptListener = listener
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
        val err = if (!neuralLoading && !neuralReady) piper.lastError ?: "离线语音引擎初始化失败" else null
        val label = when {
            neuralLoading -> "正在初始化离线 IPA 神经语音引擎..."
            neuralReady -> "离线神经网络人声就绪（22kHz · 纯 IPA 直出）"
            else -> "离线语音初始化失败（点击重试）"
        }
        _status.value = SpeechEngineStatus(
            neuralReady = neuralReady,
            neuralLoading = neuralLoading,
            bluetoothConnected = bt,
            errorMessage = err,
            activeEngineLabel = label,
        )
    }

    fun playChime(type: String) {
        player.playChime(type, currentSettings.soundEffects)
    }

    private fun claimOwnership(owner: AudioOwner) {
        if (currentOwner == AudioOwner.RADIO && owner != AudioOwner.RADIO) {
            radioPreemptListener?.invoke()
        }
        currentOwner = owner
    }

    fun stopAll(owner: AudioOwner = AudioOwner.NONE) {
        if (owner != AudioOwner.RADIO && currentOwner == AudioOwner.RADIO && owner != AudioOwner.NONE) {
            radioPreemptListener?.invoke()
        }
        speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        currentSpeakJob = null
        prewarmJob?.cancel()
        prewarmJob = null
        player.stopPlayback()
        if (owner == AudioOwner.NONE || currentOwner == owner) {
            currentOwner = AudioOwner.NONE
        }
    }

    /**
     * Stop ONLY foreground study/preview playback without silently killing an active background Radio.
     */
    fun stopForegroundIfActive() {
        if (currentOwner != AudioOwner.RADIO) {
            stopAll(currentOwner)
        }
    }

    fun speakPronunciation(
        word: String,
        pron: PronunciationEntry? = null,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.STUDY,
    ) {
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        prewarmJob?.cancel()
        player.stopPlayback()

        currentSpeakJob = scope.launch {
            speakPronunciationInternal(word, pron, rateOverride = null, slow = slow, expectedGen = myGen)
        }
    }

    /**
     * P2 Micro-innovation: Long-press any multi-POS word pill to hear Noun -> 350ms -> Verb contrast!
     */
    fun speakHeteronymContrast(
        word: String,
        prons: List<PronunciationEntry>,
        owner: AudioOwner = AudioOwner.STUDY,
        onStepIndex: (Int?) -> Unit = {},
    ) {
        if (prons.isEmpty()) return
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        prewarmJob?.cancel()
        player.stopPlayback()

        currentSpeakJob = scope.launch {
            try {
                for (i in prons.indices) {
                    if (speechGen.get() != myGen) return@launch
                    onStepIndex(i)
                    val res = speakPronunciationInternal(word, prons[i], rateOverride = null, slow = false, expectedGen = myGen)
                    if (res !is PlaybackResult.Completed || speechGen.get() != myGen) return@launch
                    if (i + 1 < prons.size) delay(350L)
                }
            } finally {
                if (speechGen.get() == myGen) onStepIndex(null)
            }
        }
    }

    fun speakSentence(
        sentence: String,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.STUDY,
    ) {
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        currentSpeakJob?.cancel()
        prewarmJob?.cancel()
        player.stopPlayback()

        currentSpeakJob = scope.launch {
            speakSentenceInternal(sentence, rateOverride = null, slow = slow, expectedGen = myGen)
        }
    }

    fun prewarmSentence(sentence: String) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || !piper.isAvailable) return
        val capturedGen = speechGen.get()
        prewarmJob?.cancel()
        prewarmJob = scope.launch(Dispatchers.Default) {
            delay(220L)
            if (speechGen.get() != capturedGen) return@launch
            val ipa = phonemizer.sentenceToPiperIpa(trimmed, currentSettings.speechLang)
            if (ipa.isNotBlank() && speechGen.get() == capturedGen) {
                piper.synthesizePiperIpa(ipa, speed = currentSettings.speechRate.coerceIn(0.6f, 1.4f))
            }
        }
    }

    suspend fun speakPronunciationAndWait(
        word: String,
        pron: PronunciationEntry? = null,
        rateOverride: Float? = null,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.RADIO,
    ): PlaybackResult {
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        prewarmJob?.cancel()
        return speakPronunciationInternal(word, pron, rateOverride, slow, expectedGen = myGen)
    }

    suspend fun speakSentenceAndWait(
        sentence: String,
        rateOverride: Float? = null,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.RADIO,
    ): PlaybackResult {
        claimOwnership(owner)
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
    ): PlaybackResult {
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.72f).coerceIn(0.6f, 0.8f) else baseRate.coerceIn(0.6f, 1.4f)
        val rawIpa = pron?.displayIpa(settings.speechLang)?.takeIf { it.isNotBlank() }

        if (!piper.initialize()) {
            refreshStatus(neuralReady = false, neuralLoading = false)
            return PlaybackResult.Failed("offline_piper_unavailable")
        }
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        val piperIpa = if (rawIpa != null) {
            IpaToPiperMapper.normalizeToPiperIpa(rawIpa, settings.speechLang)
        } else {
            phonemizer.sentenceToPiperIpa(word, settings.speechLang)
        }
        if (piperIpa.isBlank()) return PlaybackResult.Failed("empty_ipa")

        val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
            ?: return PlaybackResult.Failed("synthesis_failed")
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        return player.playPcm(
            pcm = synth.pcm,
            sampleRate = synth.sampleRate,
            bluetoothKeepAlive = settings.bluetoothKeepAlive,
            bluetoothPreRollMs = settings.bluetoothPreRollMs,
        )
    }

    private suspend fun speakSentenceInternal(
        sentence: String,
        rateOverride: Float?,
        slow: Boolean,
        expectedGen: Long,
    ): PlaybackResult {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty()) return PlaybackResult.Failed("empty_sentence")
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted
        val settings = currentSettings
        val baseRate = rateOverride ?: settings.speechRate
        val effectiveRate = if (slow) (baseRate * 0.75f).coerceIn(0.6f, 0.85f) else baseRate.coerceIn(0.6f, 1.4f)

        if (!piper.initialize()) {
            refreshStatus(neuralReady = false, neuralLoading = false)
            return PlaybackResult.Failed("offline_piper_unavailable")
        }
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        val piperIpa = phonemizer.sentenceToPiperIpa(trimmed, settings.speechLang)
        if (piperIpa.isBlank()) return PlaybackResult.Failed("empty_ipa")

        val synth = piper.synthesizePiperIpa(piperIpa, speed = effectiveRate)
            ?: return PlaybackResult.Failed("synthesis_failed")
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        return player.playPcm(
            pcm = synth.pcm,
            sampleRate = synth.sampleRate,
            bluetoothKeepAlive = settings.bluetoothKeepAlive,
            bluetoothPreRollMs = settings.bluetoothPreRollMs,
        )
    }

    fun release() {
        stopAll()
        player.release()
        piper.close()
    }
}
