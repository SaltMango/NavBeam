package io.github.saltmango.navbeam.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.nav.offline.OfflineCatalogState
import io.github.saltmango.navbeam.nav.offline.OfflineZoneStore
import io.github.saltmango.navbeam.nav.offline.ZoneDownloadState
import io.github.saltmango.navbeam.nav.offline.ZoneKey
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class OfflineZoneItemUi(
    val key: ZoneKey,
    val name: String,
    val coverage: String,
    val sizeBytes: Long,
    val state: ZoneDownloadState,
    val hasUpdate: Boolean = false,
    val isHighlighted: Boolean = false,
)

data class OfflineCountryGroupUi(
    val countryId: String,
    val countryName: String,
    val version: String,
    val zones: List<OfflineZoneItemUi>,
    val installedCount: Int,
    val isExpanded: Boolean,
)

data class OfflineZonesUiState(
    val countries: List<OfflineCountryGroupUi> = emptyList(),
    val downloadedCount: Int = 0,
    val totalZonesCount: Int = 0,
    val totalUsedBytes: Long = 0L,
    val isCatalogLoading: Boolean = false,
    val isCatalogFromCache: Boolean = false,
    val catalogError: String? = null,
    val statusMessage: String? = null,
)

class OfflineZonesViewModel(
    private val zoneStore: OfflineZoneStore,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    private val highlightedZoneKey = MutableStateFlow<ZoneKey?>(null)
    private val collapsedCountryIds = MutableStateFlow<Set<String>>(emptySet())
    private val statusMessage = MutableStateFlow<String?>(null)

    val uiState: StateFlow<OfflineZonesUiState> = combine(
        zoneStore.catalogState,
        zoneStore.zonesState,
        highlightedZoneKey,
        collapsedCountryIds,
        statusMessage,
    ) { catalogState, statesMap, highlighted, collapsed, message ->
        buildUiState(catalogState, statesMap, highlighted, collapsed, message)
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5_000),
        initialValue = buildUiState(
            catalogState = zoneStore.catalogState.value,
            statesMap = zoneStore.zonesState.value,
            highlighted = null,
            collapsed = emptySet(),
            message = null,
        ),
    )

    fun refreshCatalog(force: Boolean = false) {
        zoneStore.refreshCatalog(force)
    }

    fun toggleCountryExpanded(countryId: String) {
        collapsedCountryIds.update { current ->
            if (countryId in current) current - countryId else current + countryId
        }
    }

    fun setHighlightedZone(rawKeyOrZoneId: String?) {
        val raw = rawKeyOrZoneId?.trim()?.takeIf { it.isNotEmpty() }
        val resolved = if (raw == null) {
            null
        } else {
            ZoneKey.parse(raw) ?: zoneStore.catalogState.value.catalog?.allZones()
                ?.firstOrNull { it.id.equals(raw, ignoreCase = true) }
                ?.key
        }
        highlightedZoneKey.value = resolved
        if (resolved != null) {
            collapsedCountryIds.update { it - resolved.countryId }
        }
    }

    fun downloadZone(key: ZoneKey) {
        statusMessage.value = null
        zoneStore.downloadZone(key)
    }

    fun cancelDownload(key: ZoneKey) {
        zoneStore.cancelDownload(key)
    }

    fun deleteZone(key: ZoneKey) {
        statusMessage.value = null
        zoneStore.deleteZone(key)
    }

    fun importZoneFile(key: ZoneKey, uriString: String, displayName: String?) {
        viewModelScope.launch(dispatchers.io) {
            val result = zoneStore.importZoneFile(key, uriString, displayName)
            statusMessage.value = result.fold(
                onSuccess = { it },
                onFailure = { it.message ?: "Failed to import offline file." },
            )
        }
    }

    fun clearStatusMessage() {
        statusMessage.value = null
    }

    private fun buildUiState(
        catalogState: OfflineCatalogState,
        statesMap: Map<ZoneKey, ZoneDownloadState>,
        highlighted: ZoneKey?,
        collapsed: Set<String>,
        message: String?,
    ): OfflineZonesUiState {
        val catalog = catalogState.catalog
        val seenKeys = HashSet<ZoneKey>()
        val groups = ArrayList<OfflineCountryGroupUi>()

        if (catalog != null) {
            for (country in catalog.countries) {
                val items = country.zones.map { zone ->
                    seenKeys.add(zone.key)
                    val state = statesMap[zone.key] ?: ZoneDownloadState.NotDownloaded
                    val hasUpdate = state is ZoneDownloadState.Downloaded &&
                        (state.installed.sha256 != zone.sha256 ||
                            state.installed.version != country.version)
                    OfflineZoneItemUi(
                        key = zone.key,
                        name = zone.name,
                        coverage = zone.coverage,
                        sizeBytes = zone.sizeBytes,
                        state = state,
                        hasUpdate = hasUpdate,
                        isHighlighted = zone.key == highlighted,
                    )
                }
                val installedCount = items.count { it.state is ZoneDownloadState.Downloaded }
                groups += OfflineCountryGroupUi(
                    countryId = country.id,
                    countryName = country.name,
                    version = country.version,
                    zones = items,
                    installedCount = installedCount,
                    isExpanded = country.id !in collapsed,
                )
            }
        }

        // Preserve visibility of installed or partial zones on disk even if offline with no cached
        // catalog or if a previously installed zone is no longer listed in the remote catalog.
        val extraByCountry = LinkedHashMap<String, MutableList<Pair<ZoneKey, ZoneDownloadState>>>()
        for ((key, state) in statesMap) {
            if (key in seenKeys) continue
            if (state is ZoneDownloadState.NotDownloaded) continue
            extraByCountry.getOrPut(key.countryId) { mutableListOf() }.add(key to state)
        }

        for ((countryId, entries) in extraByCountry) {
            val extraItems = entries.map { (key, state) ->
                val installed = (state as? ZoneDownloadState.Downloaded)?.installed
                OfflineZoneItemUi(
                    key = key,
                    name = installed?.name ?: key.zoneId,
                    coverage = installed?.coverage.orEmpty(),
                    sizeBytes = installed?.totalBytes ?: 0L,
                    state = state,
                    hasUpdate = false,
                    isHighlighted = key == highlighted,
                )
            }
            val existingIdx = groups.indexOfFirst { it.countryId == countryId }
            if (existingIdx >= 0) {
                val existing = groups[existingIdx]
                val combinedZones = existing.zones + extraItems
                groups[existingIdx] = existing.copy(
                    zones = combinedZones,
                    installedCount = combinedZones.count { it.state is ZoneDownloadState.Downloaded },
                )
            } else {
                val firstInstalled = entries.firstNotNullOfOrNull {
                    (it.second as? ZoneDownloadState.Downloaded)?.installed
                }
                val countryName = firstInstalled?.countryName
                    ?: countryId.replaceFirstChar { it.uppercaseChar() }
                groups += OfflineCountryGroupUi(
                    countryId = countryId,
                    countryName = countryName,
                    version = firstInstalled?.version.orEmpty(),
                    zones = extraItems,
                    installedCount = extraItems.count { it.state is ZoneDownloadState.Downloaded },
                    isExpanded = countryId !in collapsed,
                )
            }
        }

        val allItems = groups.flatMap { it.zones }
        val downloadedStates = allItems.mapNotNull { it.state as? ZoneDownloadState.Downloaded }
        val partialBytes = allItems.mapNotNull { it.state as? ZoneDownloadState.Partial }
            .sumOf { it.downloadedBytes }

        return OfflineZonesUiState(
            countries = groups,
            downloadedCount = downloadedStates.size,
            totalZonesCount = allItems.size,
            totalUsedBytes = downloadedStates.sumOf { it.totalBytes } + partialBytes,
            isCatalogLoading = catalogState.isLoading,
            isCatalogFromCache = catalogState.isFromCache,
            catalogError = catalogState.errorMessage,
            statusMessage = message,
        )
    }
}
