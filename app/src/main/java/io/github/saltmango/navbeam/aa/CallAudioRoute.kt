package io.github.saltmango.navbeam.aa

/**
 * Formats audio device type identifiers for microphone/call route logging without exposing
 * device names or MAC addresses.
 */
object CallAudioRoute {
    private val DEVICES = mapOf(
        1 to "BUILTIN_EARPIECE",
        2 to "BUILTIN_SPEAKER",
        3 to "WIRED_HEADSET",
        4 to "WIRED_HEADPHONES",
        7 to "BLUETOOTH_SCO",
        8 to "BLUETOOTH_A2DP",
        22 to "USB_HEADSET",
        23 to "HEARING_AID",
        26 to "BLE_HEADSET",
        27 to "BLE_SPEAKER",
    )

    fun deviceName(type: Int?): String = if (type == null) "none" else DEVICES[type] ?: "type $type"

    fun microphoneLine(headsetType: Int?): String =
        "microphone: listening on ${headsetType?.let { "a Bluetooth headset (${deviceName(it)})" } ?: "the phone's own microphone"}"
}
