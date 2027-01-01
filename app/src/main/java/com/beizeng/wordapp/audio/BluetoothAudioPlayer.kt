package com.beizeng.wordapp.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.util.Log
import kotlinx.coroutines.*
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * Native Android PCM AudioTrack player engineered for zero stutter, instant interruption,
 * and Bluetooth earbud protection:
 * - Monotonic playback generation token (`playbackGen`) guarantees an old word stops within 1ms
 *   when switching to the next word and can NEVER abandon audio focus of or interfere with newer speech.
 * - Uses AudioTrack MODE_STATIC for clips <= 10s so full sentences never underrun.
 * - Detects Bluetooth A2DP / BLE / SCO devices and maintains -90 dBFS keep-alive + cold pre-roll.
 */
class BluetoothAudioPlayer(context: Context) {

    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    private val focusRequest: AudioFocusRequest = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
        .setAudioAttributes(audioAttributes)
        .setWillPauseWhenDucked(false)
        .build()

    private val playbackGen = AtomicLong(0L)

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var keepAliveTrack: AudioTrack? = null

    @Volatile
    private var keepAliveStartedAt: Long = 0L

    private var keepAliveIdleJob: Job? = null

    fun isBluetoothOutputConnected(): Boolean {
        return try {
            val devices = audioManager.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            devices.any { dev ->
                dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                    (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                        (dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET || dev.type == AudioDeviceInfo.TYPE_BLE_SPEAKER))
            }
        } catch (_: Exception) {
            false
        }
    }

    fun isKeepAliveWarm(): Boolean {
        val track = keepAliveTrack ?: return false
        return track.playState == AudioTrack.PLAYSTATE_PLAYING &&
            (System.currentTimeMillis() - keepAliveStartedAt) >= 350L
    }

    fun ensureKeepAlive(enabled: Boolean) {
        if (!enabled) {
            stopKeepAlive()
            return
        }
        keepAliveIdleJob?.cancel()
        keepAliveIdleJob = scope.launch {
            delay(90_000L)
            stopKeepAlive()
        }

        val existing = keepAliveTrack
        if (existing != null && existing.playState == AudioTrack.PLAYSTATE_PLAYING) return

        scope.launch {
            try {
                val sampleRate = 16000
                val samples = ShortArray(sampleRate) { if (Random.nextBoolean()) 1 else -1 }
                val bytesLen = samples.size * 2
                val track = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bytesLen)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                track.write(samples, 0, samples.size)
                track.setLoopPoints(0, samples.size, -1)
                track.play()
                keepAliveTrack?.release()
                keepAliveTrack = track
                keepAliveStartedAt = System.currentTimeMillis()
            } catch (_: Throwable) {
                // Ignore restricted audio environments
            }
        }
    }

    fun stopKeepAlive() {
        keepAliveIdleJob?.cancel()
        keepAliveIdleJob = null
        val track = keepAliveTrack
        keepAliveTrack = null
        keepAliveStartedAt = 0L
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                track.release()
            }
        }
    }

    private fun releaseTrackOnly() {
        val t = activeTrack
        activeTrack = null
        if (t != null) {
            runCatching {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause()
                    t.flush()
                    t.stop()
                }
                t.release()
            }
        }
    }

    /**
     * Immediately invalidates any in-flight playback and stops current AudioTrack.
     */
    fun stopPlayback() {
        playbackGen.incrementAndGet()
        releaseTrackOnly()
    }

    /**
     * Play 16-bit mono PCM audio synchronously on IO dispatcher.
     * Returns `true` ONLY if playback completed naturally without being interrupted/superseded.
     */
    suspend fun playPcm(
        pcm: ShortArray,
        sampleRate: Int,
        bluetoothKeepAlive: Boolean,
        bluetoothPreRollMs: Int,
    ): Boolean = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext false

        val myGen = playbackGen.incrementAndGet()
        releaseTrackOnly()

        val btConnected = isBluetoothOutputConnected()
        val wasWarm = isKeepAliveWarm()
        if (bluetoothKeepAlive && btConnected) {
            ensureKeepAlive(true)
        }

        val leadMs = if (bluetoothKeepAlive && btConnected && !wasWarm) {
            bluetoothPreRollMs.coerceIn(0, 700)
        } else {
            0
        }
        val tailMs = if (btConnected) 110 else 45
        val leadSamples = (sampleRate * leadMs) / 1000
        val tailSamples = (sampleRate * tailMs) / 1000

        val padded = ShortArray(leadSamples + pcm.size + tailSamples)
        for (i in 0 until leadSamples) {
            padded[i] = if (i % 2 == 0) 1 else -1
        }
        System.arraycopy(pcm, 0, padded, leadSamples, pcm.size)

        if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
            return@withContext false
        }

        runCatching { audioManager.requestAudioFocus(focusRequest) }

        val minBuf = AudioTrack.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(8192)

        val totalBytes = padded.size * 2
        val targetBufBytes = maxOf(minBuf * 4, sampleRate * 2 * 3 / 5)
        val useStatic = totalBytes <= sampleRate * 2 * 10
        val bufBytes = if (useStatic) maxOf(totalBytes, minBuf) else targetBufBytes

        val track = AudioTrack.Builder()
            .setAudioAttributes(audioAttributes)
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(sampleRate)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setBufferSizeInBytes(bufBytes)
            .setTransferMode(if (useStatic) AudioTrack.MODE_STATIC else AudioTrack.MODE_STREAM)
            .build()

        // Double check we weren't superseded while allocating AudioTrack
        if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
            runCatching { track.release() }
            return@withContext false
        }

        activeTrack = track
        var completedNaturally = false
        try {
            if (useStatic) {
                track.write(padded, 0, padded.size)
                if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) return@withContext false
                track.play()
                val expectedMs = (padded.size.toLong() * 1000L) / sampleRate
                val deadline = System.currentTimeMillis() + expectedMs + 400L
                while (currentCoroutineContext().isActive && playbackGen.get() == myGen && System.currentTimeMillis() < deadline) {
                    val head = runCatching { track.playbackHeadPosition }.getOrDefault(0)
                    if (head >= padded.size - 128) break
                    delay(25L)
                }
                completedNaturally = currentCoroutineContext().isActive && playbackGen.get() == myGen
            } else {
                val prefillSamples = minOf(padded.size, bufBytes / 2)
                var offset = 0
                if (prefillSamples > 0) {
                    val w = track.write(padded, 0, prefillSamples, AudioTrack.WRITE_BLOCKING)
                    if (w > 0) offset += w
                }
                if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) return@withContext false
                track.play()
                val chunkSize = 4096
                while (offset < padded.size && currentCoroutineContext().isActive && playbackGen.get() == myGen) {
                    val count = minOf(chunkSize, padded.size - offset)
                    val written = track.write(padded, offset, count, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                }
                if (currentCoroutineContext().isActive && playbackGen.get() == myGen) {
                    val deadline = System.currentTimeMillis() + 1200L
                    while (currentCoroutineContext().isActive && playbackGen.get() == myGen && System.currentTimeMillis() < deadline) {
                        val head = runCatching { track.playbackHeadPosition }.getOrDefault(0)
                        if (head >= padded.size - 256) break
                        delay(25L)
                    }
                    completedNaturally = currentCoroutineContext().isActive && playbackGen.get() == myGen
                }
            }
            val underruns = runCatching { track.underrunCount }.getOrDefault(0)
            if (underruns > 0) {
                Log.w("PiperTTS", "AudioTrack underruns=$underruns (static=$useStatic, samples=${padded.size})")
            }
            completedNaturally
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: Throwable) {
            false
        } finally {
            if (activeTrack === track) {
                activeTrack = null
            }
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) track.stop()
                track.release()
            }
            // Only abandon focus if NO newer playback has already taken over!
            if (playbackGen.get() == myGen) {
                runCatching { audioManager.abandonAudioFocusRequest(focusRequest) }
            }
        }
    }

    /**
     * Synthesize subtle tactile offline sound chimes (zero external audio files).
     */
    fun playChime(type: String, enabled: Boolean) {
        if (!enabled) return
        scope.launch {
            val sampleRate = 22050
            val tones: List<Pair<Double, Int>> = when (type) {
                "flip" -> listOf(520.0 to 45)
                "good" -> listOf(587.33 to 65, 880.0 to 95)
                "fuzzy" -> listOf(440.0 to 65, 415.3 to 75)
                "again" -> listOf(311.13 to 75, 246.94 to 95)
                "celebrate" -> listOf(523.25 to 80, 659.25 to 80, 783.99 to 90, 1046.5 to 150)
                else -> return@launch
            }
            val totalSamples = tones.sumOf { (sampleRate * it.second) / 1000 }
            val buf = ShortArray(totalSamples)
            var cursor = 0
            for ((freq, ms) in tones) {
                val len = (sampleRate * ms) / 1000
                for (i in 0 until len) {
                    val env = if (i < len / 8) i.toDouble() / (len / 8)
                    else 1.0 - ((i - len / 8).toDouble() / (len * 7.0 / 8.0))
                    val sample = sin(2.0 * PI * freq * i / sampleRate) * env * 0.13
                    buf[cursor++] = (sample * 32767.0).toInt().toShort()
                }
            }
            try {
                val track = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(buf.size * 2)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()
                track.write(buf, 0, buf.size)
                track.play()
                delay((totalSamples * 1000L) / sampleRate + 60L)
                track.stop()
                track.release()
            } catch (_: Throwable) {
                // Ignore
            }
        }
    }
}
