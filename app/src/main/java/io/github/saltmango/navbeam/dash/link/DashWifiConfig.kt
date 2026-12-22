package io.github.saltmango.navbeam.dash.link

import android.content.Context
import io.github.saltmango.navbeam.core.SecretStore
import io.github.saltmango.navbeam.dash.profile.DashProfile
import io.github.saltmango.navbeam.dash.profile.DashProfileRepository

/**
 * Per-rider dash Wi-Fi configuration persisted on-device.
 * Connects by prefix discovery until the exact dash SSID is learned, and encrypts
 * any rider-supplied passphrase via [SecretStore].
 */
class DashWifiConfig(
    context: Context,
    private val activeProfileProvider: () -> DashProfile = { DashProfileRepository.activeProfile.value },
) {
    private val prefs = context.applicationContext.getSharedPreferences("dash_config", Context.MODE_PRIVATE)

    /** Match across dash variants; rider-overridable. */
    var ssidPrefix: String
        get() = prefs.getString(KEY_PREFIX, null)?.takeIf { it.isNotBlank() }
            ?: activeProfileProvider().network.defaultSsidPrefix
        set(v) {
            val trimmed = v.trim()
            if (trimmed.isEmpty()) {
                prefs.edit().remove(KEY_PREFIX).apply()
            } else {
                prefs.edit().putString(KEY_PREFIX, trimmed).apply()
            }
        }

    /** The exact SSID once learned/entered. Empty = not yet known -> discover by prefix. */
    var ssid: String
        get() = prefs.getString(KEY_SSID, "") ?: ""
        set(v) = prefs.edit().putString(KEY_SSID, v.trim()).apply()

    var password: String
        get() {
            val raw = prefs.getString(KEY_PASSWORD, null)
            val decrypted = raw?.let { SecretStore.decrypt(it) }
            return decrypted ?: activeProfileProvider().network.defaultPassword
        }
        set(v) {
            if (v.isEmpty()) {
                prefs.edit().remove(KEY_PASSWORD).apply()
            } else {
                val encrypted = SecretStore.encrypt(v) ?: return
                prefs.edit().putString(KEY_PASSWORD, encrypted).apply()
            }
        }

    /** True until a specific dash has been identified — connect by prefix discovery. */
    val needsDiscovery: Boolean get() = ssid.isBlank()

    /** Forget the learned dash so the next connect re-runs prefix discovery. */
    fun forgetDash() {
        ssid = ""
    }

    companion object {
        private const val KEY_PREFIX = "ssid_prefix"
        private const val KEY_SSID = "ssid"
        private const val KEY_PASSWORD = "password_enc"
    }
}
