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
        val totalBytes: Long,
        val downloadedAtMs: Long,
    ) : ZoneDownloadState

    data class Failed(
        val message: String,
    ) : ZoneDownloadState
}

/**
 * Abstraction for managing downloaded regional India offline map packs.
 */
interface OfflineZoneStore {
    val zonesState: StateFlow<Map<IndiaZone, ZoneDownloadState>>
    val downloadedZones: StateFlow<Set<IndiaZone>>

    fun downloadZone(zone: IndiaZone)
    fun cancelDownload(zone: IndiaZone)
    fun deleteZone(zone: IndiaZone)
    suspend fun importZoneFile(zone: IndiaZone, uriString: String, displayName: String?): Result<String>

    fun mapFileFor(zone: IndiaZone): File?
    fun poiFileFor(zone: IndiaZone): File?
    fun segmentsDirFor(zone: IndiaZone): File?
}
