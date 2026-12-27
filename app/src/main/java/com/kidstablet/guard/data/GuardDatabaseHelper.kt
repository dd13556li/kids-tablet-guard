package com.kidstablet.guard.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import com.kidstablet.guard.core.model.BlockReason

data class BlockEventRecord(
    val id: Long,
    val timestampMs: Long,
    val epochDay: Long,
    val packageName: String,
    val appLabel: String,
    val reason: BlockReason,
    val message: String
)

data class DailyUsageRecord(
    val epochDay: Long,
    val packageName: String,
    val appLabel: String,
    val totalSeconds: Int,
    val usedSessions: Int
)

class GuardDatabaseHelper(context: Context) :
    SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "kids_tablet_guard.db"
        private const val DB_VERSION = 1

        private const val TABLE_BLOCK_EVENTS = "block_events"
        private const val TABLE_DAILY_USAGE = "daily_usage"
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE $TABLE_BLOCK_EVENTS (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                timestamp_ms INTEGER NOT NULL,
                epoch_day INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                reason TEXT NOT NULL,
                message TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_block_events_day ON $TABLE_BLOCK_EVENTS(epoch_day, timestamp_ms DESC)")

        db.execSQL(
            """
            CREATE TABLE $TABLE_DAILY_USAGE (
                epoch_day INTEGER NOT NULL,
                package_name TEXT NOT NULL,
                app_label TEXT NOT NULL,
                total_seconds INTEGER NOT NULL,
                used_sessions INTEGER NOT NULL,
                PRIMARY KEY (epoch_day, package_name)
            )
            """.trimIndent()
        )
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Initial schema v1
    }

    fun insertBlockEvent(
        timestampMs: Long,
        epochDay: Long,
        packageName: String,
        appLabel: String,
        reason: BlockReason,
        message: String
    ) {
        val values = ContentValues().apply {
            put("timestamp_ms", timestampMs)
            put("epoch_day", epochDay)
            put("package_name", packageName)
            put("app_label", appLabel)
            put("reason", reason.name)
            put("message", message)
        }
        writableDatabase.insert(TABLE_BLOCK_EVENTS, null, values)
        // Keep last 500 events to avoid unbounded growth
        writableDatabase.execSQL(
            """
            DELETE FROM $TABLE_BLOCK_EVENTS
            WHERE id NOT IN (SELECT id FROM $TABLE_BLOCK_EVENTS ORDER BY timestamp_ms DESC LIMIT 500)
            """.trimIndent()
        )
    }

    fun getBlockEventsForDay(epochDay: Long, limit: Int = 100): List<BlockEventRecord> {
        val list = mutableListOf<BlockEventRecord>()
        readableDatabase.query(
            TABLE_BLOCK_EVENTS,
            null,
            "epoch_day = ?",
            arrayOf(epochDay.toString()),
            null,
            null,
            "timestamp_ms DESC",
            limit.toString()
        ).use { cursor ->
            while (cursor.moveToNext()) {
                val reasonName = cursor.getString(cursor.getColumnIndexOrThrow("reason"))
                val reason = runCatching { BlockReason.valueOf(reasonName) }
                    .getOrDefault(BlockReason.NOT_ALLOWED)
                list.add(
                    BlockEventRecord(
                        id = cursor.getLong(cursor.getColumnIndexOrThrow("id")),
                        timestampMs = cursor.getLong(cursor.getColumnIndexOrThrow("timestamp_ms")),
                        epochDay = cursor.getLong(cursor.getColumnIndexOrThrow("epoch_day")),
                        packageName = cursor.getString(cursor.getColumnIndexOrThrow("package_name")),
                        appLabel = cursor.getString(cursor.getColumnIndexOrThrow("app_label")),
                        reason = reason,
                        message = cursor.getString(cursor.getColumnIndexOrThrow("message"))
                    )
                )
            }
        }
        return list
    }

    fun upsertDailyUsage(
        epochDay: Long,
        packageName: String,
        appLabel: String,
        totalSeconds: Int,
        usedSessions: Int
    ) {
        val values = ContentValues().apply {
            put("epoch_day", epochDay)
            put("package_name", packageName)
            put("app_label", appLabel)
            put("total_seconds", totalSeconds)
            put("used_sessions", usedSessions)
        }
        writableDatabase.insertWithOnConflict(
            TABLE_DAILY_USAGE,
            null,
            values,
            SQLiteDatabase.CONFLICT_REPLACE
        )
    }

    fun getDailyUsageForDay(epochDay: Long): List<DailyUsageRecord> {
        val list = mutableListOf<DailyUsageRecord>()
        readableDatabase.query(
            TABLE_DAILY_USAGE,
            null,
            "epoch_day = ?",
            arrayOf(epochDay.toString()),
            null,
            null,
            "total_seconds DESC"
        ).use { cursor ->
            while (cursor.moveToNext()) {
                list.add(
                    DailyUsageRecord(
                        epochDay = cursor.getLong(cursor.getColumnIndexOrThrow("epoch_day")),
                        packageName = cursor.getString(cursor.getColumnIndexOrThrow("package_name")),
                        appLabel = cursor.getString(cursor.getColumnIndexOrThrow("app_label")),
                        totalSeconds = cursor.getInt(cursor.getColumnIndexOrThrow("total_seconds")),
                        usedSessions = cursor.getInt(cursor.getColumnIndexOrThrow("used_sessions"))
                    )
                )
            }
        }
        return list
    }
}
