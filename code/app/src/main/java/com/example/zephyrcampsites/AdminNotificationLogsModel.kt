// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Reads the server's in-app and push notification records for administrators.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the notification audit reader.
package com.example.zephyrcampsites

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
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
    /** Continues through older pages until the search finds a match or exhausts the logs. */
    fun search(
        filters: AdminNotificationLogFilters,
        cursor: Map<*, *>?,
        isCurrent: () -> Boolean
    ): Task<AdminNotificationLogPage> {
        return load(cursor).onSuccessTask { page ->
            val matches = filters.matching(page.logs)
            if (matches.isEmpty() && page.next != null && isCurrent()) {
                search(filters, page.next, isCurrent)
            } else {
                Tasks.forResult(page.copy(logs = matches))
            }
        }
    }

    /** Loads one page in server order and expands records by recipient. */
    fun load(cursor: Map<*, *>? = null): Task<AdminNotificationLogPage> {
        return functions.getHttpsCallable("listAdminNotificationLogs")
            .call(cursor?.let { mapOf("cursor" to it) } ?: emptyMap<String, Any>())
            .continueWith { task ->
                val response = task.getResult()!!.data as Map<*, *>
                check(response.containsKey("cursor")) { "Notification log paging is unavailable." }
                val names = response["names"] as? Map<*, *> ?: emptyMap<String, String>()
                val rows = response["logs"] as List<*>
                val logs = rows.flatMap { row ->
                    val record = row as Map<*, *>
                    when (record["channel"]) {
                        "push" -> listOf(record.deviceLog("Push", names))
                        "reservation-device" -> listOf(record.deviceLog("Reservation confirmation", names))
                        else -> record.inAppLogs(names)
                    }
                }
                AdminNotificationLogPage(logs, response["cursor"] as? Map<*, *>)
            }
    }
}

private fun Map<*, *>.stringField(name: String) = (get(name) as? String)?.takeIf {
    it.isNotBlank()
}

private fun Map<*, *>.recipientIds(name: String) =
    (get(name) as? List<*>)?.filterIsInstance<String>()?.filter { it.isNotBlank() }.orEmpty()

private fun Map<*, *>.inAppLogs(profiles: Map<*, *>): List<AdminNotificationLog> {
    val intended = recipientIds("intendedRecipientIds")
    val delivered = recipientIds("deliveredRecipientIds").toSet()
    val recipients: List<String?> = (intended + delivered).distinct().ifEmpty { listOf(null) }
    val names = get("recipientNames") as? Map<*, *>
    val failure = stringField("failureReason")
    return recipients.map { recipient ->
        val delivery = when {
            failure != null -> NotificationDelivery.FAILED
            recipient in delivered -> NotificationDelivery.IN_APP
            recipient != null && get("deliveredRecipientIds") is List<*> ->
                NotificationDelivery.SUPPRESSED
            else -> NotificationDelivery.UNKNOWN
        }
        toLog(
            recipient,
            profiles[recipient] as? String
                ?: (names?.get(recipient) as? String)?.takeUnless { it == "Unnamed entrant" },
            delivery, "In-app", failure, profiles
        )
    }
}

private fun Map<*, *>.deviceLog(channel: String, profiles: Map<*, *>): AdminNotificationLog {
    val delivery = when (stringField("status")) {
        "device-unverified" -> NotificationDelivery.DEVICE_UNVERIFIED
        "suppressed" -> NotificationDelivery.SUPPRESSED
        "accepted" -> NotificationDelivery.PUSH_ACCEPTED
        "failed" -> NotificationDelivery.FAILED
        "pending" -> NotificationDelivery.PENDING
        else -> NotificationDelivery.UNKNOWN
    }
    val recipient = stringField("recipientAccountId")
    return toLog(
        recipient, profiles[recipient] as? String, delivery, channel,
        stringField("failureReason"), profiles
    )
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
