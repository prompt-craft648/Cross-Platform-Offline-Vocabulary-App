package com.beizeng.wordapp.data.db

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        WordBookEntity::class,
        WordCardEntity::class,
        DailyLogEntity::class,
        StudySessionEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class AppDatabase : RoomDatabase() {
    abstract fun wordDao(): WordDao

    companion object {
        @Volatile
        private var INSTANCE: AppDatabase? = null

        /**
         * Explicit non-destructive v1 -> v2 migration (P1-09):
         * Adds 4 composite indexes on `words` and creates `study_sessions` table
         * while preserving 100% of existing user books, words, and daily logs.
         */
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(db: SupportSQLiteDatabase) {
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_words_bookId_createdAt_id` ON `words` (`bookId`, `createdAt`, `id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_words_bookId_status_createdAt_id` ON `words` (`bookId`, `status`, `createdAt`, `id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_words_nextReviewDate_intervalDays_id` ON `words` (`nextReviewDate`, `intervalDays`, `id`)")
                db.execSQL("CREATE INDEX IF NOT EXISTS `index_words_bookId_nextReviewDate_intervalDays_id` ON `words` (`bookId`, `nextReviewDate`, `intervalDays`, `id`)")
                db.execSQL(
                    """
                    CREATE TABLE IF NOT EXISTS `study_sessions` (
                        `sessionKey` TEXT NOT NULL,
                        `bookId` TEXT,
                        `scope` TEXT NOT NULL,
                        `dateKey` TEXT NOT NULL,
                        `initialCount` INTEGER NOT NULL,
                        `completedCount` INTEGER NOT NULL,
                        `itemsJson` TEXT NOT NULL,
                        `missedWordIdsJson` TEXT NOT NULL,
                        `startedAt` INTEGER NOT NULL,
                        `updatedAt` INTEGER NOT NULL,
                        PRIMARY KEY(`sessionKey`)
                    )
                    """.trimIndent()
                )
            }
        }

        fun getInstance(context: Context): AppDatabase {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: Room.databaseBuilder(
                    context.applicationContext,
                    AppDatabase::class.java,
                    "beizeng_word_app.db"
                )
                    .addMigrations(MIGRATION_1_2)
                    .build()
                    .also { INSTANCE = it }
            }
        }
    }
}
