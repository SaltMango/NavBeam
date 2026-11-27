package io.github.saltmango.navbeam.data

import android.content.Context

object SettingsPrefs {
    private const val PREFS = "navbeam_settings"
    private const val KEY_AUTO_CONNECT = "auto_connect"
    private const val KEY_SCREEN_OFF = "screen_off"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_UNITS = "units"
    private const val KEY_THEME = "theme"
    private const val KEY_STREAM_QUALITY = "stream_quality"
    private const val KEY_NAV_MODE = "nav_mode"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun getAutoConnect(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AUTO_CONNECT, true)

    fun setAutoConnect(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AUTO_CONNECT, value).apply()
    }

    fun getScreenOff(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SCREEN_OFF, true)

    fun setScreenOff(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SCREEN_OFF, value).apply()
    }

    fun getKeepAwake(context: Context): Boolean =
        prefs(context).getBoolean(KEY_KEEP_AWAKE, true)

    fun setKeepAwake(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_KEEP_AWAKE, value).apply()
    }

    fun getUnits(context: Context): String =
        prefs(context).getString(KEY_UNITS, "Kilometres") ?: "Kilometres"

    fun setUnits(context: Context, value: String) {
        prefs(context).edit().putString(KEY_UNITS, value).apply()
    }

    fun getTheme(context: Context): String =
        prefs(context).getString(KEY_THEME, "System") ?: "System"

    fun setTheme(context: Context, value: String) {
        prefs(context).edit().putString(KEY_THEME, value).apply()
    }

    fun getStreamQuality(context: Context): String =
        prefs(context).getString(KEY_STREAM_QUALITY, "Balanced") ?: "Balanced"

    fun setStreamQuality(context: Context, value: String) {
        prefs(context).edit().putString(KEY_STREAM_QUALITY, value).apply()
    }

    fun getNavMode(context: Context): String =
        prefs(context).getString(KEY_NAV_MODE, "Map") ?: "Map"

    fun setNavMode(context: Context, value: String) {
        prefs(context).edit().putString(KEY_NAV_MODE, value).apply()
    }

    private const val KEY_MAP_PROVIDER_MODE = "map_provider_mode"
    private const val KEY_DIRECTIONS_API_KEY = "directions_api_key_enc"
    private const val KEY_ROUTES_API_KEY = "routes_api_key_enc"
    private const val KEY_JOYSTICK_CALL_ANSWER = "joystick_call_answer"

    internal interface KeyStore {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
    }

    private fun androidStore(context: Context): KeyStore {
        val sp = prefs(context)
        return object : KeyStore {
            override fun getString(key: String): String? = sp.getString(key, null)
            override fun putString(key: String, value: String) {
                sp.edit().putString(key, value).apply()
            }
            override fun remove(key: String) {
                sp.edit().remove(key).apply()
            }
        }
    }

    internal fun apiKeyStorageSlot(mode: MapProviderMode): String? = when (mode) {
        MapProviderMode.DIRECTIONS -> KEY_DIRECTIONS_API_KEY
        MapProviderMode.ROUTES -> KEY_ROUTES_API_KEY
        MapProviderMode.OSM -> null
    }

    internal fun getMapProviderMode(store: KeyStore): MapProviderMode =
        MapProviderMode.fromPref(store.getString(KEY_MAP_PROVIDER_MODE))

    internal fun setMapProviderMode(store: KeyStore, mode: MapProviderMode) {
        store.putString(KEY_MAP_PROVIDER_MODE, mode.prefValue)
    }

    internal fun getApiKey(
        store: KeyStore,
        mode: MapProviderMode,
        decrypt: (String) -> String? = io.github.saltmango.navbeam.util.SecretStore::decrypt,
    ): String {
        val slot = apiKeyStorageSlot(mode) ?: return ""
        val raw = store.getString(slot) ?: return ""
        return decrypt(raw).orEmpty()
    }

    internal fun setApiKey(
        store: KeyStore,
        mode: MapProviderMode,
        value: String,
        encrypt: (String) -> String? = io.github.saltmango.navbeam.util.SecretStore::encrypt,
    ) {
        val slot = apiKeyStorageSlot(mode) ?: return
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            store.remove(slot)
        } else {
            val encrypted = encrypt(trimmed) ?: return
            store.putString(slot, encrypted)
        }
    }

    fun getMapProviderMode(context: Context): MapProviderMode =
        getMapProviderMode(androidStore(context))

    fun setMapProviderMode(context: Context, mode: MapProviderMode) {
        setMapProviderMode(androidStore(context), mode)
    }

    fun getApiKey(context: Context, mode: MapProviderMode): String =
        getApiKey(androidStore(context), mode)

    fun setApiKey(context: Context, mode: MapProviderMode, value: String) {
        setApiKey(androidStore(context), mode, value)
    }

    fun getActiveApiKey(context: Context): String {
        val store = androidStore(context)
        return getApiKey(store, getMapProviderMode(store))
    }

    /** Explicit opt-in required before joystick button events may answer incoming calls. */
    fun getJoystickCallAnswerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_JOYSTICK_CALL_ANSWER, false)

    fun setJoystickCallAnswerEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_JOYSTICK_CALL_ANSWER, value).apply()
    }

    private const val KEY_BIKE_NAME = "bike_name"

    fun getBikeName(context: Context): String =
        prefs(context).getString(KEY_BIKE_NAME, "") ?: ""

    fun setBikeName(context: Context, value: String) {
        prefs(context).edit().putString(KEY_BIKE_NAME, value).apply()
    }

    private const val KEY_ROUTE_COLOR = "route_color"
    private const val KEY_ROUTE_COLOR_CUSTOM = "route_color_custom"

    fun getRouteColor(context: Context): String =
        prefs(context).getString(KEY_ROUTE_COLOR, "Laser Purple") ?: "Laser Purple"

    fun setRouteColor(context: Context, value: String) {
        prefs(context).edit().putString(KEY_ROUTE_COLOR, value).apply()
    }

    fun getCustomRouteColorHex(context: Context): String =
        prefs(context).getString(KEY_ROUTE_COLOR_CUSTOM, "#FF00FF") ?: "#FF00FF"

    fun setCustomRouteColorHex(context: Context, value: String) {
        prefs(context).edit().putString(KEY_ROUTE_COLOR_CUSTOM, value).apply()
    }

    private const val KEY_ROUTE_WIDTH = "route_width"

    fun getRouteLineWidth(context: Context): Float =
        prefs(context).getFloat(KEY_ROUTE_WIDTH, 8f)

    fun setRouteLineWidth(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_ROUTE_WIDTH, value).apply()
    }

    fun getCustomFps(context: Context, profile: String): Int = when (profile) {
        "HIGHWAY" -> prefs(context).getInt("custom_fps_highway", 4)
        "CITY" -> prefs(context).getInt("custom_fps_city", 3)
        "SLOW" -> prefs(context).getInt("custom_fps_slow", 2)
        "STOPPED" -> prefs(context).getInt("custom_fps_stopped", 1)
        "CORNERING" -> prefs(context).getInt("custom_fps_cornering", 6)
        else -> 4
    }

    fun setCustomFps(context: Context, profile: String, value: Int) {
        val key = when (profile) {
            "HIGHWAY" -> "custom_fps_highway"
            "CITY" -> "custom_fps_city"
            "SLOW" -> "custom_fps_slow"
            "STOPPED" -> "custom_fps_stopped"
            "CORNERING" -> "custom_fps_cornering"
            else -> return
        }
        prefs(context).edit().putInt(key, value).apply()
    }

    fun getCustomBitrate(context: Context, profile: String): Int = when (profile) {
        "HIGHWAY" -> prefs(context).getInt("custom_bitrate_highway", 800)
        "CITY" -> prefs(context).getInt("custom_bitrate_city", 500)
        "SLOW" -> prefs(context).getInt("custom_bitrate_slow", 350)
        "STOPPED" -> prefs(context).getInt("custom_bitrate_stopped", 200)
        "CORNERING" -> prefs(context).getInt("custom_bitrate_cornering", 800)
        else -> 800
    }

    fun setCustomBitrate(context: Context, profile: String, value: Int) {
        val key = when (profile) {
            "HIGHWAY" -> "custom_bitrate_highway"
            "CITY" -> "custom_bitrate_city"
            "SLOW" -> "custom_bitrate_slow"
            "STOPPED" -> "custom_bitrate_stopped"
            "CORNERING" -> "custom_bitrate_cornering"
            else -> return
        }
        prefs(context).edit().putInt(key, value).apply()
    }
}
