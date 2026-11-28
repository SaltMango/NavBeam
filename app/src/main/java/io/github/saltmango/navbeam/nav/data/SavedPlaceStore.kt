package io.github.saltmango.navbeam.nav.data

import android.content.ContentValues
import io.github.saltmango.navbeam.core.NavBeamDb

/** A destination the rider bookmarked for repeat rides. Persisted in local SQLite. */
data class SavedLocation(
    val id: Long = 0,
    val name: String,
    val lat: Double,
    val lng: Double,
    val note: String = "",
    val createdMs: Long = System.currentTimeMillis(),
    val sid: String = "",
)

interface SavedPlaceStore {
    fun savedLocations(): List<SavedLocation>
    fun upsertSaved(s: SavedLocation)
    fun deleteSavedBySid(sid: String): Int
}

/** SQLite store for bookmarked rider destinations (`saved_location` table). */
class SqliteSavedPlaceStore(private val db: NavBeamDb) : SavedPlaceStore {

    override fun savedLocations(): List<SavedLocation> {
        val out = ArrayList<SavedLocation>()
        db.readableDatabase.rawQuery(
            "SELECT id,sid,name,lat,lng,note,created_ms FROM saved_location ORDER BY created_ms DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    SavedLocation(
                        id = c.getLong(0),
                        sid = c.getString(1),
                        name = c.getString(2),
                        lat = c.getDouble(3),
                        lng = c.getDouble(4),
                        note = c.getString(5) ?: "",
                        createdMs = c.getLong(6),
                    )
                )
            }
        }
        return out
    }

    override fun upsertSaved(s: SavedLocation) {
        val cv = ContentValues().apply {
            put("sid", s.sid)
            put("name", s.name)
            put("lat", s.lat)
            put("lng", s.lng)
            put("note", s.note)
            put("created_ms", s.createdMs)
        }
        db.inTransaction {
            if (update("saved_location", cv, "sid=?", arrayOf(s.sid)) == 0) {
                insert("saved_location", null, cv)
            }
        }
    }

    override fun deleteSavedBySid(sid: String): Int =
        db.writableDatabase.delete("saved_location", "sid=?", arrayOf(sid))
}
