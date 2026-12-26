package io.github.saltmango.navbeam.aa

import io.github.saltmango.navbeam.aa.proto.Sensors

/** Driving status presets sent to Android Auto on the sensor channel ([Channel.ID_SEN]). */
enum class AaDrivingStatusPreset(
    val label: String,
    val protoStatus: Sensors.SensorBatch.DrivingStatusData.Status,
) {
    UNRESTRICTED("Unrestricted (0)", Sensors.SensorBatch.DrivingStatusData.Status.UNRESTRICTED),
    NO_KEYBOARD_INPUT("No Keyboard (2)", Sensors.SensorBatch.DrivingStatusData.Status.NO_KEYBOARD_INPUT),
    NO_VOICE_INPUT("No Voice (4)", Sensors.SensorBatch.DrivingStatusData.Status.NO_VOICE_INPUT),
    NO_CONFIG("No Config (8)", Sensors.SensorBatch.DrivingStatusData.Status.NO_CONFIG),
    LIMIT_MESSAGE_LEN("Limit Msg (16)", Sensors.SensorBatch.DrivingStatusData.Status.LIMIT_MESSAGE_LEN),
    FULLY_RESTRICTED("Restricted (31)", Sensors.SensorBatch.DrivingStatusData.Status.FULLY_RESTRICTED),
}

/** Gear presets sent on [Sensors.SensorType.GEAR]. */
enum class AaGearPreset(
    val label: String,
    val protoGear: Sensors.SensorBatch.GearData.GEAR,
) {
    PARK("Park", Sensors.SensorBatch.GearData.GEAR.PARK),
    NEUTRAL("Neutral", Sensors.SensorBatch.GearData.GEAR.NEUTRAL),
    DRIVE("Drive", Sensors.SensorBatch.GearData.GEAR.DRIVE),
}

/**
 * Developer tuning state for Android Auto's driving-restriction sensors and expected AAP signals.
 */
data class AaDevSignalTuning(
    val drivingStatus: AaDrivingStatusPreset = AaDrivingStatusPreset.UNRESTRICTED,
    val parkingBrakeEngaged: Boolean = true,
    val nightMode: Boolean = false,
    val announceParkingBrake: Boolean = false,
    val rightHandDrive: Boolean = false,
    val announceStopSignals: Boolean = false,
    val speedZero: Boolean = true,
    val rpmZero: Boolean = true,
    val gear: AaGearPreset = AaGearPreset.PARK,
)
