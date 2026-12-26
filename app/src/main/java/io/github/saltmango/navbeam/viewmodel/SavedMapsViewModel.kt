package io.github.saltmango.navbeam.viewmodel

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.maps.JourneyMap
import io.github.saltmango.navbeam.maps.JourneyMapRepository
import io.github.saltmango.navbeam.maps.JourneyMapStyle
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface SavedMapsEvent {
    data class ShowToast(val message: String) : SavedMapsEvent
    data class LaunchIntent(val intent: Intent, val fallbackToast: String) : SavedMapsEvent
}

data class SavedMapsUiState(
    val maps: List<JourneyMap> = emptyList(),
    val units: String = "Kilometres",
    val selectedSid: String? = null,
    val busySid: String? = null,
    val imageRevision: Long = 0L,
) {
    val selectedMap: JourneyMap? get() = selectedSid?.let { id -> maps.firstOrNull { it.sid == id } }
}

/** Manages saved journey maps captured via Cast Tracker Mode, including poster regeneration, sharing, and deletion. */
class SavedMapsViewModel(
    private val repo: JourneyMapRepository,
    private val unitsProvider: () -> String,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SavedMapsUiState(units = unitsProvider()))
    val uiState: StateFlow<SavedMapsUiState> = _uiState.asStateFlow()

    private val _events = MutableSharedFlow<SavedMapsEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<SavedMapsEvent> = _events.asSharedFlow()

    init {
        reload()
        viewModelScope.launch {
            repo.revision.collect { rev ->
                reload(rev)
            }
        }
    }

    fun refresh() = reload(_uiState.value.imageRevision)

    fun selectMap(sid: String?) {
        _uiState.update { it.copy(selectedSid = sid) }
    }

    fun imageFileFor(map: JourneyMap): File? = repo.imageFile(map)

    fun updateMapDetails(
        map: JourneyMap,
        title: String,
        notes: String,
        style: JourneyMapStyle = map.style,
        routeColorArgb: Int = map.routeColorArgb,
    ) {
        if (_uiState.value.busySid != null) return
        viewModelScope.launch {
            _uiState.update { it.copy(busySid = map.sid) }
            try {
                val units = unitsProvider()
                val updated = repo.updateAndRerender(
                    sid = map.sid,
                    title = title,
                    notes = notes,
                    style = style,
                    routeColorArgb = routeColorArgb,
                    units = units,
                )
                if (updated != null) {
                    _uiState.update { it.copy(imageRevision = it.imageRevision + 1) }
                    _events.tryEmit(SavedMapsEvent.ShowToast("Map updated"))
                } else {
                    _events.tryEmit(SavedMapsEvent.ShowToast("Map no longer exists"))
                }
            } finally {
                _uiState.update { it.copy(busySid = null) }
            }
        }
    }

    fun setMapStyle(map: JourneyMap, style: JourneyMapStyle) {
        if (map.style == style) return
        updateMapDetails(map = map, title = map.title, notes = map.notes, style = style)
    }

    fun shareMapImage(map: JourneyMap) {
        viewModelScope.launch {
            _uiState.update { it.copy(busySid = map.sid) }
            try {
                val result = repo.createShareImageIntent(map, unitsProvider())
                result.onSuccess { intent ->
                    _events.tryEmit(SavedMapsEvent.LaunchIntent(intent, "No app available to share image"))
                }.onFailure { err ->
                    _events.tryEmit(SavedMapsEvent.ShowToast(err.message ?: "Unable to share map image"))
                }
            } finally {
                _uiState.update { it.copy(busySid = null) }
            }
        }
    }

    fun shareGpx(map: JourneyMap) {
        viewModelScope.launch {
            _uiState.update { it.copy(busySid = map.sid) }
            try {
                val result = repo.createShareGpxIntent(map)
                result.onSuccess { intent ->
                    _events.tryEmit(SavedMapsEvent.LaunchIntent(intent, "No app available to share GPX"))
                }.onFailure { err ->
                    _events.tryEmit(SavedMapsEvent.ShowToast(err.message ?: "Unable to export GPX"))
                }
            } finally {
                _uiState.update { it.copy(busySid = null) }
            }
        }
    }

    fun saveToGallery(map: JourneyMap) {
        viewModelScope.launch {
            _uiState.update { it.copy(busySid = map.sid) }
            try {
                val result = repo.saveToGallery(map, unitsProvider())
                result.onSuccess { path ->
                    _events.tryEmit(SavedMapsEvent.ShowToast("Saved to $path"))
                }.onFailure { err ->
                    _events.tryEmit(SavedMapsEvent.ShowToast(err.message ?: "Unable to save image to gallery"))
                }
            } finally {
                _uiState.update { it.copy(busySid = null) }
            }
        }
    }

    fun deleteMap(map: JourneyMap) {
        viewModelScope.launch {
            repo.delete(map)
            _uiState.update { state ->
                state.copy(selectedSid = if (state.selectedSid == map.sid) null else state.selectedSid)
            }
            _events.tryEmit(SavedMapsEvent.ShowToast("Saved map deleted"))
        }
    }

    private fun reload(rev: Long = 0L) = viewModelScope.launch {
        val loaded = withContext(dispatchers.io) { repo.list() }
        val units = unitsProvider()
        _uiState.update { state ->
            val validSelection = state.selectedSid?.takeIf { id -> loaded.any { it.sid == id } }
            state.copy(
                maps = loaded,
                units = units,
                selectedSid = validSelection,
                imageRevision = maxOf(state.imageRevision, rev),
            )
        }
    }
}
