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
    val pauseSec: Float = 1.5f,
    val rate: Float = 0.95f,
    val shuffle: Boolean = false,
    val loop: Boolean = true,
    val sleepRemainingSec: Int = 0,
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
                stageLabel = if (list.isEmpty()) "该分类暂无可播单词" else "就绪 · 点击播放开始离线磨耳朵",
            )
        }
    }

    fun updateOptions(
        wordRepeats: Int? = null,
        readExample: Boolean? = null,
        pauseSec: Float? = null,
        rate: Float? = null,
        shuffle: Boolean? = null,
        loop: Boolean? = null,
        sleepMinutes: Int? = null,
    ) {
        _state.update { cur ->
            val nextShuffle = shuffle ?: cur.shuffle
            val nextList = if (shuffle != null && shuffle != cur.shuffle) {
                if (nextShuffle) originalList.shuffled() else originalList
            } else cur.playlist
            cur.copy(
                playlist = nextList,
                currentIndex = if (shuffle != null && shuffle != cur.shuffle) 0 else cur.currentIndex,
                wordRepeats = wordRepeats ?: cur.wordRepeats,
                readExample = readExample ?: cur.readExample,
                pauseSec = pauseSec ?: cur.pauseSec,
                rate = rate ?: cur.rate,
                shuffle = nextShuffle,
                loop = loop ?: cur.loop,
                sleepRemainingSec = sleepMinutes?.let { it * 60 } ?: cur.sleepRemainingSec,
            )
        }
    }

    internal fun mutate(block: (WalkmanState) -> WalkmanState) {
        _state.update(block)
    }

    fun startOrToggle(context: Context) {
        sendAction(context, WalkmanRadioService.ACTION_TOGGLE)
    }

    fun next(context: Context) {
        sendAction(context, WalkmanRadioService.ACTION_NEXT)
    }

    fun prev(context: Context) {
        sendAction(context, WalkmanRadioService.ACTION_PREV)
    }

    fun stop(context: Context) {
        sendAction(context, WalkmanRadioService.ACTION_STOP)
    }

    private fun sendAction(context: Context, action: String) {
        val intent = Intent(context, WalkmanRadioService::class.java).setAction(action)
        if (action == WalkmanRadioService.ACTION_STOP) {
            context.startService(intent)
        } else {
            ContextCompat.startForegroundService(context, intent)
        }
    }
}

/**
 * Real Android ForegroundService + MediaSessionCompat for lock-screen & Bluetooth Walkman playback.
 * Pronounces every IPA variant of multi-POS words cleanly via Piper Neural Engine (zero "to" / "a")
 * followed by all English example sentences in sequence.
 */
class WalkmanRadioService : Service() {

    companion object {
        const val CHANNEL_ID = "beizeng_walkman_radio"
        const val NOTIFICATION_ID = 1005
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

    private val speechEngine: SpeechEngine
        get() = (application as WordAppApplication).speechEngine

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
        mediaSession = MediaSessionCompat(this, "BeizengWalkman").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() = startPlayback()
                override fun onPause() = pausePlayback()
                override fun onSkipToNext() = skipBy(1)
                override fun onSkipToPrevious() = skipBy(-1)
                override fun onStop() = stopAllAndExit()
            })
            isActive = true
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TOGGLE -> {
                if (WalkmanController.state.value.isPlaying) pausePlayback() else startPlayback()
            }
            ACTION_NEXT -> skipBy(1)
            ACTION_PREV -> skipBy(-1)
            ACTION_STOP -> stopAllAndExit()
        }
        return START_NOT_STICKY
    }

    private fun startPlayback() {
        val st = WalkmanController.state.value
        if (st.playlist.isEmpty()) {
            stopSelf()
            return
        }
        WalkmanController.mutate { it.copy(isPlaying = true) }
        speechEngine.warmUpBluetooth()
        startForegroundCompat(buildNotification())
        startSleepCountdownIfNeeded()
        restartLoop()
    }

    private fun pausePlayback() {
        loopGen.incrementAndGet()
        playJob?.cancel()
        sleepJob?.cancel()
        speechEngine.stopAll()
        WalkmanController.mutate {
            it.copy(isPlaying = false, activePronIndex = null, stageLabel = "已暂停")
        }
        updateMediaSessionState()
        updateNotification()
    }

    private fun skipBy(delta: Int) {
        val st = WalkmanController.state.value
        if (st.playlist.isEmpty()) return
        // Immediately invalidate previous loop & cut audio BEFORE updating index
        loopGen.incrementAndGet()
        playJob?.cancel()
        speechEngine.stopAll()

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
        speechEngine.stopAll()
        speechEngine.player.stopKeepAlive()
        WalkmanController.mutate {
            it.copy(isPlaying = false, activePronIndex = null, stageLabel = "已停止播放")
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startSleepCountdownIfNeeded() {
        sleepJob?.cancel()
        sleepJob = scope.launch {
            while (isActive && WalkmanController.state.value.isPlaying) {
                delay(1000L)
                val rem = WalkmanController.state.value.sleepRemainingSec
                if (rem > 1) {
                    WalkmanController.mutate { it.copy(sleepRemainingSec = rem - 1) }
                } else if (rem == 1) {
                    WalkmanController.mutate { it.copy(sleepRemainingSec = 0) }
                    withContext(Dispatchers.Main) { pausePlayback() }
                    WalkmanController.mutate { it.copy(stageLabel = "定时休眠已到，已自动暂停") }
                    break
                }
            }
        }
    }

    private fun restartLoop() {
        val myGen = loopGen.incrementAndGet()
        playJob?.cancel()
        speechEngine.stopAll()

        playJob = scope.launch {
            fun stillValid() = isActive && loopGen.get() == myGen && WalkmanController.state.value.isPlaying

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
                        val ok = speechEngine.speakPronunciationAndWait(
                            word = card.word,
                            pron = pron,
                            rateOverride = WalkmanController.state.value.rate,
                        )
                        if (!ok || !stillValid()) return@launch
                        delay(420L)
                    }
                }
                if (!stillValid()) return@launch
                WalkmanController.mutate { it.copy(activePronIndex = null) }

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
                        val ok = speechEngine.speakSentenceAndWait(
                            sentence = examples[ei].en,
                            rateOverride = WalkmanController.state.value.rate,
                        )
                        if (!ok || !stillValid()) return@launch
                        if (ei + 1 < examples.size) delay(420L)
                    }
                }

                // 3. Memory pause before advancing
                if (!stillValid()) return@launch
                WalkmanController.mutate { it.copy(stageLabel = "记忆停顿中...") }
                val pauseMs = (WalkmanController.state.value.pauseSec * 1000f).toLong().coerceAtLeast(400L)
                delay(pauseMs)

                // 4. Advance ONLY if still the active unbroken loop generation
                if (!stillValid()) return@launch
                val latest = WalkmanController.state.value
                if (latest.currentIndex + 1 < latest.playlist.size) {
                    WalkmanController.mutate {
                        it.copy(currentIndex = latest.currentIndex + 1, activeExampleIndex = 0)
                    }
                } else if (latest.loop) {
                    WalkmanController.mutate { it.copy(currentIndex = 0, activeExampleIndex = 0) }
                } else {
                    WalkmanController.mutate {
                        it.copy(isPlaying = false, stageLabel = "列表已全部播放完毕")
                    }
                    updateMediaSessionState()
                    updateNotification()
                    break
                }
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
        playJob?.cancel()
        sleepJob?.cancel()
        mediaSession?.release()
        scope.cancel()
        super.onDestroy()
    }
}
