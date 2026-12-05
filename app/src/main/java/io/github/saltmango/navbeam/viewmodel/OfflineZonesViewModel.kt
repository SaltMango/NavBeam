package io.github.saltmango.navbeam.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.nav.offline.IndiaZone
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class OfflineZoneItemUi(
    val zone: IndiaZone,
    val state: ZoneDownloadState,
    val isHighlighted: Boolean = false,
)

data class OfflineZonesUiState(
    val zones: List<OfflineZoneItemUi> = emptyList(),
    val downloadedCount: Int = 0,
    val totalUsedBytes: Long = 0L,
    val statusMessage: String? = null,
)

class OfflineZonesViewModel(
    private val zoneStore: OfflineZoneStore,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    private val highlightedZone = MutableStateFlow<IndiaZone?>(null)
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<OfflineZonesUiState> = combine(
        zoneStore.zonesState,
        highlightedZone,
        statusMessage,
    ) { statesMap, highlighted, message ->
        val items = IndiaZone.entries.map { zone ->
            OfflineZoneItemUi(
                zone = zone,
                state = statesMap[zone] ?: ZoneDownloadState.NotDownloaded,
                isHighlighted = zone == highlighted,
            )
        }
        val downloadedStates = items.mapNotNull { it.state as? ZoneDownloadState.Downloaded }
        val partialBytes = items.mapNotNull { it.state as? ZoneDownloadState.Partial }.sumOf { it.downloadedBytes }
        OfflineZonesUiState(
            zones = items,
            downloadedCount = downloadedStates.size,
            totalUsedBytes = downloadedStates.sumOf { it.totalBytes } + partialBytes,
            statusMessage = message,
        )
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = OfflineZonesUiState(
            zones = IndiaZone.entries.map { OfflineZoneItemUi(it, ZoneDownloadState.NotDownloaded) },
        ),
    )

    fun setHighlightedZone(zoneId: String?) {
        highlightedZone.value = IndiaZone.fromId(zoneId)
    }

    fun downloadZone(zone: IndiaZone) {
        statusMessage.value = null
        zoneStore.downloadZone(zone)
    }

    fun cancelDownload(zone: IndiaZone) {
        zoneStore.cancelDownload(zone)
    }

    fun deleteZone(zone: IndiaZone) {
        statusMessage.value = null
        zoneStore.deleteZone(zone)
    }

    fun importZoneFile(zone: IndiaZone, uriString: String, displayName: String?) {
        viewModelScope.launch(dispatchers.io) {
            val result = zoneStore.importZoneFile(zone, uriString, displayName)
            statusMessage.value = result.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Failed to import offline file." },
            )
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }
}
