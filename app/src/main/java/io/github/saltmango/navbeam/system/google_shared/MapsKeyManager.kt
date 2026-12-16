package io.github.saltmango.navbeam.system.google_shared

import android.content.Context
import android.os.Bundle
import com.google.android.gms.maps.MapsInitializer
import com.google.android.libraries.places.api.Places
import io.github.saltmango.navbeam.core.AppLog

/** Applies a provider-owned key to the shared Google SDKs. */
object MapsKeyManager {
    private const val TAG = "MapsKeyManager"

    private var lastAppliedPlacesKey: String? = null

    /** Masks an API key for display in settings without exposing the full secret. */
    fun maskKey(key: String): String {
        val trimmed = key.trim()
        return when {
            trimmed.isEmpty() -> ""
            trimmed.length <= 10 -> "Configured"
            else -> "${trimmed.take(6)}••••${trimmed.takeLast(4)}"
        }
    }

    @Synchronized
    fun releasePlaces() {
        if (lastAppliedPlacesKey == null) return
        Places.deinitialize()
        lastAppliedPlacesKey = null
    }

    @Synchronized
    fun applyKey(context: Context, key: String) {
        val appContext = context.applicationContext

        try {
            val appInfo = appContext.applicationInfo
            if (appInfo.metaData == null) {
                appInfo.metaData = Bundle()
            }
            appInfo.metaData.putString("com.google.android.geo.API_KEY", key)
            if (context !== appContext) {
                val ctxInfo = context.applicationInfo
                if (ctxInfo.metaData == null) {
                    ctxInfo.metaData = Bundle()
                }
                ctxInfo.metaData.putString("com.google.android.geo.API_KEY", key)
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed to update com.google.android.geo.API_KEY metadata", e)
        }

        if (key.isBlank()) {
            releasePlaces()
            return
        }

        try {
            if (!Places.isInitialized() || lastAppliedPlacesKey != key) {
                Places.initializeWithNewPlacesApiEnabled(appContext, key)
                lastAppliedPlacesKey = key
            }
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed to initialize Places SDK", e)
        }

        try {
            MapsInitializer.initialize(
                wrapContextWithMapsApiKey(appContext) { key },
                MapsInitializer.Renderer.LATEST,
                null,
            )
        } catch (e: Exception) {
            AppLog.e(TAG, "Failed to initialize Maps SDK", e)
        }
    }
}
