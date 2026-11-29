// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Validates and applies the administrator's combined notification log filters.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the combined filter logic.
package com.example.zephyrcampsites

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal data class AdminNotificationLogFilters(
    val sender: NotificationLogAccount? = null,
    val recipient: NotificationLogAccount? = null,
    val from: String = "",
    val through: String = "",
    val delivery: NotificationDelivery? = null
) {
    fun dateBounds(): Map<String, Long> = buildMap {
        parseDay(from)?.let { put("fromMillis", it.timeInMillis) }
        parseDay(through)?.apply { add(Calendar.DAY_OF_MONTH, 1) }
            ?.let { put("untilMillis", it.timeInMillis) }
    }

    val dateError: String?
        get() {
            val start = parseDay(from)
            val end = parseDay(through)
            return when {
                (from.isNotBlank() && start == null) || (through.isNotBlank() && end == null) ->
                    "Use YYYY-MM-DD for dates."
                start != null && end != null && start.after(end) ->
                    "The end date must be on or after the start date."
                else -> null
            }
        }

    private fun parseDay(input: String): Calendar? {
        val value = input.trim()
        if (!DATE_PATTERN.matches(value)) {
            return null
        }
        val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply { isLenient = false }
        val date = format.parse(value, ParsePosition(0)) ?: return null
        return Calendar.getInstance().apply { time = date }
    }

    companion object {
        private val DATE_PATTERN = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")

        fun recent(): AdminNotificationLogFilters {
            val format = SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
            val start = Calendar.getInstance().apply { add(Calendar.DAY_OF_MONTH, -29) }
            return AdminNotificationLogFilters(from = format.format(start.time))
        }
    }
}

internal data class NotificationLogAccount(val id: String, val name: String)
