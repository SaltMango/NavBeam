package io.github.saltmango.navbeam.core

import io.github.saltmango.navbeam.aa.AaFitDefaults
import io.github.saltmango.navbeam.aa.AaFitMode
import io.github.saltmango.navbeam.aa.AaFitParams
import io.github.saltmango.navbeam.aa.AaInfoRingConfig
import io.github.saltmango.navbeam.aa.AaMargins
import io.github.saltmango.navbeam.aa.AaRingData
import io.github.saltmango.navbeam.aa.AaSessionConfig
import io.github.saltmango.navbeam.aa.AaVideo
import io.github.saltmango.navbeam.core.map.DashStylePreference
import io.github.saltmango.navbeam.core.map.OsmMapTheme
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
    private const val KEY_AA_AUDIO_FORWARDING = "aa_audio_forwarding"
    private const val KEY_AA_GEMINI_MIC = "aa_gemini_mic"
    private const val KEY_AA_NAV_FIT = "aa_nav_fit"
    private const val KEY_AA_NAV_CROP_PERCENT = "aa_nav_crop_percent"
    private const val KEY_AA_NAV_CROP_X = "aa_nav_crop_x"
    private const val KEY_AA_NAV_CROP_Y = "aa_nav_crop_y"
    private const val KEY_AA_NAV_MOVE_X = "aa_nav_move_x"
    private const val KEY_AA_NAV_MOVE_Y = "aa_nav_move_y"
    private const val KEY_AA_APPS_FIT = "aa_apps_fit"
    private const val KEY_AA_APPS_CROP_PERCENT = "aa_apps_crop_percent"
    private const val KEY_AA_APPS_CROP_X = "aa_apps_crop_x"
    private const val KEY_AA_APPS_CROP_Y = "aa_apps_crop_y"
    private const val KEY_AA_APPS_MOVE_X = "aa_apps_move_x"
    private const val KEY_AA_APPS_MOVE_Y = "aa_apps_move_y"
    private const val KEY_AA_INFO_RING = "aa_info_ring"
    private const val KEY_AA_INFO_TITLE = "aa_info_title"
    private const val KEY_AA_INFO_RING_IN_PLACE = "aa_info_ring_in_place"
    private const val KEY_AA_INFO_RING_DATA = "aa_info_ring_data"
    private const val KEY_AA_INFO_RING_CAROUSEL = "aa_info_ring_carousel"
    private const val KEY_AA_INFO_RING_SECONDS = "aa_info_ring_seconds"
    private const val KEY_DASH_CALLER = "dash_caller"
    private const val KEY_DASH_CALL_CARD = "dash_call_card"
    private const val KEY_DASH_JOYSTICK = "dash_joystick"
    private const val KEY_DASH_ACTION_ECHO = "dash_action_echo"
    private const val KEY_DASH_PAN_X = "dash_pan_x"
    private const val KEY_DASH_PAN_Y = "dash_pan_y"
    private const val KEY_DASH_ZOOM = "dash_zoom"
    private const val KEY_DASH_ADJUST_MODE = "dash_adjust_mode"
    private const val KEY_BIKE_NAME = "bike_name"
    private const val KEY_ROUTE_COLOR = "route_color"
    private const val KEY_ROUTE_COLOR_CUSTOM = "route_color_custom"
    private const val KEY_ROUTE_WIDTH = "route_width"
    private const val KEY_ROUTE_LINE_ANIMATED = "route_line_animated"
    private const val KEY_AVOID_TOLLS = "route_avoid_tolls"
    private const val KEY_AVOID_HIGHWAYS = "route_avoid_highways"
    private const val KEY_AVOID_FERRIES = "route_avoid_ferries"
    private const val KEY_ROUTE_TRAVEL_MODE = "route_travel_mode"
    private const val KEY_AUTO_CHECK_UPDATES = "auto_check_updates"
    private const val KEY_SKIPPED_UPDATE_TAG = "skipped_update_tag"
    private const val KEY_NON_LOCATION_PERMISSIONS_SHOWN = "non_location_permissions_prompt_shown"
    private const val KEY_OSM_MAP_THEME = "osm_map_theme"
    private const val KEY_CAST_TRACKER_MODE = "cast_tracker_mode"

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

    fun getOsmMapTheme(context: Context): OsmMapTheme? =
        getOsmMapTheme(androidStore(context))

    internal fun getOsmMapTheme(store: KeyStore): OsmMapTheme? =
        OsmMapTheme.fromPref(store.getString(KEY_OSM_MAP_THEME))

    fun setOsmMapTheme(context: Context, value: OsmMapTheme?) =
        setOsmMapTheme(androidStore(context), value)

    internal fun setOsmMapTheme(store: KeyStore, value: OsmMapTheme?) {
        if (value == null) {
            store.remove(KEY_OSM_MAP_THEME)
        } else {
            store.putString(KEY_OSM_MAP_THEME, value.name)
        }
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
        fun contains(key: String): Boolean = getString(key) != null
        fun getBoolean(key: String, default: Boolean): Boolean =
            getString(key)?.toBooleanStrictOrNull() ?: default
        fun putBoolean(key: String, value: Boolean) =
            putString(key, value.toString())
        fun getInt(key: String, default: Int): Int =
            getString(key)?.toIntOrNull() ?: default
        fun putInt(key: String, value: Int) =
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
            override fun contains(key: String): Boolean = sp.contains(key)
            override fun getBoolean(key: String, default: Boolean): Boolean =
                sp.getBoolean(key, default)
            override fun putBoolean(key: String, value: Boolean) {
                sp.edit().putBoolean(key, value).apply()
            }
            override fun getInt(key: String, default: Int): Int =
                sp.getInt(key, default)
            override fun putInt(key: String, value: Int) {
                sp.edit().putInt(key, value).apply()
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

    internal fun getAaDensity(store: KeyStore): Int =
        AaFitDefaults.allowedDensity(store.getInt(KEY_AA_DENSITY, AaFitDefaults.DEFAULT_DENSITY))

    internal fun setAaDensity(store: KeyStore, value: Int) {
        store.putInt(KEY_AA_DENSITY, AaFitDefaults.allowedDensity(value))
    }

    fun getAaDensity(context: Context): Int = getAaDensity(androidStore(context))

    fun setAaDensity(context: Context, value: Int) = setAaDensity(androidStore(context), value)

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

    private fun marginsFor(mode: String): AaMargins = when (mode) {
        "CIRCLE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 526, 300)
        "WIDE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 16, 9)
        "SQUARE" -> AaMargins.forAspect(AaVideo.WIDTH, AaVideo.HEIGHT, 1, 1)
        else -> AaMargins.NONE
    }

    private fun loadFit(
        store: KeyStore,
        fitKey: String,
        cropKey: String,
        cropXKey: String,
        cropYKey: String,
        moveXKey: String,
        moveYKey: String,
        default: AaFitParams,
        marginsMode: String,
    ): AaFitParams {
        val fitName = store.getString(fitKey)
        val fit = AaFitMode.entries.firstOrNull { it.name == fitName } ?: default.fit
        val cropPercent = store.getInt(cropKey, default.cropPercent)
        val cropX = when {
            store.contains(cropXKey) -> store.getInt(cropXKey, 0)
            !store.contains(fitKey) -> default.cropX
            else -> null
        }
        val cropY = when {
            store.contains(cropYKey) -> store.getInt(cropYKey, 0)
            !store.contains(fitKey) -> default.cropY
            else -> null
        }
        val moveX = store.getInt(moveXKey, default.moveX)
        val moveY = store.getInt(moveYKey, default.moveY)
        val content = marginsFor(marginsMode).contentRect(AaVideo.WIDTH, AaVideo.HEIGHT)
        return AaFitDefaults.sanitize(AaFitParams(fit, cropPercent, cropX, cropY, moveX, moveY), content)
    }

    private fun saveFit(
        store: KeyStore,
        params: AaFitParams,
        fitKey: String,
        cropKey: String,
        cropXKey: String,
        cropYKey: String,
        moveXKey: String,
        moveYKey: String,
        marginsMode: String,
    ) {
        val content = marginsFor(marginsMode).contentRect(AaVideo.WIDTH, AaVideo.HEIGHT)
        val sanitized = AaFitDefaults.sanitize(params, content)
        store.putString(fitKey, sanitized.fit.name)
        store.putInt(cropKey, sanitized.cropPercent)
        if (sanitized.cropX == null) store.remove(cropXKey) else store.putInt(cropXKey, sanitized.cropX)
        if (sanitized.cropY == null) store.remove(cropYKey) else store.putInt(cropYKey, sanitized.cropY)
        store.putInt(moveXKey, sanitized.moveX)
        store.putInt(moveYKey, sanitized.moveY)
    }

    internal fun getAaNavFit(store: KeyStore, marginsMode: String = store.getString(KEY_AA_MARGINS_MODE) ?: "NONE"): AaFitParams =
        loadFit(
            store,
            KEY_AA_NAV_FIT,
            KEY_AA_NAV_CROP_PERCENT,
            KEY_AA_NAV_CROP_X,
            KEY_AA_NAV_CROP_Y,
            KEY_AA_NAV_MOVE_X,
            KEY_AA_NAV_MOVE_Y,
            AaFitDefaults.DEFAULT_NAV_FIT,
            marginsMode,
        )

    internal fun setAaNavFit(store: KeyStore, params: AaFitParams, marginsMode: String = store.getString(KEY_AA_MARGINS_MODE) ?: "NONE") =
        saveFit(
            store,
            params,
            KEY_AA_NAV_FIT,
            KEY_AA_NAV_CROP_PERCENT,
            KEY_AA_NAV_CROP_X,
            KEY_AA_NAV_CROP_Y,
            KEY_AA_NAV_MOVE_X,
            KEY_AA_NAV_MOVE_Y,
            marginsMode,
        )

    internal fun getAaAppsFit(store: KeyStore, marginsMode: String = store.getString(KEY_AA_MARGINS_MODE) ?: "NONE"): AaFitParams =
        loadFit(
            store,
            KEY_AA_APPS_FIT,
            KEY_AA_APPS_CROP_PERCENT,
            KEY_AA_APPS_CROP_X,
            KEY_AA_APPS_CROP_Y,
            KEY_AA_APPS_MOVE_X,
            KEY_AA_APPS_MOVE_Y,
            AaFitDefaults.DEFAULT_APPS_FIT,
            marginsMode,
        )

    internal fun setAaAppsFit(store: KeyStore, params: AaFitParams, marginsMode: String = store.getString(KEY_AA_MARGINS_MODE) ?: "NONE") =
        saveFit(
            store,
            params,
            KEY_AA_APPS_FIT,
            KEY_AA_APPS_CROP_PERCENT,
            KEY_AA_APPS_CROP_X,
            KEY_AA_APPS_CROP_Y,
            KEY_AA_APPS_MOVE_X,
            KEY_AA_APPS_MOVE_Y,
            marginsMode,
        )

    fun getAaNavFit(context: Context): AaFitParams =
        getAaNavFit(androidStore(context), getAaMarginsMode(context))

    fun setAaNavFit(context: Context, params: AaFitParams) =
        setAaNavFit(androidStore(context), params, getAaMarginsMode(context))

    fun getAaAppsFit(context: Context): AaFitParams =
        getAaAppsFit(androidStore(context), getAaMarginsMode(context))

    fun setAaAppsFit(context: Context, params: AaFitParams) =
        setAaAppsFit(androidStore(context), params, getAaMarginsMode(context))

    internal fun getAaInfoRingConfig(store: KeyStore): AaInfoRingConfig = AaInfoRingConfig(
        enabled = store.getBoolean(KEY_AA_INFO_RING, false),
        showInTitle = store.getBoolean(KEY_AA_INFO_TITLE, true),
        inManeuverPlace = store.getBoolean(KEY_AA_INFO_RING_IN_PLACE, false),
        dataMask = store.getInt(KEY_AA_INFO_RING_DATA, AaRingData.ALL),
        carousel = store.getBoolean(KEY_AA_INFO_RING_CAROUSEL, true),
        seconds = store.getInt(KEY_AA_INFO_RING_SECONDS, AaInfoRingConfig.DEFAULT_SECONDS),
    ).sanitized()

    internal fun setAaInfoRingConfig(store: KeyStore, config: AaInfoRingConfig) {
        val clean = config.sanitized()
        store.putBoolean(KEY_AA_INFO_RING, clean.enabled)
        store.putBoolean(KEY_AA_INFO_TITLE, clean.showInTitle)
        store.putBoolean(KEY_AA_INFO_RING_IN_PLACE, clean.inManeuverPlace)
        store.putInt(KEY_AA_INFO_RING_DATA, clean.dataMask)
        store.putBoolean(KEY_AA_INFO_RING_CAROUSEL, clean.carousel)
        store.putInt(KEY_AA_INFO_RING_SECONDS, clean.seconds)
    }

    fun getAaInfoRingConfig(context: Context): AaInfoRingConfig =
        getAaInfoRingConfig(androidStore(context))

    fun setAaInfoRingConfig(context: Context, config: AaInfoRingConfig) =
        setAaInfoRingConfig(androidStore(context), config)

    internal fun loadAaSessionConfig(store: KeyStore): AaSessionConfig {
        val marginsMode = store.getString(KEY_AA_MARGINS_MODE) ?: "NONE"
        return AaSessionConfig(
            host = store.getString(KEY_AA_HOST)?.ifBlank { "127.0.0.1" } ?: "127.0.0.1",
            port = store.getInt(KEY_AA_PORT, 5277).coerceIn(1, 65535),
            density = getAaDensity(store),
            motorcycle = store.getBoolean(KEY_AA_MOTORCYCLE, true),
            navChannel = store.getBoolean(KEY_AA_NAV_CHANNEL, true),
            mediaChannel = store.getBoolean(KEY_AA_MEDIA_CHANNEL, true),
            phoneChannel = store.getBoolean(KEY_AA_PHONE_CHANNEL, true),
            dashMask = store.getBoolean(KEY_AA_DASH_MASK, true),
            touchEnabled = store.getBoolean(KEY_AA_TOUCH_ENABLED, false),
            marginsMode = marginsMode,
            audioForwarding = store.getBoolean(KEY_AA_AUDIO_FORWARDING, false),
            geminiMic = store.getBoolean(KEY_AA_GEMINI_MIC, false),
            navFit = getAaNavFit(store, marginsMode),
            appsFit = getAaAppsFit(store, marginsMode),
            infoRing = getAaInfoRingConfig(store),
        )
    }

    fun loadAaSessionConfig(context: Context): AaSessionConfig =
        loadAaSessionConfig(androidStore(context))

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

    /** Persistent horizontal pixel offset for the rendered dash map viewport. */
    fun getDashPanX(context: Context): Float {
        val raw = prefs(context).getFloat(KEY_DASH_PAN_X, 0f)
        return if (raw.isFinite()) raw else 0f
    }

    fun setDashPanX(context: Context, value: Float) {
        val safe = if (value.isFinite()) value else 0f
        prefs(context).edit().putFloat(KEY_DASH_PAN_X, safe).apply()
    }

    /** Persistent vertical pixel offset for the rendered dash map viewport. */
    fun getDashPanY(context: Context): Float {
        val raw = prefs(context).getFloat(KEY_DASH_PAN_Y, 0f)
        return if (raw.isFinite()) raw else 0f
    }

    fun setDashPanY(context: Context, value: Float) {
        val safe = if (value.isFinite()) value else 0f
        prefs(context).edit().putFloat(KEY_DASH_PAN_Y, safe).apply()
    }

    /** Persistent base zoom level for the dash map viewport. */
    fun getDashZoom(context: Context): Int =
        prefs(context).getInt(KEY_DASH_ZOOM, 16).coerceIn(11, 20)

    fun setDashZoom(context: Context, value: Int) {
        prefs(context).edit().putInt(KEY_DASH_ZOOM, value.coerceIn(11, 20)).apply()
    }

    /** Whether Dash View pan stepper controls are enabled. */
    fun getDashAdjustMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_DASH_ADJUST_MODE, true)

    fun setDashAdjustMode(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_DASH_ADJUST_MODE, value).apply()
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

    /** Automatically checks GitHub Releases on app launch (enabled by default). */
    internal fun getAutoCheckUpdates(store: KeyStore): Boolean =
        store.getBoolean(KEY_AUTO_CHECK_UPDATES, true)

    internal fun setAutoCheckUpdates(store: KeyStore, value: Boolean) {
        store.putBoolean(KEY_AUTO_CHECK_UPDATES, value)
    }

    /** Automatically checks GitHub Releases on app launch (enabled by default). */
    fun getAutoCheckUpdates(context: Context): Boolean =
        getAutoCheckUpdates(androidStore(context))

    fun setAutoCheckUpdates(context: Context, value: Boolean) {
        setAutoCheckUpdates(androidStore(context), value)
    }

    /** Release tag (e.g. `v1.3.5`) dismissed by the rider for startup update prompts. */
    fun getSkippedUpdateTag(context: Context): String =
        prefs(context).getString(KEY_SKIPPED_UPDATE_TAG, "") ?: ""

    fun setSkippedUpdateTag(context: Context, tag: String) {
        prefs(context).edit().putString(KEY_SKIPPED_UPDATE_TAG, tag).apply()
    }

    /** True once the initial non-location permissions modal on Home has been shown/dismissed. */
    fun isNonLocationPermissionsPromptShown(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NON_LOCATION_PERMISSIONS_SHOWN, false)

    fun setNonLocationPermissionsPromptShown(context: Context, value: Boolean) {
        prefs(context).edit().putBoolean(KEY_NON_LOCATION_PERMISSIONS_SHOWN, value).apply()
    }

    /** Remembers whether Cast Map mode also records a shareable journey map. */
    fun getCastTrackerMode(context: Context): Boolean =
        prefs(context).getBoolean(KEY_CAST_TRACKER_MODE, false)

    fun setCastTrackerMode(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_CAST_TRACKER_MODE, enabled).apply()
    }
}
