// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Validates and applies the administrator's combined notification log filters.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the combined filter logic.
package com.example.zephyrcampsites

import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale

internal data class AdminNotificationLogFilters(
    val sender: String = "",
    val recipient: String = "",
    val from: String = "",
    val through: String = "",
    val delivery: NotificationDelivery? = null
) {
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

    fun matching(logs: List<AdminNotificationLog>): List<AdminNotificationLog> {
        val start = parseDay(from)?.timeInMillis
        val end = parseDay(through)?.apply { add(Calendar.DAY_OF_MONTH, 1) }?.timeInMillis
        val senderQuery = sender.trim()
        val recipientQuery = recipient.trim()
        return logs.filter { log ->
            val time = log.sentAtMillis
            log.sender.contains(senderQuery, ignoreCase = true) &&
                (recipientQuery.isEmpty() ||
                    log.recipient?.contains(recipientQuery, ignoreCase = true) == true ||
                    log.recipientName?.contains(recipientQuery, ignoreCase = true) == true) &&
                (delivery == null || log.delivery == delivery) &&
                (start == null || (time != null && time >= start)) &&
                (end == null || (time != null && time < end))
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

    private companion object {
        val DATE_PATTERN = Regex("[0-9]{4}-[0-9]{2}-[0-9]{2}")
    }
}
