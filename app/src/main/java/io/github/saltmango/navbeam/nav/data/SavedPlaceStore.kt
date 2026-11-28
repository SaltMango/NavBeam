package io.github.saltmango.navbeam.nav.data

import android.content.ContentValues
import android.content.Context
import io.github.saltmango.navbeam.core.NavBeamDb
import io.github.saltmango.navbeam.nav.routing.SharedLocation
import org.json.JSONArray
import org.json.JSONObject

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

interface RecentPlaceStore {
    fun recentLocations(): List<SharedLocation>
    fun saveRecentLocations(locations: List<SharedLocation>)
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

/** SharedPreferences-backed persistence for the last 3 recently searched/routed places. */
class SharedPrefsRecentPlaceStore(context: Context) : RecentPlaceStore {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    override fun recentLocations(): List<SharedLocation> {
        val jsonStr = prefs.getString(KEY_RECENTS_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(jsonStr)
            val list = ArrayList<SharedLocation>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                list.add(SharedLocation(obj.getString("name"), obj.getDouble("lat"), obj.getDouble("lng")))
            }
            list
        }.getOrDefault(emptyList())
    }

    override fun saveRecentLocations(locations: List<SharedLocation>) {
        runCatching {
            val arr = JSONArray()
            locations.forEach { item ->
                arr.put(
                    JSONObject().apply {
                        put("name", item.name)
                        put("lat", item.lat)
                        put("lng", item.lng)
                    }
                )
            }
            prefs.edit().putString(KEY_RECENTS_JSON, arr.toString()).apply()
        }
    }

    private companion object {
        const val PREFS_NAME = "route_settings"
        const val KEY_RECENTS_JSON = "recents_json"
    }
}
