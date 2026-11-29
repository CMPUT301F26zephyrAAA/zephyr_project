// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Reads the server's in-app and push notification records for administrators.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the notification audit reader.
package com.example.zephyrcampsites

import com.google.android.gms.tasks.Task
import com.google.firebase.functions.FirebaseFunctions

internal enum class NotificationDelivery(val label: String) {
    IN_APP("Available in app"),
    PUSH_ACCEPTED("Sent push notification"),
    SUPPRESSED("User notifications off"),
    FAILED("Failed"),
    PENDING("Pending"),
    DEVICE_UNVERIFIED("Device delivery unverified"),
    UNKNOWN("Unknown")
}

internal data class AdminNotificationLog(
    val key: String,
    val message: String,
    val sender: String,
    val recipient: String?,
    val recipientName: String?,
    val sentAtMillis: Long?,
    val delivery: NotificationDelivery,
    val channel: String,
    val lotteryId: String?,
    val lotteryName: String?,
    val campsiteId: String?,
    val reservationId: String?,
    val failure: String?
) {
    val recipientLabel: String
        get() = recipientName ?: if (recipient == null) "No recipient recorded" else "Unnamed User"
}

internal data class AdminNotificationLogPage(
    val logs: List<AdminNotificationLog>,
    val next: Map<*, *>?
)

/** Reads notification history under the current Firebase Auth session. */
internal class AdminNotificationLogsModel(
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    /** Loads a server-filtered page, with one row per recipient. */
    fun load(
        filters: AdminNotificationLogFilters,
        cursor: Map<*, *>?
    ): Task<AdminNotificationLogPage> {
        val request = buildMap<String, Any> {
            putAll(filters.dateBounds())
            filters.sender?.let { put("sender", it.id) }
            filters.recipient?.let { put("recipient", it.id) }
            filters.delivery?.let { put("delivery", it.name) }
            cursor?.let { put("cursor", it) }
        }
        return functions.getHttpsCallable("searchAdminNotificationLogs").call(request)
            .continueWith { task ->
                val response = task.getResult()!!.data as Map<*, *>
                val names = response["names"] as? Map<*, *> ?: emptyMap<String, String>()
                val logs = (response["logs"] as List<*>).map { row ->
                    val record = row as Map<*, *>
                    val recipient = record.stringField("recipientAccountId")
                    val delivery = NotificationDelivery.entries.firstOrNull {
                        it.name == record["delivery"]
                    } ?: NotificationDelivery.UNKNOWN
                    record.toLog(
                        recipient,
                        (names[recipient] as? String) ?: record.stringField("recipientName"),
                        delivery,
                        record.stringField("channel") ?: "Unknown",
                        record.stringField("failureReason"),
                        names
                    )
                }
                AdminNotificationLogPage(logs, response["cursor"] as? Map<*, *>)
            }
    }
}

private fun Map<*, *>.stringField(name: String) = (get(name) as? String)?.takeIf {
    it.isNotBlank()
}

private fun Map<*, *>.toLog(
    recipient: String?,
    recipientName: String?,
    delivery: NotificationDelivery,
    channel: String,
    failure: String?,
    profiles: Map<*, *>
) = AdminNotificationLog(
    key = "${get("path")}:${recipient.orEmpty()}",
    message = stringField("message") ?: "No message recorded",
    sender = when (val sender = stringField("senderAccountId")) {
        "system" -> "System"
        null -> "Unknown sender"
        else -> (profiles[sender] as? String)?.takeIf { it.isNotBlank() } ?: "Unnamed User"
    },
    recipient = recipient,
    recipientName = recipientName?.takeIf { it.isNotBlank() },
    sentAtMillis = (get("sentAtMillis") as? Number)?.toLong(),
    delivery = delivery,
    channel = channel,
    lotteryId = stringField("lotteryId"),
    lotteryName = stringField("lotteryName"),
    campsiteId = stringField("campsiteId"),
    reservationId = stringField("reservationId"),
    failure = failure
)
