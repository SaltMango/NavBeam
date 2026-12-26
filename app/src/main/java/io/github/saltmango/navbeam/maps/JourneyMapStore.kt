package io.github.saltmango.navbeam.maps

import android.content.ContentValues
import android.database.Cursor
import io.github.saltmango.navbeam.core.NavBeamDb

interface JourneyMapStore {
    fun list(): List<JourneyMap>
    fun getBySid(sid: String): JourneyMap?
    fun upsert(map: JourneyMap)
    fun updateMeta(
        sid: String,
        title: String,
        notes: String,
        style: JourneyMapStyle,
        routeColorArgb: Int,
    ): Int
    fun deleteBySid(sid: String): Int
}

/** SQLite store for saved journey maps (`saved_journey_map` table). */
class SqliteJourneyMapStore(private val db: NavBeamDb) : JourneyMapStore {

    override fun list(): List<JourneyMap> {
        val out = ArrayList<JourneyMap>()
        db.readableDatabase.rawQuery(
            "SELECT $SELECT_COLUMNS FROM saved_journey_map ORDER BY start_ms DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) out.add(c.toJourneyMap())
        }
        return out
    }

    override fun getBySid(sid: String): JourneyMap? =
        db.readableDatabase.rawQuery(
            "SELECT $SELECT_COLUMNS FROM saved_journey_map WHERE sid=?",
            arrayOf(sid),
        ).use { c ->
            if (c.moveToNext()) c.toJourneyMap() else null
        }

    override fun upsert(map: JourneyMap) {
        val cv = ContentValues().apply {
            put("sid", map.sid)
            put("title", map.title)
            put("notes", map.notes)
            put("start_ms", map.startMs)
            put("end_ms", map.endMs)
            put("distance_m", map.distanceMeters)
            put("duration_s", map.durationSec)
            put("moving_duration_s", map.movingDurationSec)
            put("avg_speed", map.avgSpeedMps)
            put("max_speed", map.maxSpeedMps)
            if (map.elevationGainM != null) put("elevation_gain_m", map.elevationGainM) else putNull("elevation_gain_m")
            put("track", map.trackPolyline)
            put("samples_json", map.samplesJson)
            put("start_lat", map.startLat)
            put("start_lng", map.startLng)
            put("end_lat", map.endLat)
            put("end_lng", map.endLng)
            put("start_location", map.startLocationName)
            put("end_location", map.endLocationName)
            put("image_file", map.imageFileName)
            put("style", map.style.name)
            put("route_color", map.routeColorArgb)
            put("point_count", map.pointCount)
        }
        db.inTransaction {
            if (update("saved_journey_map", cv, "sid=?", arrayOf(map.sid)) == 0) {
                insert("saved_journey_map", null, cv)
            }
        }
    }

    override fun updateMeta(
        sid: String,
        title: String,
        notes: String,
        style: JourneyMapStyle,
        routeColorArgb: Int,
    ): Int {
        val cv = ContentValues().apply {
            put("title", title)
            put("notes", notes)
            put("style", style.name)
            put("route_color", routeColorArgb)
        }
        return db.inTransaction {
            update("saved_journey_map", cv, "sid=?", arrayOf(sid))
        }
    }

    override fun deleteBySid(sid: String): Int =
        db.inTransaction {
            delete("saved_journey_map", "sid=?", arrayOf(sid))
        }

    private fun Cursor.toJourneyMap(): JourneyMap = JourneyMap(
        id = getLong(0),
        sid = getString(1),
        title = getString(2) ?: "Journey",
        notes = getString(3) ?: "",
        startMs = getLong(4),
        endMs = getLong(5),
        distanceMeters = getDouble(6),
        durationSec = getLong(7),
        movingDurationSec = getLong(8),
        avgSpeedMps = getDouble(9),
        maxSpeedMps = getDouble(10),
        elevationGainM = if (isNull(11)) null else getDouble(11),
        trackPolyline = getString(12) ?: "",
        samplesJson = getString(13) ?: "",
        startLat = getDouble(14),
        startLng = getDouble(15),
        endLat = getDouble(16),
        endLng = getDouble(17),
        startLocationName = getString(18),
        endLocationName = getString(19),
        imageFileName = getString(20) ?: "",
        style = JourneyMapStyle.fromPref(getString(21)),
        routeColorArgb = getInt(22),
        pointCount = getInt(23),
    )

    companion object {
        private const val SELECT_COLUMNS =
            "id,sid,title,notes,start_ms,end_ms,distance_m,duration_s,moving_duration_s," +
                "avg_speed,max_speed,elevation_gain_m,track,samples_json," +
                "start_lat,start_lng,end_lat,end_lng,start_location,end_location," +
                "image_file,style,route_color,point_count"
    }
}
