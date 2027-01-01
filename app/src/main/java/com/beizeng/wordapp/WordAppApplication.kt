package com.beizeng.wordapp

import android.app.Application
import com.beizeng.wordapp.audio.SpeechEngine
import com.beizeng.wordapp.data.SettingsRepository
import com.beizeng.wordapp.data.WordRepository
import com.beizeng.wordapp.data.db.AppDatabase

class WordAppApplication : Application() {

    val database: AppDatabase by lazy { AppDatabase.getInstance(this) }
    val settingsRepo: SettingsRepository by lazy { SettingsRepository(this) }
    val repository: WordRepository by lazy { WordRepository(this, database, settingsRepo) }

    private val speechEngineDelegate = lazy { SpeechEngine(this) }
    val speechEngine: SpeechEngine by speechEngineDelegate

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= TRIM_MEMORY_UI_HIDDEN && speechEngineDelegate.isInitialized()) {
            speechEngine.piper.trimMemory()
        }
    }

    override fun onTerminate() {
        if (speechEngineDelegate.isInitialized()) {
            speechEngine.release()
        }
        super.onTerminate()
    }
}
