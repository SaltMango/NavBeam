package io.github.saltmango.navbeam.rides

import android.content.ContentValues
import io.github.saltmango.navbeam.core.NavBeamDb

interface RideStore {
    fun rides(): List<Ride>
    fun upsertRide(r: Ride)
    fun deleteRideBySid(sid: String): Int
}

/** SQLite store for recorded rides (`ride` table). */
class SqliteRideStore(private val db: NavBeamDb) : RideStore {

    override fun rides(): List<Ride> {
        val out = ArrayList<Ride>()
        db.readableDatabase.rawQuery(
            "SELECT id,sid,start_ms,end_ms,distance_m,duration_s,avg_speed,max_speed," +
                "track,start_lat,start_lng,end_lat,end_lng," +
                "start_location,destination_name,stops,start_battery,end_battery,battery_used,battery_used_per_min," +
                "start_battery_temp,end_battery_temp,thermal_throttled,reconnect_count,gps_accuracy_avg," +
                "gps_fix_count,gps_interval_avg_ms,gps_drops_count,recalc_count,avg_fps,skipped_frames,total_bytes_sent," +
                "avg_bitrate_kbps,avg_encode_time_ms,avg_network_latency_ms,encoder_mode,nav_mode,stream_quality," +
                "device_model,android_version FROM ride ORDER BY start_ms DESC",
            null,
        ).use { c ->
            while (c.moveToNext()) {
                out.add(
                    Ride(
                        id = c.getLong(0),
                        sid = c.getString(1),
                        startMs = c.getLong(2),
                        endMs = c.getLong(3),
                        distanceMeters = c.getDouble(4),
                        durationSec = c.getLong(5),
                        avgSpeedMps = c.getDouble(6),
                        maxSpeedMps = c.getDouble(7),
                        trackPolyline = c.getString(8) ?: "",
                        startLat = c.getDouble(9),
                        startLng = c.getDouble(10),
                        endLat = c.getDouble(11),
                        endLng = c.getDouble(12),
                        startLocationName = c.getString(13),
                        destinationName = c.getString(14),
                        stops = c.getString(15),
                        startBattery = c.getInt(16),
                        endBattery = c.getInt(17),
                        batteryUsed = c.getInt(18),
                        batteryUsedPerMin = c.getDouble(19),
                        startBatteryTemp = c.getDouble(20),
                        endBatteryTemp = c.getDouble(21),
                        thermalThrottled = c.getInt(22) != 0,
                        reconnectCount = c.getInt(23),
                        gpsAccuracyAvg = c.getDouble(24),
                        gpsFixCount = c.getInt(25),
                        gpsIntervalAvgMs = c.getLong(26),
                        gpsDropsCount = c.getInt(27),
                        recalcCount = c.getInt(28),
                        avgFps = c.getDouble(29),
                        skippedFrames = c.getInt(30),
                        totalBytesSent = c.getLong(31),
                        avgBitrateKbps = c.getDouble(32),
                        avgEncodeTimeMs = c.getDouble(33),
                        avgNetworkLatencyMs = c.getDouble(34),
                        encoderMode = c.getString(35) ?: "",
                        navMode = c.getString(36) ?: "",
                        streamQuality = c.getString(37) ?: "",
                        deviceModel = c.getString(38) ?: "",
                        androidVersion = c.getString(39) ?: "",
                    )
                )
            }
        }
        return out
    }

    override fun upsertRide(r: Ride) {
        val cv = ContentValues().apply {
            put("sid", r.sid)
            put("start_ms", r.startMs)
            put("end_ms", r.endMs)
            put("distance_m", r.distanceMeters)
            put("duration_s", r.durationSec)
            put("avg_speed", r.avgSpeedMps)
            put("max_speed", r.maxSpeedMps)
            put("track", r.trackPolyline)
            put("start_lat", r.startLat)
            put("start_lng", r.startLng)
            put("end_lat", r.endLat)
            put("end_lng", r.endLng)
            put("start_location", r.startLocationName)
            put("destination_name", r.destinationName)
            put("stops", r.stops)
            put("start_battery", r.startBattery)
            put("end_battery", r.endBattery)
            put("battery_used", r.batteryUsed)
            put("battery_used_per_min", r.batteryUsedPerMin)
            put("start_battery_temp", r.startBatteryTemp)
            put("end_battery_temp", r.endBatteryTemp)
            put("thermal_throttled", if (r.thermalThrottled) 1 else 0)
            put("reconnect_count", r.reconnectCount)
            put("gps_accuracy_avg", r.gpsAccuracyAvg)
            put("gps_fix_count", r.gpsFixCount)
            put("gps_interval_avg_ms", r.gpsIntervalAvgMs)
            put("gps_drops_count", r.gpsDropsCount)
            put("recalc_count", r.recalcCount)
            put("avg_fps", r.avgFps)
            put("skipped_frames", r.skippedFrames)
            put("total_bytes_sent", r.totalBytesSent)
            put("avg_bitrate_kbps", r.avgBitrateKbps)
            put("avg_encode_time_ms", r.avgEncodeTimeMs)
            put("avg_network_latency_ms", r.avgNetworkLatencyMs)
            put("encoder_mode", r.encoderMode)
            put("nav_mode", r.navMode)
            put("stream_quality", r.streamQuality)
            put("device_model", r.deviceModel)
            put("android_version", r.androidVersion)
        }
        db.inTransaction {
            if (update("ride", cv, "sid=?", arrayOf(r.sid)) == 0) {
                insert("ride", null, cv)
            }
        }
    }

    override fun deleteRideBySid(sid: String): Int =
        db.writableDatabase.delete("ride", "sid=?", arrayOf(sid))
}
