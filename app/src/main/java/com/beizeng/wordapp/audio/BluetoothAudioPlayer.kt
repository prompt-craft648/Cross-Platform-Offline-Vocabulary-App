package com.beizeng.wordapp.audio

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

sealed interface PlaybackResult {
    data object Completed : PlaybackResult
    data object Interrupted : PlaybackResult
    data object FocusDenied : PlaybackResult
    data object RouteLost : PlaybackResult
    data object TimedOut : PlaybackResult
    data class Failed(val reason: String) : PlaybackResult
}

/**
 * Native Android PCM AudioTrack player engineered for zero stutter, strict audio focus
 * compliance (continuous AUDIOFOCUS_GAIN for Walkman Radio vs TRANSIENT_MAY_DUCK for foreground),
 * serialized AudioTrack lifecycle (P0-06), instant Bluetooth disconnect protection,
 * and monotonic generation/clock safety (P1-11).
 */
class BluetoothAudioPlayer(context: Context) {

    private val appContext = context.applicationContext
    private val audioManager = appContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val audioAttributes = AudioAttributes.Builder()
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
        .build()

    @Volatile
    private var onFocusLostCallback: (() -> Unit)? = null

    @Volatile
    private var onBecomingNoisyCallback: (() -> Unit)? = null

    @Volatile
    private var onDeviceChangedCallback: (() -> Unit)? = null

    private val radioFocusHeld = AtomicBoolean(false)
    private val transientFocusHeld = AtomicBoolean(false)

    private val radioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!radioFocusHeld.get()) return@OnAudioFocusChangeListener
                abandonRadioFocus()
                stopPlayback()
                stopKeepAlive()
                onFocusLostCallback?.invoke()
            }
        }
    }

    private val transientFocusChangeListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                if (!transientFocusHeld.get()) return@OnAudioFocusChangeListener
                stopPlayback()
                stopKeepAlive()
                onFocusLostCallback?.invoke()
            }
        }
    }

    private val radioFocusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener(radioFocusChangeListener)
            .setWillPauseWhenDucked(true)
            .build()

    private val transientFocusRequest: AudioFocusRequest =
        AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            .setAudioAttributes(audioAttributes)
            .setOnAudioFocusChangeListener(transientFocusChangeListener)
            .setWillPauseWhenDucked(true)
            .build()

    private val playbackGen = AtomicLong(0L)
    private val keepAliveGen = AtomicLong(0L)
    private val playMutex = Mutex()
    private val keepAliveMutex = Mutex()
    private val keepAliveTrackLock = Any()

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var keepAliveTrack: AudioTrack? = null

    @Volatile
    private var keepAliveStartedAtElapsedMs: Long = 0L

    private var keepAliveIdleJob: Job? = null

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(ctx: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                Log.i("PiperTTS", "Audio becoming noisy (earbuds disconnected) -> pausing immediately")
                stopPlayback()
                stopKeepAlive()
                onBecomingNoisyCallback?.invoke()
            }
        }
    }

    private val deviceCallback = object : AudioDeviceCallback() {
        override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>?) {
            onDeviceChangedCallback?.invoke()
        }

        override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>?) {
            if (!isBluetoothOutputConnected()) {
                stopKeepAlive()
            }
            onDeviceChangedCallback?.invoke()
        }
    }

    init {
        runCatching {
            val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                appContext.registerReceiver(noisyReceiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                appContext.registerReceiver(noisyReceiver, filter)
            }
        }
        runCatching {
            audioManager.registerAudioDeviceCallback(deviceCallback, null)
        }
    }

    fun setListeners(
        onFocusLost: (() -> Unit)? = null,
        onBecomingNoisy: (() -> Unit)? = null,
        onDeviceChanged: (() -> Unit)? = null,
    ) {
        onFocusLostCallback = onFocusLost
        onBecomingNoisyCallback = onBecomingNoisy
        onDeviceChangedCallback = onDeviceChanged
    }

    /**
     * Acquire continuous AUDIOFOCUS_GAIN for active Walkman Radio playback so other media players
     * pause cleanly instead of repeatedly ducking/unducking on every word.
     */
    fun acquireRadioFocus(): Boolean {
        if (radioFocusHeld.get()) return true
        val res = runCatching { audioManager.requestAudioFocus(radioFocusRequest) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        return if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            radioFocusHeld.set(true)
            true
        } else {
            Log.w("PiperTTS", "Radio AudioFocus denied: code=$res")
            false
        }
    }

    fun abandonRadioFocus() {
        if (radioFocusHeld.compareAndSet(true, false)) {
            runCatching { audioManager.abandonAudioFocusRequest(radioFocusRequest) }
        }
    }

    private fun acquireTransientFocus(): Boolean {
        val res = runCatching { audioManager.requestAudioFocus(transientFocusRequest) }
            .getOrDefault(AudioManager.AUDIOFOCUS_REQUEST_FAILED)
        return if (res == AudioManager.AUDIOFOCUS_REQUEST_GRANTED) {
            transientFocusHeld.set(true)
            true
        } else {
            Log.w("PiperTTS", "Transient AudioFocus denied: code=$res")
            false
        }
    }

    private fun abandonTransientFocusIfHeld() {
        if (transientFocusHeld.compareAndSet(true, false)) {
            runCatching { audioManager.abandonAudioFocusRequest(transientFocusRequest) }
        }
    }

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
        return track.state == AudioTrack.STATE_INITIALIZED &&
            track.playState == AudioTrack.PLAYSTATE_PLAYING &&
            (SystemClock.elapsedRealtime() - keepAliveStartedAtElapsedMs) >= 350L
    }

    fun ensureKeepAlive(enabled: Boolean) {
        if (!enabled || !isBluetoothOutputConnected()) {
            stopKeepAlive()
            return
        }
        val myKaGen = keepAliveGen.incrementAndGet()
        synchronized(keepAliveTrackLock) {
            keepAliveIdleJob?.cancel()
            keepAliveIdleJob = scope.launch {
                delay(90_000L)
                if (keepAliveGen.get() == myKaGen) {
                    stopKeepAlive()
                }
            }
        }

        scope.launch {
            keepAliveMutex.withLock {
                if (keepAliveGen.get() != myKaGen || !isBluetoothOutputConnected()) return@withLock
                val existing = synchronized(keepAliveTrackLock) { keepAliveTrack }
                if (existing != null &&
                    existing.state == AudioTrack.STATE_INITIALIZED &&
                    existing.playState == AudioTrack.PLAYSTATE_PLAYING
                ) {
                    return@withLock
                }

                var track: AudioTrack? = null
                var committed = false
                try {
                    val sampleRate = 16000
                    val samples = ShortArray(sampleRate) { if (Random.nextBoolean()) 1 else -1 }
                    val minBuf = AudioTrack.getMinBufferSize(
                        sampleRate,
                        AudioFormat.CHANNEL_OUT_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                    ).coerceAtLeast(samples.size * 2)
                    val bufSamples = maxOf(samples.size, minBuf / 2)
                    val payload = if (bufSamples > samples.size) {
                        ShortArray(bufSamples) { if (Random.nextBoolean()) 1 else -1 }
                    } else {
                        samples
                    }

                    track = AudioTrack.Builder()
                        .setAudioAttributes(audioAttributes)
                        .setAudioFormat(
                            AudioFormat.Builder()
                                .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                                .setSampleRate(sampleRate)
                                .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                                .build()
                        )
                        .setBufferSizeInBytes(payload.size * 2)
                        .setTransferMode(AudioTrack.MODE_STATIC)
                        .build()

                    if (track.state == AudioTrack.STATE_UNINITIALIZED) return@withLock
                    val written = track.write(payload, 0, payload.size)
                    if (written != payload.size ||
                        track.state != AudioTrack.STATE_INITIALIZED ||
                        keepAliveGen.get() != myKaGen
                    ) {
                        return@withLock
                    }
                    track.setLoopPoints(0, payload.size, -1)
                    if (keepAliveGen.get() != myKaGen) return@withLock
                    track.play()

                    var oldTrack: AudioTrack? = null
                    synchronized(keepAliveTrackLock) {
                        if (keepAliveGen.get() == myKaGen) {
                            oldTrack = keepAliveTrack
                            keepAliveTrack = track
                            keepAliveStartedAtElapsedMs = SystemClock.elapsedRealtime()
                            committed = true
                        }
                    }
                    oldTrack?.let { releaseKeepAliveTrack(it) }
                } catch (_: Throwable) {
                    // Gracefully ignore restricted environments
                } finally {
                    if (!committed && track != null) {
                        releaseKeepAliveTrack(track)
                    }
                }
            }
        }
    }

    private fun releaseKeepAliveTrack(track: AudioTrack) {
        runCatching {
            if (track.state == AudioTrack.STATE_INITIALIZED && track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                track.stop()
            }
        }
        runCatching { track.release() }
    }

    fun stopKeepAlive() {
        keepAliveGen.incrementAndGet()
        val trackToRelease = synchronized(keepAliveTrackLock) {
            keepAliveIdleJob?.cancel()
            keepAliveIdleJob = null
            val t = keepAliveTrack
            keepAliveTrack = null
            keepAliveStartedAtElapsedMs = 0L
            t
        }
        if (trackToRelease != null) {
            releaseKeepAliveTrack(trackToRelease)
        }
    }

    /**
     * P0-06: NEVER call `t.release()` here! Only pause/flush/stop to unblock any `WRITE_BLOCKING`
     * or active playback so `playPcm()`'s `finally` block remains the sole owner of `t.release()`.
     */
    private fun releaseTrackOnly() {
        val t = activeTrack ?: return
        runCatching {
            if (t.state == AudioTrack.STATE_INITIALIZED) {
                if (t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause()
                }
                t.flush()
                t.stop()
            }
        }
    }

    fun stopPlayback() {
        playbackGen.incrementAndGet()
        releaseTrackOnly()
        abandonTransientFocusIfHeld()
    }

    /**
     * Play 16-bit mono PCM audio synchronously on IO dispatcher.
     * Serialized via `playMutex` so previous AudioTrack always completes `release()` before a new one starts.
     */
    suspend fun playPcm(
        pcm: ShortArray,
        sampleRate: Int,
        bluetoothKeepAlive: Boolean,
        bluetoothPreRollMs: Int,
        isRadioPlayback: Boolean = false,
    ): PlaybackResult = withContext(Dispatchers.IO) {
        if (pcm.isEmpty()) return@withContext PlaybackResult.Failed("empty_pcm")

        // Signal any currently playing track to unblock immediately before waiting on playMutex
        val myGen = playbackGen.incrementAndGet()
        releaseTrackOnly()

        playMutex.withLock {
            if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
                return@withLock PlaybackResult.Interrupted
            }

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

            val padded = if (leadSamples == 0 && tailSamples == 0) {
                pcm
            } else {
                ShortArray(leadSamples + pcm.size + tailSamples).also { arr ->
                    for (i in 0 until leadSamples) {
                        arr[i] = if (i % 2 == 0) 1 else -1
                    }
                    System.arraycopy(pcm, 0, arr, leadSamples, pcm.size)
                }
            }

            if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
                return@withLock PlaybackResult.Interrupted
            }

            var acquiredTransient = false
            if (isRadioPlayback) {
                if (!acquireRadioFocus()) {
                    return@withLock PlaybackResult.FocusDenied
                }
            } else if (!radioFocusHeld.get()) {
                if (!acquireTransientFocus()) {
                    return@withLock PlaybackResult.FocusDenied
                }
                acquiredTransient = true
            }

            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(8192)

                val totalBytes = padded.size * 2
                val targetBufBytes = maxOf(minBuf * 4, sampleRate * 2 * 3 / 5)
                val useStatic = totalBytes <= sampleRate * 2 * 10
                val bufBytes = if (useStatic) maxOf(totalBytes, minBuf) else targetBufBytes

                track = AudioTrack.Builder()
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

                // MODE_STATIC tracks legitimately start in STATE_NO_STATIC_DATA (2)
                // and transition to STATE_INITIALIZED (1) only AFTER track.write() succeeds.
                if (track.state == AudioTrack.STATE_UNINITIALIZED) {
                    Log.e("PiperTTS", "AudioTrack failed to initialize! bufBytes=$bufBytes totalBytes=$totalBytes")
                    return@withLock PlaybackResult.Failed("track_uninitialized")
                }

                if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
                    return@withLock PlaybackResult.Interrupted
                }

                activeTrack = track
                val expectedMs = (padded.size.toLong() * 1000L) / sampleRate

                if (useStatic) {
                    val written = track.write(padded, 0, padded.size)
                    if (written != padded.size || track.state != AudioTrack.STATE_INITIALIZED) {
                        Log.e("PiperTTS", "STATIC write failed: written=$written/${padded.size} state=${track.state}")
                        return@withLock PlaybackResult.Failed("short_static_write:$written/${padded.size}")
                    }
                    if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
                        return@withLock PlaybackResult.Interrupted
                    }
                    val targetFrames = written
                    track.play()
                    val deadline = SystemClock.elapsedRealtime() + expectedMs + 1500L
                    var reachedEnd = false
                    while (
                        currentCoroutineContext().isActive &&
                        playbackGen.get() == myGen &&
                        SystemClock.elapsedRealtime() < deadline
                    ) {
                        val head = runCatching { track.playbackHeadPosition }.getOrDefault(0)
                        if (head >= targetFrames - 128) {
                            reachedEnd = true
                            break
                        }
                        delay(25L)
                    }
                    val res = when {
                        !currentCoroutineContext().isActive || playbackGen.get() != myGen -> PlaybackResult.Interrupted
                        reachedEnd -> PlaybackResult.Completed
                        else -> PlaybackResult.TimedOut
                    }
                    Log.d("PiperTTS", "Playback finished: res=$res dur=${expectedMs}ms")
                    return@withLock res
                } else {
                    val prefillSamples = minOf(padded.size, bufBytes / 2)
                    var offset = 0
                    if (prefillSamples > 0) {
                        val w = track.write(padded, 0, prefillSamples, AudioTrack.WRITE_BLOCKING)
                        if (w <= 0) {
                            return@withLock if (playbackGen.get() != myGen) PlaybackResult.Interrupted
                            else PlaybackResult.Failed("prefill_write:$w")
                        }
                        offset += w
                    }
                    if (playbackGen.get() != myGen || !currentCoroutineContext().isActive) {
                        return@withLock PlaybackResult.Interrupted
                    }
                    track.play()
                    val chunkSize = 4096
                    while (offset < padded.size && currentCoroutineContext().isActive && playbackGen.get() == myGen) {
                        val count = minOf(chunkSize, padded.size - offset)
                        val written = track.write(padded, offset, count, AudioTrack.WRITE_BLOCKING)
                        if (written <= 0) {
                            return@withLock if (playbackGen.get() != myGen) PlaybackResult.Interrupted
                            else PlaybackResult.Failed("stream_write:$written")
                        }
                        offset += written
                    }
                    if (!currentCoroutineContext().isActive || playbackGen.get() != myGen) {
                        return@withLock PlaybackResult.Interrupted
                    }
                    val drainBudgetMs = ((bufBytes / 2).toLong() * 1000L / sampleRate) + 1500L
                    val deadline = SystemClock.elapsedRealtime() + drainBudgetMs
                    var reachedEnd = false
                    while (
                        currentCoroutineContext().isActive &&
                        playbackGen.get() == myGen &&
                        SystemClock.elapsedRealtime() < deadline
                    ) {
                        val head = runCatching { track.playbackHeadPosition }.getOrDefault(0)
                        if (head >= padded.size - 256) {
                            reachedEnd = true
                            break
                        }
                        delay(25L)
                    }
                    val res = when {
                        !currentCoroutineContext().isActive || playbackGen.get() != myGen -> PlaybackResult.Interrupted
                        reachedEnd -> PlaybackResult.Completed
                        else -> PlaybackResult.TimedOut
                    }
                    Log.d("PiperTTS", "Stream playback finished: res=$res dur=${expectedMs}ms")
                    return@withLock res
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (t: Throwable) {
                Log.e("PiperTTS", "playPcm exception: ${t.message}", t)
                PlaybackResult.Failed(t.message ?: t.javaClass.simpleName)
            } finally {
                val t = track
                if (t != null) {
                    if (activeTrack === t) activeTrack = null
                    runCatching {
                        if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            t.stop()
                        }
                    }
                    runCatching { t.release() }
                }
                if (acquiredTransient) {
                    abandonTransientFocusIfHeld()
                }
            }
        }
    }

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

            var track: AudioTrack? = null
            try {
                val minBuf = AudioTrack.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_OUT_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                ).coerceAtLeast(4096)
                val dataBytes = buf.size * 2
                val bufBytes = maxOf(dataBytes, minBuf)
                val payload = if (bufBytes > dataBytes) {
                    ShortArray(bufBytes / 2).also { System.arraycopy(buf, 0, it, 0, buf.size) }
                } else {
                    buf
                }
                track = AudioTrack.Builder()
                    .setAudioAttributes(audioAttributes)
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setSampleRate(sampleRate)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setBufferSizeInBytes(bufBytes)
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .build()

                if (track.state == AudioTrack.STATE_UNINITIALIZED) return@launch
                val written = track.write(payload, 0, payload.size)
                if (written <= 0 || track.state != AudioTrack.STATE_INITIALIZED) return@launch
                track.play()
                delay((totalSamples * 1000L) / sampleRate + 60L)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                // Ignore restricted environments
            } finally {
                track?.let { t ->
                    runCatching {
                        if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                            t.stop()
                        }
                    }
                    runCatching { t.release() }
                }
            }
        }
    }

    fun release() {
        stopPlayback()
        abandonRadioFocus()
        stopKeepAlive()
        scope.cancel()
        runCatching { appContext.unregisterReceiver(noisyReceiver) }
        runCatching { audioManager.unregisterAudioDeviceCallback(deviceCallback) }
    }
}
