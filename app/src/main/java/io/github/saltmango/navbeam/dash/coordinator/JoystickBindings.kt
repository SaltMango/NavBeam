package io.github.saltmango.navbeam.dash.coordinator

/**
 * Rider-configurable mapping of the dash handlebar joystick in Map and Media modes.
 *
 * Only non-default choices are stored ([encode]); any slot without a saved choice uses [defaultOf].
 * Map mode UP (dash's own Back / Exit navigation prompt) and CENTER (switches dash to Media mode)
 * are hardware-controlled and stay locked.
 *
 * Active/ringing calls take priority over this page inside [DashHardwareInputBridge].
 */
data class JoystickBindings(private val chosen: Map<Slot, Action> = emptyMap()) {

    enum class Mode { MAP, MEDIA }

    enum class Control { LEFT, RIGHT, UP, DOWN, CENTER }

    enum class Action(val label: String, val shortLabel: String) {
        NOTHING("Nothing", "—"),
        ZOOM_IN("Zoom in", "Zoom +"),
        ZOOM_OUT("Zoom out", "Zoom −"),
        NEXT_SONG("Next song", "Next"),
        PREVIOUS_SONG("Previous song", "Prev"),
        PLAY_PAUSE("Play / Pause", "Play/Pause"),
        VOLUME_UP("Volume up", "Vol +"),
        VOLUME_DOWN("Volume down", "Vol −"),
    }

    data class Slot(val mode: Mode, val control: Control) {
        val key: String get() = "${mode.name.lowercase()}.${control.name.lowercase()}"
    }

    operator fun get(slot: Slot): Action =
        if (isLocked(slot)) Action.NOTHING else chosen[slot] ?: defaultOf(slot)

    fun with(slot: Slot, action: Action): JoystickBindings = when {
        isLocked(slot) -> JoystickBindings(chosen - slot)
        action == defaultOf(slot) -> JoystickBindings(chosen - slot)
        else -> JoystickBindings(chosen + (slot to action))
    }

    fun encode(): String =
        SLOTS.filter { it in chosen }.joinToString(";") { "${it.key}=${chosen.getValue(it).name}" }

    companion object {
        val SLOTS: List<Slot> = Mode.entries.flatMap { mode ->
            Control.entries.map { control -> Slot(mode, control) }
        }

        val DEFAULT = JoystickBindings()

        val LOCKED: Set<Pair<Mode, Control>> = setOf(
            Mode.MAP to Control.UP,
            Mode.MAP to Control.CENTER,
        )

        fun isLocked(slot: Slot): Boolean = (slot.mode to slot.control) in LOCKED

        private val DEFAULTS: Map<Slot, Action> = mapOf(
            Slot(Mode.MAP, Control.LEFT) to Action.ZOOM_IN,
            Slot(Mode.MAP, Control.RIGHT) to Action.ZOOM_OUT,
            Slot(Mode.MAP, Control.DOWN) to Action.NOTHING,
            Slot(Mode.MEDIA, Control.LEFT) to Action.PREVIOUS_SONG,
            Slot(Mode.MEDIA, Control.RIGHT) to Action.NEXT_SONG,
            Slot(Mode.MEDIA, Control.UP) to Action.VOLUME_UP,
            Slot(Mode.MEDIA, Control.DOWN) to Action.VOLUME_DOWN,
            Slot(Mode.MEDIA, Control.CENTER) to Action.PLAY_PAUSE,
        )

        fun defaultOf(slot: Slot): Action = DEFAULTS[slot] ?: Action.NOTHING

        private val BY_KEY: Map<String, Slot> = SLOTS.associateBy { it.key }

        fun decode(text: String): JoystickBindings {
            if (text.isBlank()) return DEFAULT
            val entries = text.split(';').mapNotNull { entry ->
                val (key, name) = entry.split('=', limit = 2).takeIf { it.size == 2 } ?: return@mapNotNull null
                val slot = BY_KEY[key] ?: return@mapNotNull null
                val action = Action.entries.firstOrNull { it.name == name } ?: return@mapNotNull null
                slot to action
            }
            return entries.fold(DEFAULT) { acc, (slot, action) -> acc.with(slot, action) }
        }

        /**
         * Maps a K1G dash button code to its joystick [Slot] using the active profile's input codes
         * when available, falling back to the standard K1G hardware codes.
         */
        fun slotForCode(code: Int, inputs: Map<String, Int>): Slot? = when (code) {
            inputs["mapZoomIn"] ?: 0x14 -> Slot(Mode.MAP, Control.LEFT)
            inputs["mapZoomOut"] ?: 0x13 -> Slot(Mode.MAP, Control.RIGHT)
            0x15 -> Slot(Mode.MAP, Control.DOWN)
            0x18 -> Slot(Mode.MAP, Control.CENTER)
            inputs["mediaPrev"] ?: 0x0A -> Slot(Mode.MEDIA, Control.LEFT)
            inputs["mediaNext"] ?: 0x09 -> Slot(Mode.MEDIA, Control.RIGHT)
            inputs["callAnswer"] ?: 0x06 -> Slot(Mode.MEDIA, Control.UP)
            inputs["callReject"] ?: 0x07 -> Slot(Mode.MEDIA, Control.DOWN)
            0x05 -> Slot(Mode.MEDIA, Control.CENTER)
            else -> null
        }
    }
}
