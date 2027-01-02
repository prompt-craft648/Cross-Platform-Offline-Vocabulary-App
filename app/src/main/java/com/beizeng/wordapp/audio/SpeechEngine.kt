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

enum class RadioPreemptReason {
    FOREGROUND,
    FOCUS_LOST,
    BECOMING_NOISY,
}

data class SpeechEngineStatus(
    val neuralReady: Boolean = false,
    val neuralLoading: Boolean = true,
    val bluetoothConnected: Boolean = false,
    val errorMessage: String? = null,
    val activeEngineLabel: String = "正在加载离线 IPA 神经语音引擎...",
)

/**
 * 100% pure offline IPA neural speech engine with strict synchronized AudioOwner arbitration (P0-01):
 * - ZERO system TextToSpeech silent fallback (strictly preserves pure direct-IPA offline redline!)
 * - Ownership transitions happen atomically BEFORE invoking `radioPreemptListener`, and `stopAll(owner)`
 *   strictly ignores stale owners so Radio's async `pausePlayback()` can NEVER kill foreground speech.
 * - Monotonic `speechGen` and dedicated `contrastGen` guarantee switching cards immediately cuts old audio
 *   and interrupted heteronym contrast pills always clear their highlight.
 */
class SpeechEngine(context: Context) {

    private val appContext = context.applicationContext
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    val piper = PiperNeuralEngine(appContext)
    val phonemizer = EnglishIpaPhonemizer(appContext)
    val player = BluetoothAudioPlayer(appContext)

    private val ownerLock = Any()
    private val speechGen = AtomicLong(0L)
    private val contrastGen = AtomicLong(0L)
    private var currentSpeakJob: Job? = null
    private var prewarmJob: Job? = null

    @Volatile
    private var currentSettings = AppSettings()

    @Volatile
    var currentOwner: AudioOwner = AudioOwner.NONE
        private set

    @Volatile
    private var radioPreemptListener: ((RadioPreemptReason) -> Unit)? = null

    private val _status = MutableStateFlow(SpeechEngineStatus())
    val status: StateFlow<SpeechEngineStatus> = _status.asStateFlow()

    init {
        player.setListeners(
            onFocusLost = {
                val listener = synchronized(ownerLock) {
                    if (currentOwner == AudioOwner.RADIO || currentOwner == AudioOwner.NONE) {
                        radioPreemptListener
                    } else null
                }
                listener?.invoke(RadioPreemptReason.FOCUS_LOST)
            },
            onBecomingNoisy = {
                val listener = synchronized(ownerLock) {
                    if (currentOwner == AudioOwner.RADIO || currentOwner == AudioOwner.NONE) {
                        radioPreemptListener
                    } else null
                }
                listener?.invoke(RadioPreemptReason.BECOMING_NOISY)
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
        radioPreemptListener = listener?.let { cb -> { _ -> cb() } }
    }

    fun setRadioPreemptListenerWithReason(listener: ((RadioPreemptReason) -> Unit)?) {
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

    private fun claimOwnership(newOwner: AudioOwner) {
        val preemptListener: ((RadioPreemptReason) -> Unit)? = synchronized(ownerLock) {
            val wasRadio = currentOwner == AudioOwner.RADIO && newOwner != AudioOwner.RADIO
            // P0-01: Update currentOwner BEFORE notifying radioPreemptListener!
            currentOwner = newOwner
            if (wasRadio) radioPreemptListener else null
        }
        if (preemptListener != null) {
            // Abandon Radio's continuous AUDIOFOCUS_GAIN synchronously before foreground speech
            // requests TRANSIENT_MAY_DUCK so AudioManager never self-preempts our own app.
            player.abandonRadioFocus()
            preemptListener.invoke(RadioPreemptReason.FOREGROUND)
        }
    }

    fun stopAll(owner: AudioOwner = AudioOwner.NONE) {
        val jobsToCancel = synchronized(ownerLock) {
            // P0-01: Stale/non-matching owner MUST return immediately without touching active playback!
            if (owner != AudioOwner.NONE && currentOwner != owner) {
                return
            }
            currentOwner = AudioOwner.NONE
            val speak = currentSpeakJob
            val prewarm = prewarmJob
            currentSpeakJob = null
            prewarmJob = null
            speak to prewarm
        }
        speechGen.incrementAndGet()
        jobsToCancel.first?.cancel()
        jobsToCancel.second?.cancel()
        player.stopPlayback()
    }

    /**
     * Stop ONLY foreground study/review/preview playback without touching an active background Radio.
     */
    fun stopForegroundIfActive() {
        val ownerToStop = synchronized(ownerLock) {
            val cur = currentOwner
            if (cur == AudioOwner.NONE || cur == AudioOwner.RADIO) return else cur
        }
        stopAll(ownerToStop)
    }

    fun speakPronunciation(
        word: String,
        pron: PronunciationEntry? = null,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.STUDY,
    ) {
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        val prevJobs = synchronized(ownerLock) {
            val prev = currentSpeakJob to prewarmJob
            prewarmJob = null
            prev
        }
        prevJobs.first?.cancel()
        prevJobs.second?.cancel()
        player.stopPlayback()

        val job = scope.launch {
            speakPronunciationInternal(
                word = word,
                pron = pron,
                rateOverride = null,
                slow = slow,
                expectedGen = myGen,
                isRadioPlayback = owner == AudioOwner.RADIO,
            )
        }
        synchronized(ownerLock) {
            if (speechGen.get() == myGen) {
                currentSpeakJob = job
            } else {
                job.cancel()
            }
        }
    }

    /**
     * P2 Micro-innovation: Long-press any multi-POS word pill to hear Noun -> 350ms -> Verb contrast!
     * Uses dedicated `contrastGen` so any interruption cleanly clears the active pill highlight.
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
        val myContrastGen = contrastGen.incrementAndGet()
        val prevJobs = synchronized(ownerLock) {
            val prev = currentSpeakJob to prewarmJob
            prewarmJob = null
            prev
        }
        prevJobs.first?.cancel()
        prevJobs.second?.cancel()
        player.stopPlayback()

        val job = scope.launch {
            try {
                for (i in prons.indices) {
                    if (speechGen.get() != myGen) return@launch
                    onStepIndex(i)
                    val res = speakPronunciationInternal(
                        word = word,
                        pron = prons[i],
                        rateOverride = null,
                        slow = false,
                        expectedGen = myGen,
                        isRadioPlayback = owner == AudioOwner.RADIO,
                    )
                    if (res !is PlaybackResult.Completed || speechGen.get() != myGen) return@launch
                    if (i + 1 < prons.size) delay(350L)
                }
            } finally {
                if (contrastGen.get() == myContrastGen) {
                    onStepIndex(null)
                }
            }
        }
        synchronized(ownerLock) {
            if (speechGen.get() == myGen) {
                currentSpeakJob = job
            } else {
                job.cancel()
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
        val prevJobs = synchronized(ownerLock) {
            val prev = currentSpeakJob to prewarmJob
            prewarmJob = null
            prev
        }
        prevJobs.first?.cancel()
        prevJobs.second?.cancel()
        player.stopPlayback()

        val job = scope.launch {
            speakSentenceInternal(
                sentence = sentence,
                rateOverride = null,
                slow = slow,
                expectedGen = myGen,
                isRadioPlayback = owner == AudioOwner.RADIO,
            )
        }
        synchronized(ownerLock) {
            if (speechGen.get() == myGen) {
                currentSpeakJob = job
            } else {
                job.cancel()
            }
        }
    }

    fun prewarmSentence(sentence: String) {
        val trimmed = sentence.trim()
        if (trimmed.isEmpty() || !piper.isAvailable || currentOwner == AudioOwner.RADIO) return
        val capturedGen = speechGen.get()
        val prevPrewarm = synchronized(ownerLock) {
            val old = prewarmJob
            val job = scope.launch(Dispatchers.Default) {
                delay(220L)
                if (speechGen.get() != capturedGen || currentOwner == AudioOwner.RADIO) return@launch
                val settings = currentSettings
                val ipa = phonemizer.sentenceToPiperIpa(trimmed, settings.speechLang)
                if (ipa.isNotBlank() && speechGen.get() == capturedGen && currentOwner != AudioOwner.RADIO) {
                    piper.synthesizePiperIpa(ipa, speed = settings.speechRate.coerceIn(0.6f, 1.4f))
                }
            }
            prewarmJob = job
            old
        }
        prevPrewarm?.cancel()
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
        val prevJobs = synchronized(ownerLock) {
            val prev = currentSpeakJob to prewarmJob
            currentSpeakJob = null
            prewarmJob = null
            prev
        }
        prevJobs.first?.cancel()
        prevJobs.second?.cancel()
        return speakPronunciationInternal(
            word = word,
            pron = pron,
            rateOverride = rateOverride,
            slow = slow,
            expectedGen = myGen,
            isRadioPlayback = owner == AudioOwner.RADIO,
        )
    }

    suspend fun speakSentenceAndWait(
        sentence: String,
        rateOverride: Float? = null,
        slow: Boolean = false,
        owner: AudioOwner = AudioOwner.RADIO,
    ): PlaybackResult {
        claimOwnership(owner)
        val myGen = speechGen.incrementAndGet()
        val prevJobs = synchronized(ownerLock) {
            val prev = currentSpeakJob to prewarmJob
            currentSpeakJob = null
            prewarmJob = null
            prev
        }
        prevJobs.first?.cancel()
        prevJobs.second?.cancel()
        return speakSentenceInternal(
            sentence = sentence,
            rateOverride = rateOverride,
            slow = slow,
            expectedGen = myGen,
            isRadioPlayback = owner == AudioOwner.RADIO,
        )
    }

    private suspend fun speakPronunciationInternal(
        word: String,
        pron: PronunciationEntry?,
        rateOverride: Float?,
        slow: Boolean,
        expectedGen: Long,
        isRadioPlayback: Boolean,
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

        var synth: SynthesizedAudio? = null
        if (rawIpa != null) {
            val customPiperIpa = IpaToPiperMapper.normalizeToPiperIpa(rawIpa, settings.speechLang)
            if (customPiperIpa.isNotBlank()) {
                synth = piper.synthesizePiperIpa(customPiperIpa, speed = effectiveRate)
            }
        }
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        // Fall back to word-level phonemizer if custom IPA was empty or failed synthesis
        if (synth == null && word.isNotBlank()) {
            val fallbackIpa = phonemizer.sentenceToPiperIpa(word, settings.speechLang)
            if (fallbackIpa.isNotBlank()) {
                if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted
                synth = piper.synthesizePiperIpa(fallbackIpa, speed = effectiveRate)
            }
        }
        if (synth == null) return PlaybackResult.Failed("synthesis_failed")
        if (speechGen.get() != expectedGen) return PlaybackResult.Interrupted

        return player.playPcm(
            pcm = synth.pcm,
            sampleRate = synth.sampleRate,
            bluetoothKeepAlive = settings.bluetoothKeepAlive,
            bluetoothPreRollMs = settings.bluetoothPreRollMs,
            isRadioPlayback = isRadioPlayback,
        )
    }

    private suspend fun speakSentenceInternal(
        sentence: String,
        rateOverride: Float?,
        slow: Boolean,
        expectedGen: Long,
        isRadioPlayback: Boolean,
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
            isRadioPlayback = isRadioPlayback,
        )
    }

    fun release() {
        stopAll()
        scope.cancel()
        player.release()
        piper.close()
    }
}
