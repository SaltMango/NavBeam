package io.github.saltmango.navbeam.viewmodel

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.saltmango.navbeam.core.AppDispatchers
import io.github.saltmango.navbeam.rides.Ride
import io.github.saltmango.navbeam.rides.RideRepository
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Recorded rides for RidesScreen. Rides are written by the dash connection coordinator on disconnect. */
class RidesViewModel(
    private val repo: RideRepository,
    private val dispatchers: AppDispatchers = AppDispatchers,
) : ViewModel() {

    private val _rides = MutableStateFlow<List<Ride>>(emptyList())
    val rides = _rides.asStateFlow()

    init {
        reload()
        viewModelScope.launch { repo.revision.collect { reload() } }
    }

    private fun reload() = viewModelScope.launch {
        _rides.value = withContext(dispatchers.io) { repo.rides() }
    }

    fun deleteRide(r: Ride) = viewModelScope.launch {
        withContext(dispatchers.io) { repo.deleteRide(r) }
    }
}
