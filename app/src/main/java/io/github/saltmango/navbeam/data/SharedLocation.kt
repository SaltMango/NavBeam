package io.github.saltmango.navbeam.data

/**
 * Represents a destination for routing. 
 * Replaced the old "Share-only" location model with a direct coordinate-first model.
 */
data class SharedLocation(
    val name: String,
    val lat: Double,
    val lng: Double,
)
