// Converts between the UTC date used by Material pickers and the device calendar.
package com.example.zephyrcampsites

import java.util.TimeZone

private const val MILLIS_PER_DAY = 86_400_000L

// AI Citation [AI-24-Bhav]. OpenAI Codex, November 30, 2026.
// Date-filter conversion and regression tests. See the team AI Documentation.
/** Converts date picker values for the local campsite search. */
class LocalConverter {
    /** Interprets the supplied UTC calendar fields in the selected time zone. */
    fun timezoneConvert(target: Long, timeZone: TimeZone = TimeZone.getDefault()): Long =
        localTimeForUtcFields(target, timeZone)

    /** Returns UTC midnight for the local calendar date shown in the filter. */
    fun pickerDateMillis(localMillis: Long, timeZone: TimeZone = TimeZone.getDefault()): Long {
        val wallMillis = localMillis + timeZone.getOffset(localMillis)
        return Math.floorDiv(wallMillis, MILLIS_PER_DAY) * MILLIS_PER_DAY
    }
}

/** Resolves a wall-clock value using the first valid instant at a midnight transition. */
internal fun localTimeForUtcFields(wallMidnight: Long, timeZone: TimeZone): Long {
    // Offsets on either side of the date bracket a midnight transition.
    val before = wallMidnight - timeZone.getOffset(wallMidnight - MILLIS_PER_DAY)
    val after = wallMidnight - timeZone.getOffset(wallMidnight + MILLIS_PER_DAY)
    var first = minOf(before, after)
    var last = maxOf(before, after)
    if (first + timeZone.getOffset(first) >= wallMidnight) {
        return first // Prefer the earlier instant when midnight repeats.
    }
    // When midnight is skipped, find the instant the local date begins.
    while (first < last) {
        val middle = first + (last - first) / 2
        if (middle + timeZone.getOffset(middle) >= wallMidnight) {
            last = middle
        } else {
            first = middle + 1
        }
    }
    return first
}
