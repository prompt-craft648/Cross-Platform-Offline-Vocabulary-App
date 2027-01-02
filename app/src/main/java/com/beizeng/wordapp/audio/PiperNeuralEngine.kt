package com.beizeng.wordapp.audio

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import android.content.Context
import android.util.Log
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import java.nio.channels.FileChannel
import java.util.Locale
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

private data class LoadedPiperModel(
    val env: OrtEnvironment,
    val session: OrtSession,
    val voiceConfig: PiperVoiceConfig,
)

data class SynthesizedAudio(
    val pcm: ShortArray,
    val sampleRate: Int,
)

/**
 * 100% offline Piper VITS neural speech synthesizer running on Microsoft ONNX Runtime Android (1.22.0).
 * - Byte-budgeted 8 MiB PCM LruCache (prevents unbounded RAM growth on long sentences — P1-05)
 * - Direct FloatBuffer conversion (avoids redundant full FloatArray copy)
 * - Strict lock ordering (`initMutex` -> `inferMutex`) protects ONNX native session swap/close (P0-06)
 * - Supports explicit retry after initialization failure (P1-13)
 */
class PiperNeuralEngine(private val context: Context) {

    companion object {
        private const val ASSET_MODEL = "tts/en_US-lessac-medium.onnx"
        private const val ASSET_CONFIG = "tts/en_US-lessac-medium.onnx.json"
        private const val LOCAL_MODEL_NAME = "en_US-lessac-medium.onnx"
        private const val MODEL_CACHE_VERSION = "v1"
        private const val PCM_CACHE_BUDGET_BYTES = 8 * 1024 * 1024 // 8 MiB
        private const val MAX_CACHEABLE_BYTES = 540 * 1024 // ~12 seconds @ 22050Hz mono PCM16
    }

    private val json = Json { ignoreUnknownKeys = true }
    private val initMutex = Mutex()
    private val inferMutex = Mutex()

    @Volatile
    private var loadedModel: LoadedPiperModel? = null

    @Volatile
    var isAvailable: Boolean = false
        private set

    @Volatile
    var initAttempted: Boolean = false
        private set

    @Volatile
    var lastError: String? = null
        private set

    private val pcmCache = object : LruCache<String, SynthesizedAudio>(PCM_CACHE_BUDGET_BYTES) {
        override fun sizeOf(key: String, value: SynthesizedAudio): Int = value.pcm.size * 2
    }

    suspend fun initialize(forceRetry: Boolean = false): Boolean {
        if (isAvailable && !forceRetry) return true
        if (initAttempted && !forceRetry) return isAvailable
        return initMutex.withLock {
            if (isAvailable && !forceRetry) return@withLock true
            if (initAttempted && !forceRetry) return@withLock isAvailable
            val ok = loadModelInternal()
            isAvailable = ok
            initAttempted = true
            ok
        }
    }

    private suspend fun loadModelInternal(): Boolean {
        return try {
            val newModel = withContext(Dispatchers.IO) {
                val assetList = context.assets.list("tts")?.toSet().orEmpty()
                if (LOCAL_MODEL_NAME !in assetList || "$LOCAL_MODEL_NAME.json" !in assetList) {
                    lastError = "未找到内置离线语音模型文件"
                    return@withContext null
                }

                val configRaw = context.assets.open(ASSET_CONFIG).bufferedReader(Charsets.UTF_8).use { it.readText() }
                val cfg = json.decodeFromString<PiperVoiceConfig>(configRaw)
                if (cfg.phoneme_id_map.isEmpty()) {
                    lastError = "离线语音音素映射表为空"
                    return@withContext null
                }

                val ortEnv = OrtEnvironment.getEnvironment()
                val threads = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

                // P1-13: Zero-copy AssetFileDescriptor mmap directly from uncompressed APK asset!
                // Eliminates 60MB duplicate copy into filesDir and speeds up cold start.
                val ttsDir = File(context.filesDir, "tts")
                val localModel = File(ttsDir, LOCAL_MODEL_NAME)
                val versionStamp = File(ttsDir, "$LOCAL_MODEL_NAME.ver")

                val ortSession = OrtSession.SessionOptions().use { opts ->
                    opts.setIntraOpNumThreads(threads)
                    opts.setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)

                    tryCreateSessionFromAssetMmap(ortEnv, opts)?.also {
                        // Reclaim any legacy 60MB duplicate model file from older versions!
                        runCatching {
                            if (localModel.exists()) localModel.delete()
                            if (versionStamp.exists()) versionStamp.delete()
                        }
                        Log.i("PiperTTS", "Loaded Piper ONNX model via zero-copy Asset mmap (saved 60MB storage)")
                    } ?: run {
                        // Graceful fallback if APK repackaging compressed the asset
                        ttsDir.mkdirs()
                        val expectedSize = runCatching {
                            context.assets.openFd(ASSET_MODEL).use { it.length }
                        }.getOrDefault(-1L)
                        val stampMatches = versionStamp.exists() && versionStamp.readText().trim() == "$MODEL_CACHE_VERSION:$expectedSize"
                        val needsCopy = !localModel.exists() || !stampMatches || (expectedSize > 0 && localModel.length() != expectedSize)
                        if (needsCopy) {
                            val tmp = File(ttsDir, "$LOCAL_MODEL_NAME.tmp")
                            context.assets.open(ASSET_MODEL).use { input ->
                                tmp.outputStream().use { output -> input.copyTo(output, bufferSize = 64 * 1024) }
                            }
                            if (localModel.exists() && !localModel.delete()) {
                                Log.w("PiperTTS", "Could not delete stale model before atomic replace")
                            }
                            if (!tmp.renameTo(localModel)) {
                                tmp.copyTo(localModel, overwrite = true)
                                tmp.delete()
                            }
                            runCatching { versionStamp.writeText("$MODEL_CACHE_VERSION:$expectedSize") }
                        }
                        ortEnv.createSession(localModel.absolutePath, opts)
                    }
                }
                LoadedPiperModel(ortEnv, ortSession, cfg)
            } ?: return false

            // Caller holds initMutex; acquire inferMutex before swapping/closing session (P0-06).
            inferMutex.withLock {
                val previous = loadedModel
                loadedModel = newModel
                runCatching { previous?.session?.close() }
            }
            lastError = null
            true
        } catch (t: Throwable) {
            lastError = t.message ?: t.javaClass.simpleName
            Log.e("PiperTTS", "Failed to initialize Piper ONNX engine", t)
            false
        }
    }

    private fun tryCreateSessionFromAssetMmap(
        ortEnv: OrtEnvironment,
        opts: OrtSession.SessionOptions,
    ): OrtSession? {
        return try {
            context.assets.openFd(ASSET_MODEL).use { afd ->
                afd.createInputStream().use { fis ->
                    val mapped = fis.channel.map(FileChannel.MapMode.READ_ONLY, afd.startOffset, afd.length)
                    ortEnv.createSession(mapped, opts)
                }
            }
        } catch (t: Throwable) {
            Log.w("PiperTTS", "Zero-copy Asset mmap unavailable, falling back to filesDir copy: ${t.message}")
            null
        }
    }

    suspend fun synthesizePiperIpa(piperIpa: String, speed: Float = 0.95f): SynthesizedAudio? {
        if (piperIpa.isBlank()) return null
        if (!initialize()) return null

        val clampedSpeed = speed.coerceIn(0.6f, 1.4f)
        val cacheKey = "$MODEL_CACHE_VERSION|$piperIpa@${String.format(Locale.US, "%.2f", clampedSpeed)}"
        pcmCache.get(cacheKey)?.let { return it }

        return inferMutex.withLock {
            pcmCache.get(cacheKey)?.let { return@withLock it }
            withContext(Dispatchers.Default) {
                runInference(piperIpa, clampedSpeed)?.also { audio ->
                    if (audio.pcm.size * 2 <= MAX_CACHEABLE_BYTES) {
                        pcmCache.put(cacheKey, audio)
                    }
                }
            }
        }
    }

    private fun runInference(piperIpa: String, speed: Float): SynthesizedAudio? {
        val model = loadedModel ?: return null
        val ortEnv = model.env
        val ortSession = model.session
        val cfg = model.voiceConfig

        val tokResult = IpaToPiperMapper.tokenize(piperIpa, cfg.phoneme_id_map)
        if (tokResult.unsupportedCodePoints.isNotEmpty()) {
            Log.w(
                "PiperTTS",
                "Skipped unsupported IPA codepoints: ${tokResult.unsupportedCodePoints.joinToString { String(Character.toChars(it)) }}"
            )
        }
        val tokenIds = tokResult.ids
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
            inputTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(tokenIds), longArrayOf(1L, tokenIds.size.toLong()))
            lenTensor = OnnxTensor.createTensor(ortEnv, LongBuffer.wrap(longArrayOf(tokenIds.size.toLong())), longArrayOf(1L))
            scalesTensor = OnnxTensor.createTensor(ortEnv, FloatBuffer.wrap(scalesArr), longArrayOf(3L))

            val inputs = mapOf(
                "input" to inputTensor,
                "input_lengths" to lenTensor,
                "scales" to scalesTensor,
            )
            result = ortSession.run(inputs)
            val outTensor = result[0] as? OnnxTensor ?: return null
            val fb = outTensor.floatBuffer
            val count = fb.remaining()
            if (count <= 0) return null

            val pcm = floatBufferToCleanPcm16(fb, count, cfg.audio.sample_rate)
            val synthMs = System.currentTimeMillis() - t0
            val durMs = (pcm.size * 1000L) / cfg.audio.sample_rate
            Log.d("PiperTTS", "IPA=[$piperIpa] synth=${synthMs}ms dur=${durMs}ms")
            SynthesizedAudio(pcm, cfg.audio.sample_rate)
        } catch (t: Throwable) {
            Log.e("PiperTTS", "ONNX synthesis failed for [$piperIpa]: ${t.message}")
            null
        } finally {
            runCatching { result?.close() }
            runCatching { inputTensor?.close() }
            runCatching { lenTensor?.close() }
            runCatching { scalesTensor?.close() }
        }
    }

    /**
     * Converts directly from ORT FloatBuffer to click-free normalized PCM16 without allocating
     * an extra intermediate FloatArray.
     */
    private fun floatBufferToCleanPcm16(fb: FloatBuffer, count: Int, sampleRate: Int): ShortArray {
        val basePos = fb.position()
        var peak = 0.01f
        for (i in 0 until count) {
            val a = abs(fb.get(basePos + i))
            if (a > peak) peak = a
        }
        val gain = if (peak > 0.96f) 0.96f / peak else 1.0f
        val fadeSamples = min(count / 4, max(1, (sampleRate * 0.008f).toInt()))
        val out = ShortArray(count)

        for (i in 0 until count) {
            var envMul = 1.0f
            if (i < fadeSamples) {
                envMul = i.toFloat() / fadeSamples
            } else if (i >= count - fadeSamples) {
                envMul = (count - 1 - i).toFloat() / fadeSamples
            }
            val v = (fb.get(basePos + i) * gain * envMul).coerceIn(-1.0f, 1.0f)
            out[i] = (v * 32767.0f).toInt().toShort()
        }
        return out
    }

    fun trimMemory() {
        pcmCache.trimToSize(PCM_CACHE_BUDGET_BYTES / 4)
    }

    fun close() {
        pcmCache.evictAll()
        runBlocking {
            initMutex.withLock {
                inferMutex.withLock {
                    val previous = loadedModel
                    loadedModel = null
                    isAvailable = false
                    initAttempted = false
                    runCatching { previous?.session?.close() }
                }
            }
        }
    }
}
