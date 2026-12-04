package io.github.saltmango.navbeam.core.map

import io.github.saltmango.navbeam.core.MapProviderMode
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.take
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MapSystemRegistryTest {
    @Test
    fun switchingReleasesPreviousSystemAndReactivatesOnReturn() = runTest {
        val registry = testMapRegistry(MapProviderMode.DIRECTIONS)
        val observed = mutableListOf<MapProviderMode>()
        val renderer = MapProviderMode.entries.associateWith {
            registry.systemFor(it).dashRenderer as RecordingDashRenderer
        }
        val directions = renderer.getValue(MapProviderMode.DIRECTIONS)
        val routes = renderer.getValue(MapProviderMode.ROUTES)
        val osm = renderer.getValue(MapProviderMode.OSM)
        launch {
            registry.activeSystem.take(4).collect { observed += it.mode }
        }
        runCurrent()
        assertEquals(1, directions.activations)
        registry.selectMode(MapProviderMode.ROUTES)
        assertEquals(1, directions.releases)
        assertEquals(1, routes.activations)
        runCurrent()
        registry.selectMode(MapProviderMode.OSM)
        assertEquals(1, routes.releases)
        assertEquals(1, osm.activations)
        runCurrent()
        registry.selectMode(MapProviderMode.OSM)
        assertEquals(1, osm.activations)
        assertEquals(0, osm.releases)
        registry.selectMode(MapProviderMode.DIRECTIONS)
        assertSame(registry.systemFor(MapProviderMode.DIRECTIONS), registry.activeSystem.value)
        assertEquals(2, directions.activations)
        assertEquals(1, osm.releases)
        runCurrent()
        registry.release()
        registry.release()
        assertEquals(2, directions.releases)
        assertEquals(1, routes.releases)
        assertEquals(1, osm.releases)
        assertEquals(
            listOf(MapProviderMode.DIRECTIONS, MapProviderMode.ROUTES, MapProviderMode.OSM, MapProviderMode.DIRECTIONS),
            observed,
        )
    }
}
