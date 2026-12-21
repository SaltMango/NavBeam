package io.github.saltmango.navbeam.rides

import io.github.saltmango.navbeam.core.AppDispatchers
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class RideRepositoryTest {

    private class FakeRideStore : RideStore {
        val items = linkedMapOf<String, Ride>()

        override fun rides(): List<Ride> = items.values.sortedByDescending { it.startMs }

        override fun upsertRide(r: Ride) {
            items[r.sid] = r
        }

        override fun deleteRideBySid(sid: String): Int =
            if (items.remove(sid) != null) 1 else 0
    }

    private fun testDispatchers(d: CoroutineDispatcher): AppDispatchers = object : AppDispatchers {
        override val main: CoroutineDispatcher = d
        override val io: CoroutineDispatcher = d
        override val default: CoroutineDispatcher = d
        override val location: CoroutineDispatcher = d
        override val rendering: CoroutineDispatcher = d
        override val encoder: CoroutineDispatcher = d
        override val networking: CoroutineDispatcher = d
    }

    private fun sampleRide(sid: String, startLocationName: String? = null) = Ride(
        sid = sid,
        startMs = 1000L,
        endMs = 2000L,
        distanceMeters = 5000.0,
        durationSec = 300L,
        avgSpeedMps = 16.0,
        maxSpeedMps = 22.0,
        startLat = 12.9716,
        startLng = 77.5946,
        startLocationName = startLocationName,
    )

    @Test
    fun addRide_resolvesStartLocationNameAndBumpsRevision() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeRideStore()
        val repo = RideRepository(
            store = store,
            resolveStartLocationName = { _, _ -> "MG Road, Bengaluru" },
            scope = this,
            dispatchers = testDispatchers(dispatcher),
        )

        repo.addRide(sampleRide("r1"))
        advanceUntilIdle()

        assertEquals(1L, repo.revision.value)
        assertEquals("MG Road, Bengaluru", repo.rides().single().startLocationName)
    }

    @Test
    fun addRide_fallsBackToUnknownLocationWhenGeocoderFailsOrReturnsBlank() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeRideStore()
        val repo = RideRepository(
            store = store,
            resolveStartLocationName = { _, _ -> throw IllegalStateException("offline") },
            scope = this,
            dispatchers = testDispatchers(dispatcher),
        )

        repo.addRide(sampleRide("r2"))
        advanceUntilIdle()

        assertEquals("Unknown Location", repo.rides().single().startLocationName)
    }

    @Test
    fun deleteRide_removesRideAndBumpsRevision() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeRideStore()
        val ride = sampleRide("r3", startLocationName = "Home")
        store.upsertRide(ride)
        val repo = RideRepository(
            store = store,
            resolveStartLocationName = { _, _ -> null },
            scope = this,
            dispatchers = testDispatchers(dispatcher),
        )

        repo.deleteRide(ride)
        assertEquals(0, repo.rides().size)
        assertEquals(1L, repo.revision.value)
    }

    @Test
    fun addRide_supportsSuspendingGeocoderResolver() = runTest {
        val dispatcher = StandardTestDispatcher(testScheduler)
        val store = FakeRideStore()
        val repo = RideRepository(
            store = store,
            resolveStartLocationName = { _, _ ->
                kotlinx.coroutines.yield()
                "Cubbon Park, Bengaluru"
            },
            scope = this,
            dispatchers = testDispatchers(dispatcher),
        )

        repo.addRide(sampleRide("r4"))
        advanceUntilIdle()

        assertEquals("Cubbon Park, Bengaluru", repo.rides().single().startLocationName)
    }
}
