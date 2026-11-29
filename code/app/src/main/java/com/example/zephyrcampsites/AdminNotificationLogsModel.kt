// Reads the server's in-app and push notification records for administrators.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the notification audit reader.
package com.example.zephyrcampsites

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.functions.FirebaseFunctions

internal enum class NotificationDelivery(val label: String) {
    IN_APP("Available in app"),
    PUSH_ACCEPTED("Accepted by FCM"),
    SUPPRESSED("Suppressed"),
    FAILED("Failed"),
    PENDING("Pending"),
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
    val failure: String?
) {
    val recipientLabel: String
        get() = recipientName ?: recipient ?: "No recipient recorded"
}

/**
 * Reads notification history from Firestore under the current Firebase Auth session.
 *
 * @param functions The Firebase project's callable client.
 */
internal class AdminNotificationLogsModel(
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    /**
     * Fetches server records and returns one row per recipient, newest first.
     *
     * @return A task that fails if either source cannot be read.
     */
    fun load(): Task<List<AdminNotificationLog>> {
        return loadPage(emptyMap<String, Any>(), mutableListOf())
    }

    private fun loadPage(
        cursor: Map<*, *>,
        logs: MutableList<AdminNotificationLog>
    ): Task<List<AdminNotificationLog>> {
        return functions.getHttpsCallable("listAdminNotificationLogs").call(cursor)
            .onSuccessTask { result ->
                val response = result.data as Map<*, *>
                val rows = response["logs"] as List<*>
                rows.forEach { row ->
                    val record = row as Map<*, *>
                    if (record["channel"] == "push") {
                        logs.add(record.pushLog())
                    } else {
                        logs.addAll(record.inAppLogs())
                    }
                }
                val next = response["next"] as? Map<*, *>
                if (next != null) {
                    loadPage(next, logs)
                } else {
                    Tasks.forResult(logs.sortedWith(
                        compareByDescending<AdminNotificationLog> { it.sentAtMillis }
                            .thenBy { it.key }
                    ))
                }
            }
    }
}

private fun Map<*, *>.stringField(name: String) = (get(name) as? String)?.takeIf {
    it.isNotBlank()
}

private fun Map<*, *>.recipientIds(name: String) =
    (get(name) as? List<*>)?.filterIsInstance<String>()?.filter { it.isNotBlank() }.orEmpty()

private fun Map<*, *>.inAppLogs(): List<AdminNotificationLog> {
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
        toLog(recipient, names?.get(recipient) as? String, delivery, "In-app", failure)
    }
}

private fun Map<*, *>.pushLog(): AdminNotificationLog {
    val delivery = when (stringField("status")) {
        "accepted" -> NotificationDelivery.PUSH_ACCEPTED
        "failed" -> NotificationDelivery.FAILED
        "pending" -> NotificationDelivery.PENDING
        else -> NotificationDelivery.UNKNOWN
    }
    return toLog(
        stringField("recipientAccountId"), null, delivery, "Push", stringField("failureReason")
    )
}

private fun Map<*, *>.toLog(
    recipient: String?,
    recipientName: String?,
    delivery: NotificationDelivery,
    channel: String,
    failure: String?
) = AdminNotificationLog(
    key = "${get("path")}:${recipient.orEmpty()}",
    message = stringField("message") ?: "No message recorded",
    sender = when (val sender = stringField("senderAccountId")) {
        "system" -> "System"
        null -> "Unknown sender"
        else -> sender
    },
    recipient = recipient,
    recipientName = recipientName?.takeIf { it.isNotBlank() },
    sentAtMillis = (get("sentAtMillis") as? Number)?.toLong(),
    delivery = delivery,
    channel = channel,
    lotteryId = stringField("lotteryId"),
    lotteryName = stringField("lotteryName"),
    campsiteId = stringField("campsiteId"),
    failure = failure
)
