package com.beizeng.wordapp.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

@Serializable
private data class PiperAudioConfig(
    val sample_rate: Int = 22050,
)

@Serializable
private data class PiperInferenceConfig(
    val noise_scale: Float = 0.667f,
    val length_scale: Float = 1.0f,
    val noise_w: Float = 0.8f,
)

@Serializable
private data class PiperVoiceConfig(
    val audio: PiperAudioConfig = PiperAudioConfig(),
    val inference: PiperInferenceConfig = PiperInferenceConfig(),
    val phoneme_id_map: Map<String, List<Int>> = emptyMap(),
)

data class SynthesizedAudio(
    val pcm: ShortArray,
    val sampleRate: Int,
)

/**
 * 100% offline Piper VITS neural speech synthesizer running on Microsoft ONNX Runtime Android.
 * Takes direct IPA phonemes (no "a" or "to" workarounds needed!) and outputs 22,050 Hz studio PCM.
 */
class PiperNeuralEngine(private val context: Context) {

    companion object {
        private const val ASSET_MODEL = "tts/en_US-lessac-medium.onnx"
        private const val ASSET_CONFIG = "tts/en_US-lessac-medium.onnx.json"
        private const val LOCAL_MODEL_NAME = "en_US-lessac-medium.onnx"
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val initMutex = Mutex()
    private val inferMutex = Mutex()

    private var env: OrtEnvironment? = null
    private var session: OrtSession? = null
    private var voiceConfig: PiperVoiceConfig? = null

    @Volatile
    var isAvailable: Boolean = false
        private set

    @Volatile
    var initAttempted: Boolean = false
        private set

    private val pcmCache = object : LruCache<String, SynthesizedAudio>(80) {}

    suspend fun initialize(): Boolean {
        if (initAttempted) return isAvailable
        return initMutex.withLock {
            if (initAttempted) return@withLock isAvailable
            val ok = withContext(Dispatchers.IO) { loadModelInternal() }
            isAvailable = ok
            initAttempted = true
            ok
        }
    }

    private fun loadModelInternal(): Boolean {
        return try {
            val assetList = context.assets.list("tts")?.toSet().orEmpty()
            if (LOCAL_MODEL_NAME !in assetList || "$LOCAL_MODEL_NAME.json" !in assetList) {
                return false
            }

            val configRaw = context.assets.open(ASSET_CONFIG).bufferedReader(Charsets.UTF_8).use { it.readText() }
            val cfg = json.decodeFromString<PiperVoiceConfig>(configRaw)
            if (cfg.phoneme_id_map.isEmpty()) return false

            val ttsDir = File(context.filesDir, "tts").apply { mkdirs() }
            val localModel = File(ttsDir, LOCAL_MODEL_NAME)

            // Copy ONNX file once to filesDir so ONNX Runtime can mmap it without RAM spikes
            val expectedSize = runCatching {
                context.assets.openFd(ASSET_MODEL).use { it.length }
            }.getOrDefault(-1L)

            if (!localModel.exists() || (expectedSize > 0 && localModel.length() != expectedSize)) {
                val tmp = File(ttsDir, "$LOCAL_MODEL_NAME.tmp")
                context.assets.open(ASSET_MODEL).use { input ->
                    tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
                }
                if (localModel.exists()) localModel.delete()
                tmp.renameTo(localModel)
            }

            val ortEnv = OrtEnvironment.getEnvironment()
            val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)
            val opts = OrtSession.SessionOptions().apply {
                setIntraOpNumThreads(threads)
                setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
            }
            val ortSession = ortEnv.createSession(localModel.absolutePath, opts)

            env = ortEnv
            session = ortSession
            voiceConfig = cfg
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Synthesize a Piper-normalized IPA string directly into 16-bit PCM audio.
     */
    suspend fun synthesizePiperIpa(piperIpa: String, speed: Float = 0.95f): SynthesizedAudio? {
        if (piperIpa.isBlank()) return null
        if (!initialize()) return null

        val clampedSpeed = speed.coerceIn(0.6f, 1.4f)
        val cacheKey = "$piperIpa@${"%.2f".format(clampedSpeed)}"
        pcmCache.get(cacheKey)?.let { return it }

        return inferMutex.withLock {
            pcmCache.get(cacheKey)?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                runInference(piperIpa, clampedSpeed)?.also { pcmCache.put(cacheKey, it) }
            }
        }
    }

    private fun runInference(piperIpa: String, speed: Float): SynthesizedAudio? {
        val ortEnv = env ?: return null
        val ortSession = session ?: return null
        val cfg = voiceConfig ?: return null

        val tokenIds = IpaToPiperMapper.toTokenIds(piperIpa, cfg.phoneme_id_map)
        if (tokenIds.size <= 3) return null

        val isSentence = piperIpa.contains(' ')
        val lengthScale = cfg.inference.length_scale / speed
        val noiseW = if (isSentence) min(cfg.inference.noise_w, 0.65f) else cfg.inference.noise_w
        val scalesArr = floatArrayOf(cfg.inference.noise_scale, lengthScale, noiseW)
        val t0 = System.currentTimeMillis()

        var inputTensor: OnnxTensor? = null
        var lenTensor: OnnxTensor? = null
        var scalesTensor: OnnxTensor? = null
        var result: OrtSession.Result? = null

        return try {
            inputTensor = OnnxTensor.createTensor(
                ortEnv,
                LongBuffer.wrap(tokenIds),
                longArrayOf(1L, tokenIds.size.toLong())
            )
            lenTensor = OnnxTensor.createTensor(
                ortEnv,
                LongBuffer.wrap(longArrayOf(tokenIds.size.toLong())),
                longArrayOf(1L)
            )
            scalesTensor = OnnxTensor.createTensor(
                ortEnv,
                FloatBuffer.wrap(scalesArr),
                longArrayOf(3L)
            )

            val inputs = mapOf(
                "input" to inputTensor,
                "input_lengths" to lenTensor,
                "scales" to scalesTensor,
            )
            result = ortSession.run(inputs)
            val outTensor = result[0] as? OnnxTensor ?: return null
            val fb = outTensor.floatBuffer
            val floats = FloatArray(fb.remaining())
            fb.get(floats)
            if (floats.isEmpty()) return null

            val pcm = floatToCleanPcm16(floats, cfg.audio.sample_rate)
            val synthMs = System.currentTimeMillis() - t0
            val durMs = (pcm.size * 1000L) / cfg.audio.sample_rate
            Log.d("PiperTTS", "IPA=[$piperIpa] synth=${synthMs}ms dur=${durMs}ms")
            SynthesizedAudio(pcm, cfg.audio.sample_rate)
        } catch (_: Throwable) {
            null
        } finally {
            runCatching { result?.close() }
            runCatching { inputTensor?.close() }
            runCatching { lenTensor?.close() }
            runCatching { scalesTensor?.close() }
        }
    }

    private fun floatToCleanPcm16(samples: FloatArray, sampleRate: Int): ShortArray {
        var peak = 0.01f
        for (s in samples) {
            val a = abs(s)
            if (a > peak) peak = a
        }
        val gain = if (peak > 0.96f) 0.96f / peak else 1.0f
        val fadeSamples = min(samples.size / 4, max(1, (sampleRate * 0.008f).toInt()))
        val out = ShortArray(samples.size)

        for (i in samples.indices) {
            var envMul = 1.0f
            if (i < fadeSamples) {
                envMul = i.toFloat() / fadeSamples
            } else if (i >= samples.size - fadeSamples) {
                envMul = (samples.size - 1 - i).toFloat() / fadeSamples
            }
            val v = (samples[i] * gain * envMul).coerceIn(-1.0f, 1.0f)
            out[i] = (v * 32767.0f).toInt().toShort()
        }
        return out
    }

    fun close() {
        runCatching { session?.close() }
        session = null
    }
}
