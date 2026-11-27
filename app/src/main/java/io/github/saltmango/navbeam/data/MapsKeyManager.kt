package io.github.saltmango.navbeam.data

import android.content.Context
import android.os.Bundle
import android.util.Log
import com.google.android.gms.maps.MapsInitializer
import com.google.android.libraries.places.api.Places

/**
 * Manages the active Google Maps / Places key derived strictly from the user's selected
 * [MapProviderMode] in [SettingsPrefs].
 */
object MapsKeyManager {
    private const val TAG = "MapsKeyManager"

    @Volatile
    private var lastAppliedPlacesKey: String? = null

    fun activeMode(context: Context): MapProviderMode =
        SettingsPrefs.getMapProviderMode(context)

    fun requiresGoogleKey(context: Context): Boolean =
        activeMode(context).requiresGoogleKey

    fun hasRequiredKey(context: Context): Boolean =
        !requiresGoogleKey(context) || getKey(context).isNotBlank()

    fun getKey(context: Context): String =
        SettingsPrefs.getActiveApiKey(context)

    fun getKey(context: Context, mode: MapProviderMode): String =
        SettingsPrefs.getApiKey(context, mode)

    /** Masks an API key for display in settings without exposing the full secret. */
    fun maskKey(key: String): String {
        val trimmed = key.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.length <= 10 -> "Configured"
            else -> "${trimmed.take(6)}••••${trimmed.takeLast(4)}"
        }
    }

    /**
     * Applies the active mode's key to Google Maps SDK metadata and initializes Places/Maps SDKs.
     * For non-Google modes (such as [MapProviderMode.OSM]) or blank keys, no SDK initialization is performed.
     */
    fun applyKey(context: Context) {
        val mode = activeMode(context)
        if (!mode.requiresGoogleKey) return

        val key = getKey(context, mode)
        val appContext = context.applicationContext

        try {
            val info = appContext.applicationInfo
            if (info.metaData == null) {
                info.metaData = Bundle()
            }
            info.metaData.putString("com.google.android.geo.API_KEY", key)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to update com.google.android.geo.API_KEY metadata", e)
        }

        if (key.isBlank()) return

        try {
            if (!Places.isInitialized() || lastAppliedPlacesKey != key) {
                Places.initialize(appContext, key)
                lastAppliedPlacesKey = key
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Places SDK", e)
        }

        try {
            MapsInitializer.initialize(appContext)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize Maps SDK", e)
        }
    }
}
