package io.github.saltmango.navbeam.dash.coordinator

import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Action
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Control
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Mode
import io.github.saltmango.navbeam.dash.coordinator.JoystickBindings.Slot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class JoystickBindingsTest {

    @Test
    fun `defaults match standard K1G behavior`() {
        val b = JoystickBindings.DEFAULT
        assertEquals(Action.ZOOM_IN, b[Slot(Mode.MAP, Control.LEFT)])
        assertEquals(Action.ZOOM_OUT, b[Slot(Mode.MAP, Control.RIGHT)])
        assertEquals(Action.NOTHING, b[Slot(Mode.MAP, Control.DOWN)])
        assertEquals(Action.PREVIOUS_SONG, b[Slot(Mode.MEDIA, Control.LEFT)])
        assertEquals(Action.NEXT_SONG, b[Slot(Mode.MEDIA, Control.RIGHT)])
        assertEquals(Action.VOLUME_UP, b[Slot(Mode.MEDIA, Control.UP)])
        assertEquals(Action.VOLUME_DOWN, b[Slot(Mode.MEDIA, Control.DOWN)])
        assertEquals(Action.PLAY_PAUSE, b[Slot(Mode.MEDIA, Control.CENTER)])
    }

    @Test
    fun `encode and decode round-trip custom choices only`() {
        val custom = JoystickBindings.DEFAULT
            .with(Slot(Mode.MAP, Control.LEFT), Action.ZOOM_OUT)
            .with(Slot(Mode.MEDIA, Control.CENTER), Action.NEXT_SONG)
        val encoded = custom.encode()
        assertEquals("map.left=ZOOM_OUT;media.center=NEXT_SONG", encoded)

        val decoded = JoystickBindings.decode(encoded)
        assertEquals(Action.ZOOM_OUT, decoded[Slot(Mode.MAP, Control.LEFT)])
        assertEquals(Action.NEXT_SONG, decoded[Slot(Mode.MEDIA, Control.CENTER)])
        assertEquals(Action.PREVIOUS_SONG, decoded[Slot(Mode.MEDIA, Control.LEFT)])
    }

    @Test
    fun `setting slot back to default drops it from encoded string`() {
        val updated = JoystickBindings.DEFAULT
            .with(Slot(Mode.MAP, Control.LEFT), Action.ZOOM_OUT)
            .with(Slot(Mode.MAP, Control.LEFT), Action.ZOOM_IN)
        assertEquals("", updated.encode())
    }

    @Test
    fun `map up and center remain locked`() {
        assertTrue(JoystickBindings.isLocked(Slot(Mode.MAP, Control.UP)))
        assertTrue(JoystickBindings.isLocked(Slot(Mode.MAP, Control.CENTER)))
        assertFalse(JoystickBindings.isLocked(Slot(Mode.MAP, Control.DOWN)))

        val attempted = JoystickBindings.DEFAULT
            .with(Slot(Mode.MAP, Control.UP), Action.PLAY_PAUSE)
            .with(Slot(Mode.MAP, Control.CENTER), Action.ZOOM_IN)
        assertEquals("", attempted.encode())
        assertEquals(Action.NOTHING, attempted[Slot(Mode.MAP, Control.UP)])
        assertEquals(Action.NOTHING, attempted[Slot(Mode.MAP, Control.CENTER)])
    }

    @Test
    fun `decode ignores unknown slots and actions`() {
        val decoded = JoystickBindings.decode("bad=ZOOM_IN;map.left=NOT_AN_ACTION;media.up=PLAY_PAUSE")
        assertEquals(Action.ZOOM_IN, decoded[Slot(Mode.MAP, Control.LEFT)])
        assertEquals(Action.PLAY_PAUSE, decoded[Slot(Mode.MEDIA, Control.UP)])
    }

    @Test
    fun `slotForCode maps standard K1G hardware codes`() {
        val inputs = mapOf(
            "callAnswer" to 0x06,
            "callReject" to 0x07,
            "mapZoomIn" to 0x14,
            "mapZoomOut" to 0x13,
            "mediaNext" to 0x09,
            "mediaPrev" to 0x0A,
        )
        assertEquals(Slot(Mode.MAP, Control.LEFT), JoystickBindings.slotForCode(0x14, inputs))
        assertEquals(Slot(Mode.MAP, Control.RIGHT), JoystickBindings.slotForCode(0x13, inputs))
        assertEquals(Slot(Mode.MAP, Control.DOWN), JoystickBindings.slotForCode(0x15, inputs))
        assertEquals(Slot(Mode.MEDIA, Control.CENTER), JoystickBindings.slotForCode(0x05, inputs))
        assertEquals(Slot(Mode.MEDIA, Control.RIGHT), JoystickBindings.slotForCode(0x09, inputs))
        assertEquals(Slot(Mode.MEDIA, Control.LEFT), JoystickBindings.slotForCode(0x0A, inputs))
        assertEquals(Slot(Mode.MEDIA, Control.UP), JoystickBindings.slotForCode(0x06, inputs))
        assertEquals(Slot(Mode.MEDIA, Control.DOWN), JoystickBindings.slotForCode(0x07, inputs))
    }
}
