package com.beizeng.wordapp.audio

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
import android.os.SystemClock
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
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

    private var originalList: List<WordCard> = emptyList()

    fun setPlaylist(title: String, words: List<WordCard>, defaultRate: Float) {
        originalList = words
        val cur = _state.value
        val list = if (cur.shuffle) words.shuffled() else words
        _state.update {
            it.copy(
                title = title,
                playlist = list,
                currentIndex = 0,
                activePronIndex = null,
                activeExampleIndex = 0,
                rate = defaultRate,
                playlistRevision = it.playlistRevision + 1,
                stageLabel = if (list.isEmpty()) "该分类暂无可播单词" else "就绪 · 点击播放开始离线磨耳朵",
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
        _state.update { cur ->
            val shuffleChanged = shuffle != null && shuffle != cur.shuffle
            val nextShuffle = shuffle ?: cur.shuffle
            val nextList = if (shuffleChanged) {
                if (nextShuffle) originalList.shuffled() else originalList
            } else cur.playlist
            val nextDeadline = when {
                sleepMinutes == null -> cur.sleepDeadlineElapsedMs
                sleepMinutes <= 0 -> 0L
                else -> SystemClock.elapsedRealtime() + sleepMinutes * 60_000L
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
                sleepRemainingSec = sleepMinutes?.let { (it * 60).coerceAtLeast(0) } ?: cur.sleepRemainingSec,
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
            val intent = Intent(context, WalkmanRadioService::class.java).setAction(WalkmanRadioService.ACTION_PLAY)
            ContextCompat.startForegroundService(context, intent)
        }
    }

    /**
     * P0-08 Fix: When NOT playing, skipping next/prev ONLY updates local cursor in memory
     * (NEVER cold-starts a ForegroundService that wouldn't promote to foreground!).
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
 * Hardened Android ForegroundService + MediaSessionCompat Walkman Radio (P0-08, P1-07, P1-08):
 * - Always calls startForeground() IMMEDIATELY on ACTION_PLAY before any work
 * - Syncs paused state immediately when preempted by Study/Review, audio focus loss, or Bluetooth disconnect
 * - Advances index ONLY on PlaybackResult.Completed
 * - Uses monotonic SystemClock.elapsedRealtime() deadline for drift-free sleep timer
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
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val loopGen = AtomicLong(0L)
    private var playJob: Job? = null
    private var sleepJob: Job? = null
    private var mediaSession: MediaSessionCompat? = null
    private var isInForeground = false

    private val speechEngine: SpeechEngine
        get() = (application as WordAppApplication).speechEngine

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        speechEngine.setRadioPreemptListener {
            scope.launch(Dispatchers.Main) {
                if (WalkmanController.state.value.isPlaying) {
                    pausePlayback("已暂停（被前台学习或系统音频打断）")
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
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action
        // Immediately satisfy Android FGS contract on PLAY/TOGGLE when started via startForegroundService
        if (action == ACTION_PLAY || (action == ACTION_TOGGLE && !WalkmanController.state.value.isPlaying)) {
            startForegroundCompat(buildNotification())
        }
        when (action) {
            ACTION_PLAY -> startPlayback()
            ACTION_PAUSE -> pausePlayback("已暂停")
            ACTION_TOGGLE -> {
                if (WalkmanController.state.value.isPlaying) pausePlayback("已暂停") else startPlayback()
            }
            ACTION_NEXT -> skipBy(1)
            ACTION_PREV -> skipBy(-1)
            ACTION_STOP -> stopAllAndExit()
            else -> if (!isInForeground) stopSelf()
        }
        return START_NOT_STICKY
    }

    private fun startPlayback() {
        val st = WalkmanController.state.value
        if (st.playlist.isEmpty()) {
            stopAllAndExit()
            return
        }
        WalkmanController.mutate { it.copy(isPlaying = true) }
        speechEngine.warmUpBluetooth()
        startForegroundCompat(buildNotification())
        startSleepMonitorIfNeeded()
        restartLoop()
    }

    private fun pausePlayback(reason: String) {
        loopGen.incrementAndGet()
        playJob?.cancel()
        sleepJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)
        WalkmanController.mutate {
            it.copy(isPlaying = false, activePronIndex = null, stageLabel = reason)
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
            updateNotification()
        }
    }

    private fun stopAllAndExit() {
        loopGen.incrementAndGet()
        playJob?.cancel()
        sleepJob?.cancel()
        speechEngine.stopAll(AudioOwner.RADIO)
        speechEngine.player.stopKeepAlive()
        WalkmanController.mutate {
            it.copy(isPlaying = false, activePronIndex = null, stageLabel = "已停止播放")
        }
        if (isInForeground) {
            stopForeground(STOP_FOREGROUND_REMOVE)
            isInForeground = false
        }
        stopSelf()
    }

    private fun startSleepMonitorIfNeeded() {
        sleepJob?.cancel()
        sleepJob = scope.launch {
            while (isActive && WalkmanController.state.value.isPlaying) {
                delay(1000L)
                val deadline = WalkmanController.state.value.sleepDeadlineElapsedMs
                if (deadline > 0L) {
                    val remSec = ((deadline - SystemClock.elapsedRealtime()) / 1000L).toInt()
                    if (remSec <= 0) {
                        WalkmanController.mutate { it.copy(sleepRemainingSec = 0, sleepDeadlineElapsedMs = 0L) }
                        withContext(Dispatchers.Main) { pausePlayback("定时休眠已到，已自动暂停") }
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
                return isActive && loopGen.get() == myGen && cur.isPlaying && cur.playlistRevision == capturedRev
            }

            while (stillValid()) {
                val snap = WalkmanController.state.value
                val card = snap.currentCard ?: break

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
                    withContext(Dispatchers.Main) { pausePlayback("列表已全部播放完毕") }
                    break
                }
            }
        }
    }

    private suspend fun handlePlaybackStop(result: PlaybackResult, expectedGen: Long) {
        if (loopGen.get() != expectedGen) return
        val reason = when (result) {
            PlaybackResult.FocusDenied -> "未能获取音频焦点，已暂停"
            PlaybackResult.RouteLost -> "耳机已断开，已自动暂停"
            PlaybackResult.TimedOut -> "播放超时，已暂停"
            is PlaybackResult.Failed -> "离线语音合成异常，已暂停"
            PlaybackResult.Interrupted -> return
            PlaybackResult.Completed -> return
        }
        withContext(Dispatchers.Main) {
            if (loopGen.get() == expectedGen && WalkmanController.state.value.isPlaying) {
                pausePlayback(reason)
            }
        }
    }

    private fun startForegroundCompat(notification: Notification) {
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
    }

    private fun updateMediaSessionState() {
        val st = WalkmanController.state.value
        val card = st.currentCard
        mediaSession?.setMetadata(
            MediaMetadataCompat.Builder()
                .putString(MediaMetadataCompat.METADATA_KEY_TITLE, card?.word ?: "倍增词典电台")
                .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, card?.meaning ?: st.title)
                .build()
        )
        val stateCode = if (st.isPlaying) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        mediaSession?.setPlaybackState(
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
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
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
        fun actionPi(action: String, code: Int): PendingIntent =
            PendingIntent.getService(
                this,
                code,
                Intent(this, WalkmanRadioService::class.java).setAction(action),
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
        speechEngine.setRadioPreemptListener(null)
        playJob?.cancel()
        sleepJob?.cancel()
        mediaSession?.release()
        scope.cancel()
        super.onDestroy()
    }
}
