package io.github.saltmango.navbeam.dash.profile

import android.content.Context
import android.content.SharedPreferences
import io.github.saltmango.navbeam.core.AppLog
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File
import java.io.InputStream

data class DashProfileSummary(
    val id: String,
    val name: String,
    val description: String,
    val firmwareVersion: String = "",
    val width: Int = 0,
    val height: Int = 0,
    val shape: DisplayShape? = null,
    val gatewayIp: String = "",
    val ssidPrefix: String = "",
    val authType: String = "",
    val maneuverCount: Int = 0,
    val inputCount: Int = 0,
)

/**
 * Loads, validates, selects, atomically saves, and deletes hardware profiles
 * in app-private storage, exposing the active selection via [StateFlow].
 * On first run with no user profiles present, seeds the bundled default profile once
 * so it behaves like a normal deletable profile.
 */
object DashProfileRepository {
    private const val TAG = "DashProfileRepository"
    private const val PREFS_NAME = "navbeam_profiles"
    private const val KEY_ACTIVE_PROFILE_ID = "active_profile_id"
    private const val KEY_BUNDLED_SEEDED = "bundled_profile_seeded"
    const val DEFAULT_PROFILE_ASSET = "profiles/standard_k1g.json"
    private val ID_REGEX = Regex("^[a-z0-9_-]{1,32}$")

    private var prefs: SharedPreferences? = null
    private lateinit var profilesDir: File

    private val profilesMap = mutableMapOf<String, DashProfile>()

    private val _activeProfile = MutableStateFlow(DashProfile())
    val activeProfile: StateFlow<DashProfile> = _activeProfile.asStateFlow()

    private val _availableProfiles = MutableStateFlow<List<DashProfileSummary>>(emptyList())
    val availableProfiles: StateFlow<List<DashProfileSummary>> = _availableProfiles.asStateFlow()

    @Synchronized
    fun init(context: Context) {
        val appContext = context.applicationContext
        val sharedPrefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        prefs = sharedPrefs
        val dir = File(appContext.filesDir, "dash_profiles").apply { mkdirs() }
        configure(
            dir = dir,
            bundledSeeded = sharedPrefs.getBoolean(KEY_BUNDLED_SEEDED, false),
            bundledStream = { appContext.assets.open(DEFAULT_PROFILE_ASSET) },
            savedId = sharedPrefs.getString(KEY_ACTIVE_PROFILE_ID, null),
            onMarkSeeded = { sharedPrefs.edit().putBoolean(KEY_BUNDLED_SEEDED, true).apply() },
        )
    }

    private fun loadBundledProfile(openStream: () -> InputStream): DashProfile? =
        runCatching {
            openStream().use { stream ->
                DashProfileJsonCodec.fromStream(stream).getOrThrow()
            }
        }.onFailure { e ->
            AppLog.e(TAG, "Failed to load bundled default profile $DEFAULT_PROFILE_ASSET", e)
        }.getOrNull()

    private fun configure(
        dir: File,
        bundledSeeded: Boolean,
        bundledStream: (() -> InputStream)?,
        savedId: String?,
        onMarkSeeded: () -> Unit,
    ) {
        profilesDir = dir
        reloadProfiles()

        if (!bundledSeeded) {
            val hasExistingProfiles = profilesMap.isNotEmpty() ||
                dir.listFiles { f -> f.isFile && f.extension == "json" }?.isNotEmpty() == true
            if (hasExistingProfiles) {
                onMarkSeeded()
            } else if (bundledStream != null) {
                val seededProfile = loadBundledProfile(bundledStream)
                if (seededProfile != null && saveAndActivate(seededProfile).isSuccess) {
                    onMarkSeeded()
                    return
                }
            }
        } else if (bundledStream != null) {
            // Migrate legacy bundled standard_k1g profiles that still carry the redacted "DASH_" prefix.
            val existing = profilesMap["standard_k1g"]
            if (existing != null && existing.network.defaultSsidPrefix == "DASH_") {
                val bundled = loadBundledProfile(bundledStream)
                if (bundled != null && bundled.network.defaultSsidPrefix != "DASH_") {
                    val updated = existing.copy(
                        network = existing.network.copy(
                            defaultSsidPrefix = bundled.network.defaultSsidPrefix,
                        ),
                    )
                    runCatching {
                        File(dir, "standard_k1g.json").writeText(
                            DashProfileJsonCodec.toJson(updated),
                            Charsets.UTF_8,
                        )
                        reloadProfiles()
                    }
                }
            }
        }

        if (savedId != null && profilesMap.containsKey(savedId)) {
            selectProfile(savedId)
        } else if (profilesMap.isNotEmpty()) {
            selectProfile(profilesMap.keys.first())
        } else {
            _activeProfile.value = DashProfile()
        }
    }

    @Synchronized
    fun reloadProfiles() {
        if (!::profilesDir.isInitialized) return
        profilesMap.clear()

        profilesDir.listFiles { f -> f.isFile && f.extension == "json" }?.forEach { file ->
            runCatching {
                file.inputStream().use { stream ->
                    DashProfileJsonCodec.fromStream(stream).onSuccess { profile ->
                        profilesMap[profile.id] = profile
                    }.onFailure { e ->
                        AppLog.e(TAG, "Failed to load profile ${file.name}", e)
                    }
                }
            }.onFailure { e ->
                AppLog.e(TAG, "Failed to read profile ${file.name}", e)
            }
        }

        updateSummaries()
    }

    private fun updateSummaries() {
        _availableProfiles.value = profilesMap.values.map {
            DashProfileSummary(
                id = it.id,
                name = it.name,
                description = it.description,
                firmwareVersion = it.firmwareVersion,
                width = it.display.width,
                height = it.display.height,
                shape = it.display.shape,
                gatewayIp = it.network.gatewayIp,
                ssidPrefix = it.network.defaultSsidPrefix,
                authType = it.protocol.authType,
                maneuverCount = it.maneuvers.size,
                inputCount = it.inputs.size,
            )
        }.sortedBy { it.name.lowercase() }
    }

    @Synchronized
    fun selectProfile(id: String): Boolean {
        val target = profilesMap[id] ?: return false
        _activeProfile.value = target
        prefs?.edit()?.putString(KEY_ACTIVE_PROFILE_ID, target.id)?.apply()
        return true
    }

    @Synchronized
    fun importProfile(stream: InputStream): Result<DashProfile> {
        return DashProfileJsonCodec.fromStream(stream).mapCatching { parsed ->
            saveAndActivate(parsed).getOrThrow()
        }
    }

    @Synchronized
    fun saveAndActivate(profile: DashProfile): Result<DashProfile> = runCatching {
        if (!::profilesDir.isInitialized) {
            throw IllegalStateException("DashProfileRepository is not initialized.")
        }
        DashProfileValidator.validate(profile)
        val sanitizedId = profile.id.replace(Regex("[^a-z0-9_-]"), "")
        if (sanitizedId.isBlank() || sanitizedId != profile.id) {
            throw IllegalArgumentException("Profile ID is empty or invalid.")
        }

        val targetFile = File(profilesDir, "$sanitizedId.json")
        val tempFile = File(profilesDir, "$sanitizedId.json.tmp")
        val canonicalDir = profilesDir.canonicalPath
        val canonicalPath = targetFile.canonicalPath
        val canonicalTempPath = tempFile.canonicalPath
        if (!canonicalPath.startsWith("$canonicalDir${File.separator}") ||
            !canonicalTempPath.startsWith("$canonicalDir${File.separator}")
        ) {
            throw SecurityException("Path traversal attempt in profile ID.")
        }

        val jsonContent = DashProfileJsonCodec.toJson(profile)
        try {
            tempFile.writeText(jsonContent, Charsets.UTF_8)
            if (!tempFile.renameTo(targetFile)) {
                targetFile.writeText(jsonContent, Charsets.UTF_8)
                tempFile.delete()
            }
        } catch (e: Throwable) {
            tempFile.delete()
            throw e
        }

        reloadProfiles()
        selectProfile(profile.id)
        profile
    }

    @Synchronized
    fun deleteCustomProfile(id: String): Boolean {
        if (!::profilesDir.isInitialized || !ID_REGEX.matches(id)) return false
        val targetFile = File(profilesDir, "$id.json")
        val canonicalPath = runCatching { targetFile.canonicalPath }.getOrNull() ?: return false
        val canonicalDir = runCatching { profilesDir.canonicalPath }.getOrNull() ?: return false
        if (!canonicalPath.startsWith("$canonicalDir${File.separator}")) return false

        if (targetFile.exists() && targetFile.delete()) {
            reloadProfiles()
            if (_activeProfile.value.id == id) {
                val next = profilesMap.values.firstOrNull()
                if (next != null) {
                    selectProfile(next.id)
                } else {
                    _activeProfile.value = DashProfile()
                    prefs?.edit()?.remove(KEY_ACTIVE_PROFILE_ID)?.apply()
                }
            }
            return true
        }
        return false
    }

    fun hasProfile(): Boolean = _activeProfile.value.id.isNotBlank()

    @androidx.annotation.VisibleForTesting
    internal fun configureForTest(
        profilesDir: File,
        bundledSeeded: Boolean = false,
        bundledStream: (() -> InputStream)? = null,
        savedId: String? = null,
        onMarkSeeded: () -> Unit = {},
    ) {
        synchronized(this) {
            prefs = null
            configure(
                dir = profilesDir,
                bundledSeeded = bundledSeeded,
                bundledStream = bundledStream,
                savedId = savedId,
                onMarkSeeded = onMarkSeeded,
            )
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun resetForTest() {
        synchronized(this) {
            prefs = null
            profilesMap.clear()
            _activeProfile.value = DashProfile()
            _availableProfiles.value = emptyList()
        }
    }

    @androidx.annotation.VisibleForTesting
    internal fun setActiveProfileForTest(profile: DashProfile) {
        _activeProfile.value = profile
    }
}
