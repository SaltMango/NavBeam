package io.github.saltmango.navbeam.core.map

import io.github.saltmango.navbeam.core.MapProviderMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Serializes activation and release before publishing the new provider to consumers. */
class MapSystemRegistry(systems: Map<MapProviderMode, MapSystem>, initialMode: MapProviderMode) {
    private val systems = systems.toMap().also { registered ->
        require(registered.all { (mode, system) -> mode == system.mode })
    }
    private val _activeSystem = MutableStateFlow(systemFor(initialMode).also(MapSystem::activate))
    val activeSystem: StateFlow<MapSystem> = _activeSystem.asStateFlow()
    private var released = false

    fun systemFor(mode: MapProviderMode): MapSystem = systems.getValue(mode)

    @Synchronized
    fun selectMode(mode: MapProviderMode) {
        check(!released) { "Map system registry is released." }
        val previous = _activeSystem.value
        if (previous.mode == mode) return
        val next = systemFor(mode)
        previous.release()
        next.activate()
        _activeSystem.value = next
    }

    @Synchronized
    fun release() {
        if (released) return
        released = true
        _activeSystem.value.release()
    }
}
