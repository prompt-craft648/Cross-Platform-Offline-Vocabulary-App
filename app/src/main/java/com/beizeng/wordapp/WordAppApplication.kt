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
    val speechEngine: SpeechEngine by lazy { SpeechEngine(this) }

    override fun onTerminate() {
        speechEngine.release()
        super.onTerminate()
    }
}
