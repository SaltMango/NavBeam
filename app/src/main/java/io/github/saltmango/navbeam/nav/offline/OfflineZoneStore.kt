package io.github.saltmango.navbeam.nav.offline

import kotlinx.coroutines.flow.StateFlow
import java.io.File

sealed interface ZoneDownloadState {
    data object NotDownloaded : ZoneDownloadState

    data class Downloading(
        val downloadedBytes: Long,
        val totalBytes: Long,
        val currentStep: String,
    ) : ZoneDownloadState {
        val progress: Float
            get() = if (totalBytes > 0L) (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f) else 0f
    }

    data class Partial(
        val downloadedBytes: Long,
    ) : ZoneDownloadState

    data class Downloaded(
        val installed: InstalledZone,
    ) : ZoneDownloadState {
        val totalBytes: Long get() = installed.totalBytes
        val downloadedAtMs: Long get() = installed.downloadedAtMs
    }

    data class Failed(
        val message: String,
    ) : ZoneDownloadState
}

/**
 * Abstraction for managing the dynamic GitHub offline map catalog and installed zone packs,
 * keyed by `"{country.id}/{zone.id}"` ([ZoneKey]).
 */
interface OfflineZoneStore {
    val catalogState: StateFlow<OfflineCatalogState>
    val zonesState: StateFlow<Map<ZoneKey, ZoneDownloadState>>
    val downloadedZones: StateFlow<Set<InstalledZone>>

    fun refreshCatalog(force: Boolean = false)
    fun downloadZone(key: ZoneKey)
    fun cancelDownload(key: ZoneKey)
    fun deleteZone(key: ZoneKey)
    suspend fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?): Result<String>

    fun mapFileFor(key: ZoneKey): File?
    fun poiFileFor(key: ZoneKey): File?
    fun segmentsDirFor(key: ZoneKey): File?
}
