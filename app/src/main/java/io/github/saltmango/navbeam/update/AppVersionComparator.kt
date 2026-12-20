package io.github.saltmango.navbeam.update

/**
 * Compares semantic-style app version strings (for example `v1.3.4`, `1.4.0`, `2.0.0-rc.1`).
 */
object AppVersionComparator {
    private data class ParsedVersion(
        val numbers: List<Int>,
        val preRelease: List<String>,
    )

    fun normalizeVersion(raw: String): String {
        val trimmed = raw.trim()
        return if (trimmed.length >= 2 &&
            (trimmed[0] == 'v' || trimmed[0] == 'V') &&
            trimmed[1].isDigit()
        ) {
            trimmed.substring(1)
        } else {
            trimmed
        }
    }

    fun isNewer(candidate: String, current: String): Boolean =
        compare(candidate, current) > 0

    fun compare(leftRaw: String, rightRaw: String): Int {
        val left = parse(leftRaw)
        val right = parse(rightRaw)

        if (left == null && right == null) {
            return normalizeVersion(leftRaw).compareTo(normalizeVersion(rightRaw), ignoreCase = true)
        }
        if (left == null) return -1
        if (right == null) return 1

        val maxLen = maxOf(left.numbers.size, right.numbers.size)
        for (i in 0 until maxLen) {
            val l = left.numbers.getOrElse(i) { 0 }
            val r = right.numbers.getOrElse(i) { 0 }
            if (l != r) return l.compareTo(r)
        }

        if (left.preRelease.isEmpty() && right.preRelease.isEmpty()) return 0
        if (left.preRelease.isEmpty()) return 1
        if (right.preRelease.isEmpty()) return -1

        val preMax = maxOf(left.preRelease.size, right.preRelease.size)
        for (i in 0 until preMax) {
            val lPart = left.preRelease.getOrNull(i) ?: return -1
            val rPart = right.preRelease.getOrNull(i) ?: return 1
            val lNum = lPart.toIntOrNull()
            val rNum = rPart.toIntOrNull()
            val cmp = when {
                lNum != null && rNum != null -> lNum.compareTo(rNum)
                lNum != null -> -1 // Numeric identifiers have lower precedence than alphanumeric
                rNum != null -> 1
                else -> lPart.compareTo(rPart, ignoreCase = true)
            }
            if (cmp != 0) return cmp
        }
        return 0
    }

    private fun parse(raw: String): ParsedVersion? {
        val cleaned = normalizeVersion(raw)
            .substringBefore('+')
            .trim()
        if (cleaned.isEmpty()) return null

        val dashIndex = cleaned.indexOf('-')
        val corePart = if (dashIndex >= 0) cleaned.substring(0, dashIndex) else cleaned
        val prePart = if (dashIndex >= 0) cleaned.substring(dashIndex + 1).trim() else ""

        val segments = corePart.split('.')
        if (segments.isEmpty()) return null
        val numbers = ArrayList<Int>(segments.size)
        for (seg in segments) {
            val parsed = seg.toIntOrNull() ?: return null
            if (parsed < 0) return null
            numbers += parsed
        }
        val preRelease = if (prePart.isEmpty()) {
            emptyList()
        } else {
            prePart.split('.').filter { it.isNotEmpty() }
        }
        return ParsedVersion(numbers = numbers, preRelease = preRelease)
    }
}
