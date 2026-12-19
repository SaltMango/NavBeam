package io.github.saltmango.navbeam.core

import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.nav.routing.RouteOptions
import io.github.saltmango.navbeam.nav.routing.RouteTravelMode
import android.content.Context

/**
 * Persists rider preferences, onboarding/skip flags, and Keystore-encrypted API keys.
 * Preserves legacy `"navbeam_settings"` and `"auth_prefs"` SharedPreferences keys for upgrades.
 */
object SettingsStore {
    private const val PREFS = "navbeam_settings"
    private const val AUTH_PREFS = "auth_prefs"
    private const val KEY_ONBOARDED = "onboarded"
    private const val KEY_PROFILE_SKIPPED = "profile_skipped"

    private const val KEY_AUTO_CONNECT = "auto_connect"
    private const val KEY_SCREEN_OFF = "screen_off"
    private const val KEY_KEEP_AWAKE = "keep_awake"
    private const val KEY_UNITS = "units"
    private const val KEY_THEME = "theme"
    private const val KEY_STREAM_QUALITY = "stream_quality"
    private const val KEY_NAV_MODE = "nav_mode"
    private const val KEY_MAP_PROVIDER_MODE = "map_provider_mode"
    private const val KEY_DIRECTIONS_API_KEY = "directions_api_key_enc"
    private const val KEY_ROUTES_API_KEY = "routes_api_key_enc"
    private const val KEY_JOYSTICK_CALL_ANSWER = "joystick_call_answer"
    private const val KEY_DASH_PHONE_STATUS = "dash_phone_status"
    private const val KEY_SHOW_FUEL_RANGE_ON_DASH = "show_fuel_range_on_dash"
    private const val KEY_SHOW_GPS_SPEED_ON_DASH = "show_gps_speed_on_dash"
    private const val KEY_AA_DENSITY = "aa_density"
    private const val KEY_AA_MOTORCYCLE = "aa_motorcycle"
    private const val KEY_AA_NAV_CHANNEL = "aa_nav_channel"
    private const val KEY_AA_MEDIA_CHANNEL = "aa_media_channel"
    private const val KEY_AA_PHONE_CHANNEL = "aa_phone_channel"
    private const val KEY_AA_HOST = "aa_host"
    private const val KEY_AA_PORT = "aa_port"
    private const val KEY_AA_DASH_MASK = "aa_dash_mask"
    private const val KEY_AA_TOUCH_ENABLED = "aa_touch_enabled"
    private const val KEY_AA_MARGINS_MODE = "aa_margins_mode"
    private const val KEY_AA_ICON_BAR_POSITION = "aa_icon_bar_position"
    private const val KEY_AA_AUDIO_FORWARDING = "aa_audio_forwarding"
    private const val KEY_AA_GEMINI_MIC = "aa_gemini_mic"
    private const val KEY_AA_FIT_SCALE = "aa_fit_scale"
    private const val KEY_AA_FIT_OFFSET_X = "aa_fit_offset_x"
    private const val KEY_AA_FIT_OFFSET_Y = "aa_fit_offset_y"
    private const val KEY_DASH_CALLER = "dash_caller"
    private const val KEY_DASH_CALL_CARD = "dash_call_card"
    private const val KEY_DASH_JOYSTICK = "dash_joystick"
    private const val KEY_DASH_ACTION_ECHO = "dash_action_echo"
    private const val KEY_BIKE_NAME = "bike_name"
    private const val KEY_ROUTE_COLOR = "route_color"
    private const val KEY_ROUTE_COLOR_CUSTOM = "route_color_custom"
    private const val KEY_ROUTE_WIDTH = "route_width"
    private const val KEY_ROUTE_LINE_ANIMATED = "route_line_animated"
    private const val KEY_AVOID_TOLLS = "route_avoid_tolls"
    private const val KEY_AVOID_HIGHWAYS = "route_avoid_highways"
    private const val KEY_AVOID_FERRIES = "route_avoid_ferries"
    private const val KEY_ROUTE_TRAVEL_MODE = "route_travel_mode"

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun authPrefs(context: Context) =
        context.applicationContext.getSharedPreferences(AUTH_PREFS, Context.MODE_PRIVATE)

    fun isOnboarded(context: Context): Boolean =
        authPrefs(context).getBoolean(KEY_ONBOARDED, false)

    fun setOnboarded(context: Context, value: Boolean) {
        authPrefs(context).edit().putBoolean(KEY_ONBOARDED, value).apply()
    }

    fun isProfileSkipped(context: Context): Boolean =
        authPrefs(context).getBoolean(KEY_PROFILE_SKIPPED, false)

    fun setProfileSkipped(context: Context, value: Boolean) {
        authPrefs(context).edit().putBoolean(KEY_PROFILE_SKIPPED, value).apply()
    }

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

    fun getDashStyle(context: Context): DashStylePreference =
        DashStylePreference.entries.find { it.name == prefs(context).getString("osm_dash_style", null) }
            ?: DashStylePreference.Auto

    fun setDashStyle(context: Context, value: DashStylePreference) {
        prefs(context).edit().putString("osm_dash_style", value.name).apply()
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

    internal interface KeyStore {
        fun getString(key: String): String?
        fun putString(key: String, value: String)
        fun remove(key: String)
        fun getBoolean(key: String, default: Boolean): Boolean =
            getString(key)?.toBooleanStrictOrNull() ?: default
        fun putBoolean(key: String, value: Boolean) =
            putString(key, value.toString())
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
            override fun getBoolean(key: String, default: Boolean): Boolean =
                sp.getBoolean(key, default)
            override fun putBoolean(key: String, value: Boolean) {
                sp.edit().putBoolean(key, value).apply()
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
        decrypt: (String) -> String? = SecretStore::decrypt,
    ): String {
        val slot = apiKeyStorageSlot(mode) ?: return ""
        val raw = store.getString(slot) ?: return ""
        return decrypt(raw).orEmpty()
    }

    internal fun setApiKey(
        store: KeyStore,
        mode: MapProviderMode,
        value: String,
        encrypt: (String) -> String? = SecretStore::encrypt,
    ): Boolean {
        val slot = apiKeyStorageSlot(mode) ?: return false
        val trimmed = value.trim()
        if (trimmed.isEmpty()) {
            store.remove(slot)
            return true
        }
        val encrypted = encrypt(trimmed) ?: return false
        store.putString(slot, encrypted)
        return true
    }

    fun getMapProviderMode(context: Context): MapProviderMode =
        getMapProviderMode(androidStore(context))

    fun setMapProviderMode(context: Context, mode: MapProviderMode) {
        setMapProviderMode(androidStore(context), mode)
    }

    fun getApiKey(context: Context, mode: MapProviderMode): String =
        getApiKey(androidStore(context), mode)

    fun setApiKey(context: Context, mode: MapProviderMode, value: String): Boolean =
        setApiKey(androidStore(context), mode, value)

    /** Explicit opt-in required before joystick button events may answer incoming calls. */
    fun getJoystickCallAnswerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_JOYSTICK_CALL_ANSWER, false)

    fun setJoystickCallAnswerEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_JOYSTICK_CALL_ANSWER, value).apply()
    }

    /** Send live phone state (battery, charging, GPS, signal, volume) on the dash heartbeat. */
    fun getDashPhoneStatusEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DASH_PHONE_STATUS, true)

    fun setDashPhoneStatusEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DASH_PHONE_STATUS, value).apply()
    }

    /** Show live fuel range (DTE, 0C:07) from the dash on the streamed map. */
    fun getShowFuelRangeOnDash(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_FUEL_RANGE_ON_DASH, false)

    fun setShowFuelRangeOnDash(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_FUEL_RANGE_ON_DASH, value).apply()
    }

    /** Show live GPS speed badge on the streamed dash map. */
    fun getShowGpsSpeedOnDash(context: Context): Boolean =
        prefs(context).getBoolean(KEY_SHOW_GPS_SPEED_ON_DASH, false)

    fun setShowGpsSpeedOnDash(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_SHOW_GPS_SPEED_ON_DASH, value).apply()
    }

    // ── Android Auto preferences ──────────────────────────────────────────

    fun getAaDensity(context: Context): Int =
        prefs(context).getInt(KEY_AA_DENSITY, 160).coerceIn(100, 320)

    fun setAaDensity(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_AA_DENSITY, value.coerceIn(100, 320)).apply()
    }

    /** Where Android Auto places the app-icon dock (BOTTOM, LEFT, or RIGHT). */
    fun getAaIconBarPosition(context: Context): io.github.saltmango.navbeam.aa.AaIconBarPosition {
        val raw = prefs(context).getString(KEY_AA_ICON_BAR_POSITION, null)
        return io.github.saltmango.navbeam.aa.AaIconBarPosition.entries.firstOrNull { it.name == raw }
            ?: io.github.saltmango.navbeam.aa.AaIconBarPosition.BOTTOM
    }

    fun setAaIconBarPosition(context: Context, value: io.github.saltmango.navbeam.aa.AaIconBarPosition) {
        prefs(context).edit().putString(KEY_AA_ICON_BAR_POSITION, value.name).apply()
    }

    fun getAaMotorcycle(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_MOTORCYCLE, true)

    fun setAaMotorcycle(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_MOTORCYCLE, value).apply()
    }

    fun getAaNavChannel(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_NAV_CHANNEL, true)

    fun setAaNavChannel(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_NAV_CHANNEL, value).apply()
    }

    fun getAaMediaChannel(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_MEDIA_CHANNEL, true)

    fun setAaMediaChannel(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_MEDIA_CHANNEL, value).apply()
    }

    fun getAaPhoneChannel(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_PHONE_CHANNEL, true)

    fun setAaPhoneChannel(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_PHONE_CHANNEL, value).apply()
    }

    fun getAaHost(context: Context): String =
        prefs(context).getString(KEY_AA_HOST, "127.0.0.1")?.ifBlank { "127.0.0.1" } ?: "127.0.0.1"

    fun setAaHost(context: Context, value: String) {
        prefs(context).edit().putString(KEY_AA_HOST, value.trim().ifBlank { "127.0.0.1" }).apply()
    }

    fun getAaPort(context: Context): Int =
        prefs(context).getInt(KEY_AA_PORT, 5277).coerceIn(1, 65535)

    fun setAaPort(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_AA_PORT, value.coerceIn(1, 65535)).apply()
    }

    /** Darken areas outside the round K1G dash bezel in the Android Auto screen preview. */
    fun getAaDashMask(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_DASH_MASK, true)

    fun setAaDashMask(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_DASH_MASK, value).apply()
    }

    /** Allow tapping the Android Auto screen preview on the phone (false = view only). */
    fun getAaTouchEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_TOUCH_ENABLED, false)

    fun setAaTouchEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_TOUCH_ENABLED, value).apply()
    }

    /** Aspect-ratio framing mode for Android Auto margins ("NONE", "CIRCLE", "WIDE", "SQUARE"). */
    fun getAaMarginsMode(context: Context): String =
        prefs(context).getString(KEY_AA_MARGINS_MODE, "NONE") ?: "NONE"

    fun setAaMarginsMode(context: Context, value: String) {
        prefs(context).edit().putString(KEY_AA_MARGINS_MODE, value).apply()
    }

    /** Forward Android Auto media/guidance audio sinks. */
    fun getAaAudioForwarding(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_AUDIO_FORWARDING, false)

    fun setAaAudioForwarding(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_AUDIO_FORWARDING, value).apply()
    }

    /** Enable Gemini / voice assistant microphone forwarding (requires RECORD_AUDIO). */
    fun getAaGeminiMic(context: Context): Boolean =
        prefs(context).getBoolean(KEY_AA_GEMINI_MIC, false)

    fun setAaGeminiMic(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_AA_GEMINI_MIC, value).apply()
    }

    /** Preview/fit zoom percentage (80..140, default 100). */
    fun getAaFitScale(context: Context): Int =
        prefs(context).getInt(KEY_AA_FIT_SCALE, 100).coerceIn(80, 140)

    fun setAaFitScale(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_AA_FIT_SCALE, value.coerceIn(80, 140)).apply()
    }

    /** Horizontal preview/fit offset in px (-60..60, default 0). */
    fun getAaFitOffsetX(context: Context): Int =
        prefs(context).getInt(KEY_AA_FIT_OFFSET_X, 0).coerceIn(-60, 60)

    fun setAaFitOffsetX(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_AA_FIT_OFFSET_X, value.coerceIn(-60, 60)).apply()
    }

    /** Vertical preview/fit offset in px (-60..60, default 0). */
    fun getAaFitOffsetY(context: Context): Int =
        prefs(context).getInt(KEY_AA_FIT_OFFSET_Y, 0).coerceIn(-60, 60)

    fun setAaFitOffsetY(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_AA_FIT_OFFSET_Y, value.coerceIn(-60, 60)).apply()
    }

    /** Send caller ID state and name to the dash when a call is active. */
    fun getDashCallerEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DASH_CALLER, false)

    fun setDashCallerEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DASH_CALLER, value).apply()
    }

    /** Show incoming call banner over the streamed map instead of the native dash call popup. */
    fun getDashCallCardEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DASH_CALL_CARD, false)

    fun setDashCallCardEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DASH_CALL_CARD, value).apply()
    }

    /** Encoded custom handlebar joystick mapping (empty = defaults). */
    fun getDashJoystickBindings(context: Context): String =
        prefs(context).getString(KEY_DASH_JOYSTICK, "") ?: ""

    fun setDashJoystickBindings(context: Context, value: String) {
        prefs(context).edit().putString(KEY_DASH_JOYSTICK, value).apply()
    }

    /** Temporarily show the triggered joystick action name in the dash route-card title. */
    fun getDashActionEchoEnabled(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DASH_ACTION_ECHO, true)

    fun setDashActionEchoEnabled(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DASH_ACTION_ECHO, value).apply()
    }

    fun getBikeName(context: Context): String =
        prefs(context).getString(KEY_BIKE_NAME, "") ?: ""

    fun setBikeName(context: Context, value: String) {
        prefs(context).edit().putString(KEY_BIKE_NAME, value).apply()
    }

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

    fun getRouteLineWidth(context: Context): Float =
        prefs(context).getFloat(KEY_ROUTE_WIDTH, 8f)

    fun setRouteLineWidth(context: Context, value: Float) {
        prefs(context).edit().putFloat(KEY_ROUTE_WIDTH, value).apply()
    }

    fun isRouteLineAnimated(context: Context): Boolean =
        prefs(context).getBoolean(KEY_ROUTE_LINE_ANIMATED, true)

    fun setRouteLineAnimated(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_ROUTE_LINE_ANIMATED, value).apply()
    }

    internal fun getRouteOptions(store: KeyStore): RouteOptions = RouteOptions(
        avoidTolls = store.getBoolean(KEY_AVOID_TOLLS, false),
        avoidHighways = store.getBoolean(KEY_AVOID_HIGHWAYS, false),
        avoidFerries = store.getBoolean(KEY_AVOID_FERRIES, false),
        travelMode = RouteTravelMode.fromPref(store.getString(KEY_ROUTE_TRAVEL_MODE)),
    )

    internal fun setRouteOptions(store: KeyStore, options: RouteOptions) {
        store.putBoolean(KEY_AVOID_TOLLS, options.avoidTolls)
        store.putBoolean(KEY_AVOID_HIGHWAYS, options.avoidHighways)
        store.putBoolean(KEY_AVOID_FERRIES, options.avoidFerries)
        store.putString(KEY_ROUTE_TRAVEL_MODE, options.travelMode.prefValue)
    }

    fun getRouteOptions(context: Context): RouteOptions =
        getRouteOptions(androidStore(context))

    fun setRouteOptions(context: Context, options: RouteOptions) =
        setRouteOptions(androidStore(context), options)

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
