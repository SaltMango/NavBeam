// Copied from OpenCfMoto (AGPL-3.0): app/src/main/java/dev/zanderp/opencfmoto/aa/DrivingStatusEvent.kt, commit 0abbe2a.
// Changes: package only.
// Ported from headunit-revived (AGPLv3): aap/protocol/messages/DrivingStatusEvent.kt
package io.github.saltmango.navbeam.aa

import com.google.protobuf.Message
import io.github.saltmango.navbeam.aa.proto.Sensors

class DrivingStatusEvent(status: Sensors.SensorBatch.DrivingStatusData.Status)
    : AapMessage(Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_EVENT_VALUE, makeProto(status)) {

    companion object {
        private fun makeProto(status: Sensors.SensorBatch.DrivingStatusData.Status): Message =
            Sensors.SensorBatch.newBuilder()
                .addDrivingStatus(Sensors.SensorBatch.DrivingStatusData.newBuilder().setStatus(status.number))
                .build()
    }
}

class ParkingBrakeEvent(engaged: Boolean) :
    AapMessage(Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_EVENT_VALUE, makeProto(engaged)) {

    companion object {
        private fun makeProto(engaged: Boolean): Message =
            Sensors.SensorBatch.newBuilder()
                .addParkingbrakeData(Sensors.SensorBatch.ParkingBrakeData.newBuilder().setIsEngaged(engaged))
                .build()
    }
}

class CarSpeedEvent(speedRaw: Int) :
    AapMessage(Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_EVENT_VALUE, makeProto(speedRaw)) {

    companion object {
        private fun makeProto(speedRaw: Int): Message =
            Sensors.SensorBatch.newBuilder()
                .addSpeedData(Sensors.SensorBatch.SpeedData.newBuilder().setSpeedE6(speedRaw))
                .build()
    }
}

class GearEvent(gear: Sensors.SensorBatch.GearData.GEAR) :
    AapMessage(Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_EVENT_VALUE, makeProto(gear)) {

    companion object {
        private fun makeProto(gear: Sensors.SensorBatch.GearData.GEAR): Message =
            Sensors.SensorBatch.newBuilder()
                .addGearData(Sensors.SensorBatch.GearData.newBuilder().setGear(gear))
                .build()
    }
}

class RpmEvent(rpm: Int) :
    AapMessage(Channel.ID_SEN, Sensors.SensorsMsgType.SENSOR_EVENT_VALUE, makeProto(rpm)) {

    companion object {
        private fun makeProto(rpm: Int): Message =
            Sensors.SensorBatch.newBuilder()
                .addRpm(Sensors.SensorBatch.RpmData.newBuilder().setRpm(rpm))
                .build()
    }
}
