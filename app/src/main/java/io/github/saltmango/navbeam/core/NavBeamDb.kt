package io.github.saltmango.navbeam.core

import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.UUID

/**
 * On-device SQLite schema owner and transaction helper.
 *
 * Feature-specific queries live in `nav/data/SavedPlaceStore.kt`, `nav/data/SavedRouteStore.kt`,
 * and `rides/RideStore.kt`. All calls are synchronous; callers execute them off the Main thread.
 */
class NavBeamDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, "navbeam.db", null, 11) {

    companion object {
        @Volatile private var instance: NavBeamDb? = null

        fun get(context: Context): NavBeamDb =
            instance ?: synchronized(this) {
                instance ?: NavBeamDb(context).also { instance = it }
            }

        fun newSid(): String = UUID.randomUUID().toString()

        private const val CREATE_SAVED_ROUTE =
            """CREATE TABLE IF NOT EXISTS saved_route(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 sid TEXT NOT NULL DEFAULT '',
                 name TEXT NOT NULL,
                 from_name TEXT NOT NULL DEFAULT '',
                 to_name TEXT NOT NULL DEFAULT '',
                 from_lat REAL NOT NULL,
                 from_lng REAL NOT NULL,
                 to_lat REAL NOT NULL,
                 to_lng REAL NOT NULL,
                 distance_m REAL NOT NULL,
                 duration_s REAL NOT NULL,
                 route_json TEXT NOT NULL,
                 return_route_json TEXT NOT NULL DEFAULT '',
                 is_downloaded INTEGER DEFAULT 1,
                 created_ms INTEGER NOT NULL)"""

        private const val CREATE_SAVED_JOURNEY_MAP =
            """CREATE TABLE IF NOT EXISTS saved_journey_map(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 sid TEXT NOT NULL UNIQUE,
                 title TEXT NOT NULL,
                 notes TEXT NOT NULL DEFAULT '',
                 start_ms INTEGER NOT NULL,
                 end_ms INTEGER NOT NULL,
                 distance_m REAL NOT NULL,
                 duration_s INTEGER NOT NULL,
                 moving_duration_s INTEGER NOT NULL DEFAULT 0,
                 avg_speed REAL NOT NULL,
                 max_speed REAL NOT NULL,
                 elevation_gain_m REAL,
                 track TEXT NOT NULL DEFAULT '',
                 samples_json TEXT NOT NULL DEFAULT '',
                 start_lat REAL NOT NULL DEFAULT 0,
                 start_lng REAL NOT NULL DEFAULT 0,
                 end_lat REAL NOT NULL DEFAULT 0,
                 end_lng REAL NOT NULL DEFAULT 0,
                 start_location TEXT,
                 end_location TEXT,
                 image_file TEXT NOT NULL DEFAULT '',
                 style TEXT NOT NULL DEFAULT 'DARK',
                 route_color INTEGER NOT NULL DEFAULT -13058568,
                 point_count INTEGER NOT NULL DEFAULT 0)"""

        private const val CREATE_RIDE =
            """CREATE TABLE IF NOT EXISTS ride(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 sid TEXT NOT NULL DEFAULT '',
                 start_ms INTEGER NOT NULL,
                 end_ms INTEGER NOT NULL,
                 distance_m REAL NOT NULL,
                 duration_s INTEGER NOT NULL,
                 avg_speed REAL NOT NULL,
                 max_speed REAL NOT NULL,
                 track TEXT NOT NULL DEFAULT '',
                 start_lat REAL NOT NULL DEFAULT 0,
                 start_lng REAL NOT NULL DEFAULT 0,
                 end_lat REAL NOT NULL DEFAULT 0,
                 end_lng REAL NOT NULL DEFAULT 0,
                 start_location TEXT,
                 destination_name TEXT,
                 stops TEXT,
                 start_battery INTEGER DEFAULT -1,
                 end_battery INTEGER DEFAULT -1,
                 battery_used INTEGER DEFAULT 0,
                 battery_used_per_min REAL DEFAULT 0.0,
                 start_battery_temp REAL DEFAULT 0.0,
                 end_battery_temp REAL DEFAULT 0.0,
                 thermal_throttled INTEGER DEFAULT 0,
                 reconnect_count INTEGER DEFAULT 0,
                 gps_accuracy_avg REAL DEFAULT 0.0,
                 gps_fix_count INTEGER DEFAULT 0,
                 gps_interval_avg_ms INTEGER DEFAULT 0,
                 gps_drops_count INTEGER DEFAULT 0,
                 recalc_count INTEGER DEFAULT 0,
                 avg_fps REAL DEFAULT 0.0,
                 skipped_frames INTEGER DEFAULT 0,
                 total_bytes_sent INTEGER DEFAULT 0,
                 avg_bitrate_kbps REAL DEFAULT 0.0,
                 avg_encode_time_ms REAL DEFAULT 0.0,
                 avg_network_latency_ms REAL DEFAULT 0.0,
                 encoder_mode TEXT DEFAULT '',
                 nav_mode TEXT DEFAULT '',
                 stream_quality TEXT DEFAULT '',
                 device_model TEXT DEFAULT '',
                 android_version TEXT DEFAULT '')"""
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE saved_location(
                 id INTEGER PRIMARY KEY AUTOINCREMENT,
                 sid TEXT NOT NULL DEFAULT '',
                 name TEXT NOT NULL,
                 lat REAL NOT NULL,
                 lng REAL NOT NULL,
                 note TEXT NOT NULL DEFAULT '',
                 created_ms INTEGER NOT NULL)"""
        )
        db.execSQL(CREATE_RIDE)
        db.execSQL(CREATE_SAVED_ROUTE)
        db.execSQL(CREATE_SAVED_JOURNEY_MAP)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.runInTx {
            if (oldVersion < 2) {
                execSQL(
                    """CREATE TABLE IF NOT EXISTS saved_location(
                         id INTEGER PRIMARY KEY AUTOINCREMENT,
                         name TEXT NOT NULL, lat REAL NOT NULL, lng REAL NOT NULL,
                         note TEXT NOT NULL DEFAULT '', created_ms INTEGER NOT NULL)"""
                )
            }
            if (oldVersion < 3) {
                if (!hasColumn(this, "saved_location", "sid")) {
                    execSQL("ALTER TABLE saved_location ADD COLUMN sid TEXT NOT NULL DEFAULT ''")
                }
                execSQL(
                    "UPDATE saved_location SET sid = lower(hex(randomblob(16))) WHERE sid IS NULL OR sid = ''"
                )
            }
            if (oldVersion < 4) execSQL(CREATE_RIDE)

            if (oldVersion < 9) {
                val cols = listOf(
                    "start_location" to "TEXT",
                    "destination_name" to "TEXT",
                    "stops" to "TEXT",
                    "start_battery" to "INTEGER DEFAULT -1",
                    "end_battery" to "INTEGER DEFAULT -1",
                    "battery_used" to "INTEGER DEFAULT 0",
                    "battery_used_per_min" to "REAL DEFAULT 0.0",
                    "start_battery_temp" to "REAL DEFAULT 0.0",
                    "end_battery_temp" to "REAL DEFAULT 0.0",
                    "thermal_throttled" to "INTEGER DEFAULT 0",
                    "reconnect_count" to "INTEGER DEFAULT 0",
                    "gps_accuracy_avg" to "REAL DEFAULT 0.0",
                    "gps_fix_count" to "INTEGER DEFAULT 0",
                    "gps_interval_avg_ms" to "INTEGER DEFAULT 0",
                    "gps_drops_count" to "INTEGER DEFAULT 0",
                    "recalc_count" to "INTEGER DEFAULT 0",
                    "avg_fps" to "REAL DEFAULT 0.0",
                    "skipped_frames" to "INTEGER DEFAULT 0",
                    "total_bytes_sent" to "INTEGER DEFAULT 0",
                    "avg_bitrate_kbps" to "REAL DEFAULT 0.0",
                    "avg_encode_time_ms" to "REAL DEFAULT 0.0",
                    "avg_network_latency_ms" to "REAL DEFAULT 0.0",
                    "encoder_mode" to "TEXT DEFAULT ''",
                    "nav_mode" to "TEXT DEFAULT ''",
                    "stream_quality" to "TEXT DEFAULT ''",
                    "device_model" to "TEXT DEFAULT ''",
                    "android_version" to "TEXT DEFAULT ''",
                )
                for ((colName, colDef) in cols) {
                    if (!hasColumn(this, "ride", colName)) {
                        execSQL("ALTER TABLE ride ADD COLUMN $colName $colDef")
                    }
                }
            }
            if (oldVersion < 10) execSQL(CREATE_SAVED_ROUTE)
            if (oldVersion < 11) execSQL(CREATE_SAVED_JOURNEY_MAP)
        }
    }

    inline fun <T> inTransaction(block: SQLiteDatabase.() -> T): T {
        val sql = writableDatabase
        sql.beginTransaction()
        return try {
            val result = sql.block()
            sql.setTransactionSuccessful()
            result
        } finally {
            sql.endTransaction()
        }
    }

    private inline fun SQLiteDatabase.runInTx(block: SQLiteDatabase.() -> Unit) {
        beginTransaction()
        try {
            block()
            setTransactionSuccessful()
        } finally {
            endTransaction()
        }
    }

    private fun hasColumn(db: SQLiteDatabase, table: String, column: String): Boolean {
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0 && c.getString(nameIdx) == column) return true
            }
        }
        return false
    }
}
