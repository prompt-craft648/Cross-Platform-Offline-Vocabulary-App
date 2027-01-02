package com.beizeng.wordapp.audio

import android.app.ForegroundServiceStartNotAllowedException
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.beizeng.wordapp.MainActivity
import com.beizeng.wordapp.WordAppApplication
import com.beizeng.wordapp.model.WordCard
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicLong

data class WalkmanState(
    val title: String = "随身磨耳朵电台",
    val playlist: List<WordCard> = emptyList(),
    val currentIndex: Int = 0,
    val activePronIndex: Int? = null,
    val activeExampleIndex: Int = 0,
    val isPlaying: Boolean = false,
    val stageLabel: String = "就绪 · 锁屏与蓝牙耳机均可畅听",
    val wordRepeats: Int = 2,
    val readExample: Boolean = true,
    val recallPauseBeforeExample: Boolean = false,
    val pauseSec: Float = 1.5f,
    val rate: Float = 0.95f,
    val shuffle: Boolean = false,
    val loop: Boolean = true,
    val sleepRemainingSec: Int = 0,
    val sleepDeadlineElapsedMs: Long = 0L,
    val playlistRevision: Long = 0L,
) {
    val currentCard: WordCard?
        get() = playlist.getOrNull(currentIndex)
}

object WalkmanController {
    private val _state = MutableStateFlow(WalkmanState())
    val state: StateFlow<WalkmanState> = _state.asStateFlow()

    @Volatile
    private var originalList: List<WordCard> = emptyList()

    @Volatile
    private var userCustomizedRate: Boolean = false

    fun setPlaylist(title: String, words: List<WordCard>, defaultRate: Float) {
        originalList = words
        _state.update { cur ->
            val list = if (cur.shuffle) words.shuffled() else words
            cur.copy(
                title = title,
                playlist = list,
                currentIndex = 0,
                activePronIndex = null,
                activeExampleIndex = 0,
                rate = if (userCustomizedRate) cur.rate else defaultRate,
                playlistRevision = cur.playlistRevision + 1,
                stageLabel = when {
                    list.isEmpty() -> "该分类暂无可播单词"
                    cur.isPlaying -> "正在切换播放列表..."
                    else -> "就绪 · 点击播放开始离线磨耳朵"
                },
            )
        }
    }

    fun updateOptions(
        wordRepeats: Int? = null,
        readExample: Boolean? = null,
        recallPauseBeforeExample: Boolean? = null,
        pauseSec: Float? = null,
        rate: Float? = null,
        shuffle: Boolean? = null,
        loop: Boolean? = null,
        sleepMinutes: Int? = null,
    ) {
        if (rate != null) userCustomizedRate = true
        _state.update { cur ->
            val shuffleChanged = shuffle != null && shuffle != cur.shuffle
            val nextShuffle = shuffle ?: cur.shuffle
            val nextList = if (shuffleChanged) {
                if (nextShuffle) originalList.shuffled() else originalList
            } else cur.playlist
            val nextSleepRemainingSec = sleepMinutes?.let { (it * 60).coerceAtLeast(0) } ?: cur.sleepRemainingSec
            val nextDeadline = when {
                sleepMinutes == null -> cur.sleepDeadlineElapsedMs
                sleepMinutes <= 0 -> 0L
                cur.isPlaying -> SystemClock.elapsedRealtime() + sleepMinutes * 60_000L
                else -> 0L // Preserve remaining seconds until playback actually starts
            }
            cur.copy(
                playlist = nextList,
                currentIndex = if (shuffleChanged) 0 else cur.currentIndex,
                playlistRevision = if (shuffleChanged) cur.playlistRevision + 1 else cur.playlistRevision,
                wordRepeats = wordRepeats ?: cur.wordRepeats,
                readExample = readExample ?: cur.readExample,
                recallPauseBeforeExample = recallPauseBeforeExample ?: cur.recallPauseBeforeExample,
                pauseSec = pauseSec ?: cur.pauseSec,
                rate = rate ?: cur.rate,
                shuffle = nextShuffle,
                loop = loop ?: cur.loop,
                sleepRemainingSec = nextSleepRemainingSec,
                sleepDeadlineElapsedMs = nextDeadline,
            )
        }
    }

    internal fun mutate(block: (WalkmanState) -> WalkmanState) {
        _state.update(block)
    }

    fun startOrToggle(context: Context) {
        val st = _state.value
        if (st.playlist.isEmpty()) return
        if (st.isPlaying) {
            // Already running: pause safely without cold-starting FGS
            sendToRunningService(context, WalkmanRadioService.ACTION_PAUSE)
        } else {
            runCatching {
                val intent = Intent(context, WalkmanRadioService::class.java)
                    .setAction(WalkmanRadioService.ACTION_PLAY)
                    .putExtra(WalkmanRadioService.EXTRA_FROM_FGS, true)
                ContextCompat.startForegroundService(context, intent)
            }
        }
    }

    /**
     * When NOT playing, skipping next/prev ONLY updates local cursor in memory
     * (never cold-starts a ForegroundService that wouldn't promote to foreground).
     */
    fun next(context: Context) {
        if (!_state.value.isPlaying) {
            stepCursorLocally(1)
        } else {
            sendToRunningService(context, WalkmanRadioService.ACTION_NEXT)
        }
    }

    fun prev(context: Context) {
        if (!_state.value.isPlaying) {
            stepCursorLocally(-1)
        } else {
            sendToRunningService(context, WalkmanRadioService.ACTION_PREV)
        }
    }

    fun stop(context: Context) {
        if (_state.value.isPlaying) {
            sendToRunningService(context, WalkmanRadioService.ACTION_STOP)
        } else {
            _state.update { it.copy(isPlaying = false, activePronIndex = null, stageLabel = "已停止播放") }
        }
    }

    private fun stepCursorLocally(delta: Int) {
        _state.update { st ->
            if (st.playlist.isEmpty()) return@update st
            val nextIdx = (st.currentIndex + delta + st.playlist.size) % st.playlist.size
            st.copy(currentIndex = nextIdx, activePronIndex = null, activeExampleIndex = 0)
        }
    }

    private fun sendToRunningService(context: Context, action: String) {
        runCatching {
            val intent = Intent(context, WalkmanRadioService::class.java).setAction(action)
            context.startService(intent)
        }
    }
}

/**
 * Hardened Android ForegroundService + MediaSessionCompat Walkman Radio (P0-04, P0-05, P1-11, P1-12):
 * - Observes `WalkmanController.state.playlistRevision` so switching playlists/shuffle while playing
 *   seamlessly restarts playback (or pauses cleanly if empty) — zero zombie silent state
 * - Uses `PendingIntent.getForegroundService()` for notification actions and safely catches API 31+
 *   `ForegroundServiceStartNotAllowedException`
 * - Supports hardware/Bluetooth headset media buttons via `MediaButtonReceiver.handleIntent(...)`
 * - Holds a bounded `PARTIAL_WAKE_LOCK` while actively playing so Doze never freezes inter-word pauses
 * - Dispatches all MediaSession & Notification updates on `Dispatchers.Main` guarded by `isServiceDestroyed`
 */
class WalkmanRadioService : Service() {

    companion object {
        const val CHANNEL_ID = "beizeng_walkman_radio"
        const val NOTIFICATION_ID = 1005
        const val ACTION_PLAY = "com.beizeng.wordapp.WALKMAN_PLAY"
        const val ACTION_PAUSE = "com.beizeng.wordapp.WALKMAN_PAUSE"
        const val ACTION_TOGGLE = "com.beizeng.wordapp.WALKMAN_TOGGLE"
        const val ACTION_NEXT = "com.beizeng.wordapp.WALKMAN_NEXT"
        const val ACTION_PREV = "com.beizeng.wordapp.WALKMAN_PREV"
        const val ACTION_STOP = "com.beizeng.wordapp.WALKMAN_STOP"
        const val EXTRA_FROM_FGS = "com.beizeng.wordapp.EXTRA_FROM_FGS"
        private const val WAKE_LOCK_TIMEOUT_MS = 20L * 60L * 1000L // 20 min bounded lock, refreshed per word
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loopGen = AtomicLong(0L)
    private val wakeLockLock = Any()
    private var wakeLock: PowerManager.WakeLock? = null
    private var playJob: Job? = null
    private var sleepJob: Job? = null
    private var playlistObserverJob: Job? = null
    private var mediaSession: MediaSessionCompat? = null
    private var isInForeground = false
    private var hasPostedNotification = false
    private var lastObservedPlaylistRev: Long = -1L

    @Volatile
    private var isServiceDestroyed = false

    private val speechEngine: SpeechEngine
        get() = (application as WordAppApplication).speechEngine

    override fun onCreate() {
        super.onCreate()
        isServiceDestroyed = false
        createNotificationChannel()
        speechEngine.setRadioPreemptListenerWithReason { reason ->
            scope.launch(Dispatchers.Main) {
                if (isServiceDestroyed) return@launch
                if (WalkmanController.state.value.isPlaying) {
                    val label = when (reason) {
                        RadioPreemptReason.BECOMING_NOISY -> "耳机已断开，已自动暂停"
                        RadioPreemptReason.FOCUS_LOST -> "其他应用占用音频，已自动暂停"
                        RadioPreemptReason.FOREGROUND -> "已暂停（被前台学习打断）"
                    }
                    pausePlayback(label)
                }
            }
        }
        mediaSession = MediaSessionCompat(this, "BeizengWalkman").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = startPlayback()
                override fun onPause() = pausePlayback("已暂停")
                override fun onSkipToNext() = skipBy(1)
                override fun onSkipToPrevious() = skipBy(-1)
                override fun onStop() = stopAllAndExit()
            })
            isActive = true
        }
        observePlaylistChanges()
    }

    /**
     * P0-04: Automatically restart playback loop (or pause if empty) whenever playlist or shuffle
     * changes while Radio is playing, eliminating zombie `isPlaying = true` silence.
     */
    private fun observePlaylistChanges() {
        lastObservedPlaylistRev = WalkmanController.state.value.playlistRevision
        playlistObserverJob?.cancel()
        playlistObserverJob = scope.launch(Dispatchers.Main) {
            WalkmanController.state.collect { st ->
                if (isServiceDestroyed) return@collect
                val rev = st.playlistRevision
                if (rev != lastObservedPlaylistRev) {
                    lastObservedPlaylistRev = rev
                    if (st.isPlaying) {
                        if (st.playlist.isEmpty()) {
                            pausePlayback("该分类暂无可播单词")
                        } else {
                            restartLoop()
                        }
                    } else if (hasPostedNotification) {
                        updateMediaSessionState()
                        updateNotification()
                    }
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        val fromFgs = intent?.getBooleanExtra(EXTRA_FROM_FGS, false) == true
        val needsForegroundImmediately = fromFgs ||
            action == ACTION_PLAY ||
            action == ACTION_TOGGLE ||
            action == Intent.ACTION_MEDIA_BUTTON

        if (needsForegroundImmediately) {
            val promoted = startForegroundCompat(buildNotification())
            if (!promoted && (action == ACTION_PLAY || (action == ACTION_TOGGLE && !WalkmanController.state.value.isPlaying))) {
                WalkmanController.mutate {
                    it.copy(isPlaying = false, activePronIndex = null, stageLabel = "系统限制后台启动，请打开应用后播放")
                }
                if (!isInForeground) stopSelf()
                return START_NOT_STICKY
            }
        }

        if (action == Intent.ACTION_MEDIA_BUTTON) {
            MediaButtonReceiver.handleIntent(mediaSession, intent)
            if (!WalkmanController.state.value.isPlaying) {
                if (WalkmanController.state.value.playlist.isEmpty()) {
                    stopAllAndExit()
                } else if (isInForeground) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    isInForeground = false
                }
            }
            return START_NOT_STICKY
        }

        when (action) {
            ACTION_PLAY -> startPlayback()
            ACTION_PAUSE -> pausePlayback("已暂停")
            ACTION_TOGGLE -> {
                if (WalkmanController.state.value.isPlaying) pausePlayback("已暂停") else startPlayback()
            }
            ACTION_NEXT -> {
                skipBy(1)
                if (!WalkmanController.state.value.isPlaying && isInForeground) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    isInForeground = false
                }
            }
            ACTION_PREV -> {
                skipBy(-1)
                if (!WalkmanController.state.value.isPlaying && isInForeground) {
                    stopForeground(STOP_FOREGROUND_DETACH)
                    isInForeground = false
                }
            }
            ACTION_STOP -> stopAllAndExit()
            else -> if (!isInForeground) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startPlayback() {
        if (isServiceDestroyed) return
        val st = WalkmanController.state.value
        if (st.playlist.isEmpty()) {
            stopAllAndExit()
            return
        }
        if (!speechEngine.player.acquireRadioFocus()) {
            pausePlayback("未能获取音频焦点，已暂停")
            return
        }
        WalkmanController.mutate { cur ->
            // Restore remaining sleep countdown across pause/resume
            val resumedDeadline = if (cur.sleepRemainingSec > 0 && cur.sleepDeadlineElapsedMs == 0L) {
                SystemClock.elapsedRealtime() + cur.sleepRemainingSec * 1000L
            } else {
                cur.sleepDeadlineElapsedMs
            }
            cur.copy(isPlaying = true, sleepDeadlineElapsedMs = resumedDeadline)
        }
        if (!startForegroundCompat(buildNotification())) {
            speechEngine.player.abandonRadioFocus()
            WalkmanController.mutate {
                it.copy(isPlaying = false, activePronIndex = null, stageLabel = "系统限制后台启动，请打开应用后播放")
            }
            stopSelf()
            return
        }
        acquireWakeLock()
        speechEngine.warmUpBluetooth()
        startSleepMonitorIfNeeded()
        restartLoop()
    }

    private fun pausePlayback(reason: String) {
        loopGen.incrementAndGet()
        playJob?.cancel()
        sleepJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)
        speechEngine.player.abandonRadioFocus()
        releaseWakeLock()
        WalkmanController.mutate { cur ->
            // Preserve remaining sleep seconds cleanly when paused
            val savedRemSec = if (cur.sleepDeadlineElapsedMs > 0L) {
                (((cur.sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()) + 999L) / 1000L)
                    .toInt()
                    .coerceAtLeast(0)
            } else {
                cur.sleepRemainingSec
            }
            cur.copy(
                isPlaying = false,
                activePronIndex = null,
                stageLabel = reason,
                sleepRemainingSec = savedRemSec,
                sleepDeadlineElapsedMs = 0L,
            )
        }
        updateMediaSessionState()
        if (isInForeground) {
            stopForeground(STOP_FOREGROUND_DETACH)
            isInForeground = false
        }
        updateNotification()
    }

    private fun skipBy(delta: Int) {
        val st = WalkmanController.state.value
        if (st.playlist.isEmpty()) return
        loopGen.incrementAndGet()
        playJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)

        val nextIdx = (st.currentIndex + delta + st.playlist.size) % st.playlist.size
        WalkmanController.mutate {
            it.copy(currentIndex = nextIdx, activePronIndex = null, activeExampleIndex = 0)
        }
        if (WalkmanController.state.value.isPlaying) {
            restartLoop()
        } else {
            updateMediaSessionState()
            updateNotification()
        }
    }

    private fun stopAllAndExit() {
        loopGen.incrementAndGet()
        playJob?.cancel()
        sleepJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)
        speechEngine.player.abandonRadioFocus()
        speechEngine.player.stopKeepAlive()
        releaseWakeLock()
        WalkmanController.mutate { cur ->
            val savedRemSec = if (cur.sleepDeadlineElapsedMs > 0L) {
                (((cur.sleepDeadlineElapsedMs - SystemClock.elapsedRealtime()) + 999L) / 1000L)
                    .toInt()
                    .coerceAtLeast(0)
            } else {
                cur.sleepRemainingSec
            }
            cur.copy(
                isPlaying = false,
                activePronIndex = null,
                stageLabel = "已停止播放",
                sleepRemainingSec = savedRemSec,
                sleepDeadlineElapsedMs = 0L,
            )
        }
        updateMediaSessionState()
        if (isInForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
        } else {
            runCatching {
                val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
                nm.cancel(NOTIFICATION_ID)
            }
        }
        hasPostedNotification = false
        stopSelf()
    }

    private fun startSleepMonitorIfNeeded() {
        sleepJob?.cancel()
        sleepJob = scope.launch {
            while (isActive && WalkmanController.state.value.isPlaying) {
                delay(1000L)
                val cur = WalkmanController.state.value
                val deadline = cur.sleepDeadlineElapsedMs
                if (deadline > 0L) {
                    val remSec = ((deadline - SystemClock.elapsedRealtime()) / 1000L).toInt()
                    if (remSec <= 0) {
                        WalkmanController.mutate { it.copy(sleepRemainingSec = 0, sleepDeadlineElapsedMs = 0L) }
                        withContext(Dispatchers.Main) {
                            if (!isServiceDestroyed && WalkmanController.state.value.isPlaying) {
                                pausePlayback("定时休眠已到，已自动暂停")
                            }
                        }
                        break
                    } else {
                        WalkmanController.mutate { it.copy(sleepRemainingSec = remSec) }
                    }
                }
            }
        }
    }

    private fun restartLoop() {
        val myGen = loopGen.incrementAndGet()
        val capturedRev = WalkmanController.state.value.playlistRevision
        playJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)

        playJob = scope.launch {
            fun stillValid(): Boolean {
                val cur = WalkmanController.state.value
                return isActive &&
                    !isServiceDestroyed &&
                    loopGen.get() == myGen &&
                    cur.isPlaying &&
                    cur.playlistRevision == capturedRev
            }

            while (stillValid()) {
                val snap = WalkmanController.state.value
                val card = snap.currentCard ?: break

                // Refresh bounded PARTIAL_WAKE_LOCK per word so long sessions never expire mid-listening
                acquireWakeLock()
                updateMediaSessionState()
                updateNotification()

                // 1. Read EVERY distinct pronunciation directly by IPA (zero "to" or "a"!)
                val prons = card.effectivePronunciations().ifEmpty {
                    listOf(com.beizeng.wordapp.model.PronunciationEntry(phonetic = ""))
                }
                for (pi in prons.indices) {
                    if (!stillValid()) return@launch
                    val pron = prons[pi]
                    val posLabel = pron.pos?.let { " $it" }.orEmpty()
                    WalkmanController.mutate { it.copy(activePronIndex = pi, activeExampleIndex = 0) }
                    val repeats = WalkmanController.state.value.wordRepeats
                    for (r in 1..repeats) {
                        if (!stillValid()) return@launch
                        WalkmanController.mutate {
                            it.copy(
                                stageLabel = if (prons.size > 1) {
                                    "朗读读音 ${pi + 1}/${prons.size}$posLabel ($r/$repeats)"
                                } else {
                                    "朗读单词 ($r/$repeats)"
                                }
                            )
                        }
                        val res = speechEngine.speakPronunciationAndWait(
                            word = card.word,
                            pron = pron,
                            rateOverride = WalkmanController.state.value.rate,
                            owner = AudioOwner.RADIO,
                        )
                        if (res !is PlaybackResult.Completed) {
                            handlePlaybackStop(res, myGen)
                            return@launch
                        }
                        if (!stillValid()) return@launch
                        delay(420L)
                    }
                }
                if (!stillValid()) return@launch
                WalkmanController.mutate { it.copy(activePronIndex = null) }

                // Optional P2 "先想后听" recall pause before example
                if (WalkmanController.state.value.recallPauseBeforeExample) {
                    WalkmanController.mutate { it.copy(stageLabel = "回忆释义中...") }
                    delay((WalkmanController.state.value.pauseSec * 1000f).toLong().coerceIn(1000L, 3500L))
                    if (!stillValid()) return@launch
                }

                // 2. Read ALL bilingual English examples sequentially
                val examples = card.effectiveExamples()
                if (WalkmanController.state.value.readExample && examples.isNotEmpty()) {
                    for (ei in examples.indices) {
                        if (!stillValid()) return@launch
                        WalkmanController.mutate {
                            it.copy(
                                activeExampleIndex = ei,
                                stageLabel = if (examples.size > 1) {
                                    "朗读例句 (${ei + 1}/${examples.size})"
                                } else {
                                    "朗读语境例句"
                                }
                            )
                        }
                        val res = speechEngine.speakSentenceAndWait(
                            sentence = examples[ei].en,
                            rateOverride = WalkmanController.state.value.rate,
                            owner = AudioOwner.RADIO,
                        )
                        if (res !is PlaybackResult.Completed) {
                            handlePlaybackStop(res, myGen)
                            return@launch
                        }
                        if (!stillValid()) return@launch
                        if (ei + 1 < examples.size) delay(420L)
                    }
                }

                // 3. Memory pause before advancing
                if (!stillValid()) return@launch
                WalkmanController.mutate { it.copy(stageLabel = "记忆停顿中...") }
                val pauseMs = (WalkmanController.state.value.pauseSec * 1000f).toLong().coerceAtLeast(400L)
                delay(pauseMs)

                // 4. Advance ONLY if unbroken
                if (!stillValid()) return@launch
                val latest = WalkmanController.state.value
                if (latest.currentIndex + 1 < latest.playlist.size) {
                    WalkmanController.mutate {
                        it.copy(currentIndex = latest.currentIndex + 1, activeExampleIndex = 0)
                    }
                } else if (latest.loop) {
                    WalkmanController.mutate { it.copy(currentIndex = 0, activeExampleIndex = 0) }
                } else {
                    withContext(Dispatchers.Main) {
                        if (!isServiceDestroyed) pausePlayback("列表已全部播放完毕")
                    }
                    break
                }
            }
        }
    }

    private suspend fun handlePlaybackStop(result: PlaybackResult, expectedGen: Long) {
        if (loopGen.get() != expectedGen || isServiceDestroyed) return
        val reason = when (result) {
            PlaybackResult.FocusDenied -> "未能获取音频焦点，已暂停"
            PlaybackResult.RouteLost -> "耳机已断开，已自动暂停"
            PlaybackResult.TimedOut -> "播放超时，已暂停"
            is PlaybackResult.Failed -> "离线语音合成异常，已暂停"
            PlaybackResult.Interrupted -> return
            PlaybackResult.Completed -> return
        }
        withContext(Dispatchers.Main) {
            if (!isServiceDestroyed && loopGen.get() == expectedGen && WalkmanController.state.value.isPlaying) {
                pausePlayback(reason)
            }
        }
    }

    private fun acquireWakeLock() {
        synchronized(wakeLockLock) {
            runCatching {
                val wl = wakeLock ?: (getSystemService(Context.POWER_SERVICE) as PowerManager)
                    .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BeizengWordApp:WalkmanRadio")
                    .apply { setReferenceCounted(false) }
                    .also { wakeLock = it }
                wl.acquire(WAKE_LOCK_TIMEOUT_MS)
            }
        }
    }

    private fun releaseWakeLock() {
        synchronized(wakeLockLock) {
            runCatching {
                wakeLock?.let { wl ->
                    if (wl.isHeld) wl.release()
                }
            }
        }
    }

    private fun startForegroundCompat(notification: Notification): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                startForeground(
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            isInForeground = true
            hasPostedNotification = true
            true
        } catch (e: Exception) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && e is ForegroundServiceStartNotAllowedException) {
                Log.w("WalkmanRadio", "ForegroundServiceStartNotAllowedException: ${e.message}")
            } else {
                Log.e("WalkmanRadio", "startForeground failed: ${e.message}", e)
            }
            isInForeground = false
            false
        }
    }

    private fun updateMediaSessionState() {
        if (isServiceDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            scope.launch(Dispatchers.Main) { updateMediaSessionStateOnMain() }
        } else {
            updateMediaSessionStateOnMain()
        }
    }

    private fun updateMediaSessionStateOnMain() {
        if (isServiceDestroyed) return
        val session = mediaSession ?: return
        val st = WalkmanController.state.value
        val card = st.currentCard
        session.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, card?.word ?: "倍增词典电台")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, card?.meaning ?: st.title)
                .build()
        )
        val stateCode = if (st.isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        session.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(
                    PlaybackStateCompat.ACTION_PLAY or
                        PlaybackStateCompat.ACTION_PAUSE or
                        PlaybackStateCompat.ACTION_PLAY_PAUSE or
                        PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
                        PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
                        PlaybackStateCompat.ACTION_STOP
                )
                .setState(stateCode, PlaybackStateCompat.PLAYBACK_POSITION_UNKNOWN, 1.0f)
                .build()
        )
    }

    private fun updateNotification() {
        if (isServiceDestroyed) return
        if (Looper.myLooper() != Looper.getMainLooper()) {
            scope.launch(Dispatchers.Main) { updateNotificationOnMain() }
        } else {
            updateNotificationOnMain()
        }
    }

    private fun updateNotificationOnMain() {
        if (isServiceDestroyed) return
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.notify(NOTIFICATION_ID, buildNotification())
            hasPostedNotification = true
        }
    }

    private fun buildNotification(): Notification {
        val st = WalkmanController.state.value
        val card = st.currentCard
        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        // P0-05: minSdk is 26 (Android 8.0+), so ALWAYS use getForegroundService for notification
        // actions so tapping Play/Toggle/Next/Prev/Stop from lock screen on Android 12-15 never
        // crashes with BackgroundServiceStartNotAllowedException.
        fun actionPi(action: String, code: Int): PendingIntent =
            PendingIntent.getForegroundService(
                this,
                code,
                Intent(this, WalkmanRadioService::class.java)
                    .setAction(action)
                    .putExtra(EXTRA_FROM_FGS, true),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
            )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle(card?.word ?: "随身磨耳朵电台")
            .setContentText(card?.meaning ?: st.stageLabel)
            .setSubText("${st.currentIndex + 1}/${st.playlist.size.coerceAtLeast(1)} · ${st.stageLabel}")
            .setContentIntent(openAppIntent)
            .setOngoing(st.isPlaying)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .addAction(android.R.drawable.ic_media_previous, "上一词", actionPi(ACTION_PREV, 1))
            .addAction(
                if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play,
                if (st.isPlaying) "暂停" else "播放",
                actionPi(ACTION_TOGGLE, 2)
            )
            .addAction(android.R.drawable.ic_media_next, "下一词", actionPi(ACTION_NEXT, 3))
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "关闭", actionPi(ACTION_STOP, 4))
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession?.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun createNotificationChannel() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val channel = NotificationChannel(
            CHANNEL_ID,
            "随身磨耳朵电台",
            NotificationManager.IMPORTANCE_LOW
        ).apply {
            description = "锁屏与蓝牙耳机离线背单词语音电台"
            setShowBadge(false)
        }
        nm.createNotificationChannel(channel)
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        isServiceDestroyed = true
        speechEngine.setRadioPreemptListenerWithReason(null)
        speechEngine.stopAll(AudioOwner.RADIO)
        speechEngine.player.abandonRadioFocus()
        releaseWakeLock()
        playlistObserverJob?.cancel()
        playJob?.cancel()
        sleepJob?.cancel()
        if (WalkmanController.state.value.isPlaying) {
            WalkmanController.mutate { it.copy(isPlaying = false, activePronIndex = null) }
        }
        mediaSession?.isActive = false
        mediaSession?.release()
        mediaSession = null
        scope.cancel()
        super.onDestroy()
    }
}
