package io.github.saltmango.navbeam.nav.data

import android.content.ContentValues
import io.github.saltmango.navbeam.core.NavBeamDb

/** A complete road route snapshot saved locally for offline navigation. */
data class SavedRoute(
    val id: Long = 0,
    val name: String,
    val fromName: String,
    val toName: String,
    val fromLat: Double,
    val fromLng: Double,
    val toLat: Double,
    val toLng: Double,
    val distanceMeters: Double,
    val durationSeconds: Double,
    val routeJson: String,
    val returnRouteJson: String = "",
    val isDownloaded: Boolean = true,
    val createdMs: Long = System.currentTimeMillis(),
    val sid: String = "",
)

interface SavedRouteStore {
    fun savedRoutes(): List<SavedRoute>
    fun upsertSavedRoute(r: SavedRoute)
    fun deleteSavedRouteBySid(sid: String): Int
}

/** SQLite store for offline saved routes (`saved_route` table). */
class SqliteSavedRouteStore(private val db: NavBeamDb) : SavedRouteStore {

    override fun savedRoutes(): List<SavedRoute> {
        val out = ArrayList<SavedRoute>()
        db.readableDatabase.rawQuery(
            "SELECT id,sid,name,from_name,to_name,from_lat,from_lng,to_lat,to_lng," +
                "distance_m,duration_s,route_json,return_route_json,is_downloaded,created_ms " +
                "FROM saved_route ORDER BY created_ms DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    SavedRoute(
                        id = c.getLong(0),
                        sid = c.getString(1),
                        name = c.getString(2),
                        fromName = c.getString(3),
                        toName = c.getString(4),
                        fromLat = c.getDouble(5),
                        fromLng = c.getDouble(6),
                        toLat = c.getDouble(7),
                        toLng = c.getDouble(8),
                        distanceMeters = c.getDouble(9),
                        durationSeconds = c.getDouble(10),
                        routeJson = c.getString(11) ?: "",
                        returnRouteJson = c.getString(12) ?: "",
                        isDownloaded = c.getInt(13) != 0,
                        createdMs = c.getLong(14),
                    )
                )
            }
        }
        return out
    }

    override fun upsertSavedRoute(r: SavedRoute) {
        val cv = ContentValues().apply {
            put("sid", r.sid)
            put("name", r.name)
            put("from_name", r.fromName)
            put("to_name", r.toName)
            put("from_lat", r.fromLat)
            put("from_lng", r.fromLng)
            put("to_lat", r.toLat)
            put("to_lng", r.toLng)
            put("distance_m", r.distanceMeters)
            put("duration_s", r.durationSeconds)
            put("route_json", r.routeJson)
            put("return_route_json", r.returnRouteJson)
            put("is_downloaded", if (r.isDownloaded) 1 else 0)
            put("created_ms", r.createdMs)
        }
        db.inTransaction {
            if (update("saved_route", cv, "sid=?", arrayOf(r.sid)) == 0) {
                insert("saved_route", null, cv)
            }
        }
    }

    override fun deleteSavedRouteBySid(sid: String): Int =
        db.writableDatabase.delete("saved_route", "sid=?", arrayOf(sid))
}
