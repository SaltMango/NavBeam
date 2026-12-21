package io.github.saltmango.navbeam.util

import java.util.Locale

/**
 * Formats diagnostic summaries of available H.264 codecs and negotiated format capabilities.
 */
object CodecReport {
    data class Candidate(val name: String, val hardware: Boolean, val sizeSupported: Boolean?, val baselineSupported: Boolean?)

    fun candidates(list: List<Candidate>): String =
        if (list.isEmpty()) "none" else list.joinToString(" ") { c -> "${c.name}(${kind(c.hardware)} ${capabilities(c)})" }

    private fun capabilities(c: Candidate) = "size=${ok(c.sizeSupported)} baseline=${ok(c.baselineSupported)}"

    @Suppress("LongParameterList")
    fun line(role: String, mime: String, size: String, candidates: String, chosen: String?, chosenHardware: Boolean?): String =
        "codecs: $role $mime $size [$candidates] chosen=${chosen ?: "-"}" + (chosenHardware?.let { " (${kind(it)})" } ?: "")

    fun accepted(asked: Map<String, Number>, got: (String) -> Number?): String {
        val values = KEYS.map { key -> key to got(key) }
        val silent = values.filter { (key, value) -> value == null && key in asked }.map { it.first }
        val differs = values.mapNotNull { (key, value) ->
            val wanted = asked[key]
            if (wanted == null || value == null || value.toDouble() == wanted.toDouble()) null else "$key asked ${number(wanted)} got ${number(value)}"
        }
        val given = values.mapNotNull { (key, value) -> value?.let { "$key=${named(key, it)}" } }
        return (if (given.isEmpty()) "nothing echoed" else given.joinToString(" ")) +
            (if (silent.isEmpty()) "" else "; not echoed: ${silent.joinToString(", ")}") +
            (if (differs.isEmpty()) "" else "; differs: ${differs.joinToString(", ")}")
    }

    fun overlay(first: (String) -> Number?, then: (String) -> Number?): (String) -> Number? = { key -> first(key) ?: then(key) }

    val KEYS = listOf(
        "latency", "bitrate-mode", "profile", "level", "i-frame-interval", "bitrate", "frame-rate", "priority", "operating-rate",
    )

    fun bitrateModeName(mode: Int?): String = if (mode == null) "not echoed" else BITRATE_MODES[mode] ?: mode.toString()

    private fun named(key: String, value: Number): String = when (key) {
        "bitrate-mode" -> BITRATE_MODES[value.toInt()] ?: number(value)
        "profile" -> AVC_PROFILES[value.toInt()] ?: number(value)
        else -> number(value)
    }

    private fun number(value: Number): String =
        if (value is Float || value is Double) String.format(Locale.US, "%.1f", value.toDouble()).removeSuffix(".0") else value.toString()

    private fun kind(hardware: Boolean) = if (hardware) "hw" else "sw"

    private fun ok(value: Boolean?) = when (value) {
        true -> "ok"
        false -> "no"
        null -> "?"
    }

    private val BITRATE_MODES = mapOf(0 to "CQ", 1 to "VBR", 2 to "CBR", 3 to "CBR_FD")
    private val AVC_PROFILES = mapOf(1 to "Baseline", 0x10000 to "ConstrainedBaseline", 2 to "Main", 4 to "Extended", 8 to "High")
}
