// Retrieves pages of reservation message logs from the admin Firebase callable.
package com.example.zephyrcampsites

import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.functions.FirebaseFunctions

/**
 * An owner message and its historical reservation context.
 *
 * @property path Unique Firestore path used to identify the message in the UI.
 * @property senderId Campsite owner's account ID.
 * @property senderName Current display name, if available.
 * @property recipientId Reserving entrant's account ID.
 * @property recipientName Current display name, if available.
 * @property campsiteId ID of the reserved campsite.
 * @property campsiteName Current campsite name, if available.
 * @property reservationId ID of the reservation associated with the chat.
 * @property text Full message content.
 * @property sentAtMillis Server timestamp in milliseconds.
 */
internal data class AdminMessageLog(
    val path: String,
    val senderId: String,
    val senderName: String,
    val recipientId: String,
    val recipientName: String,
    val campsiteId: String,
    val campsiteName: String,
    val reservationId: String,
    val text: String,
    val sentAtMillis: Long
)

/**
 * One batch of matching logs.
 *
 * @property logs Matching owner messages in newest-first order.
 * @property nextCursor The server's continuation position, if more history can be searched.
 */
internal data class AdminMessageLogPage(
    val logs: List<AdminMessageLog>,
    val nextCursor: Map<*, *>?
)

// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Implemented the admin log data model and callable client.
// See Bhav's entry in the team's AI Documentation Google Doc.
/**
 * Loads verified owner messages from Firebase without caching them on the device.
 *
 * @param functions Firebase Functions client for the signed-in admin session.
 */
internal class AdminMessageLogsModel(
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    /**
     * Requests the next batch using the same filters.
     *
     * @param filters Search criteria, including the optional local date range.
     * @param cursor The continuation returned by the previous batch, if any.
     * @return The matching logs and next continuation position.
     */
    fun load(
        filters: AdminMessageLogFilters,
        cursor: Map<*, *>?
    ): Task<AdminMessageLogPage> {
        val data = mapOf(
            "sender" to filters.sender.trim(),
            "recipient" to filters.recipient.trim(),
            "campsite" to filters.campsite.trim(),
            "reservation" to filters.reservation.trim(),
            "fromMillis" to filters.fromDay?.let { localDayBoundary(it) },
            "untilMillis" to filters.throughDay?.let { localDayBoundary(it, nextDay = true) },
            "cursor" to cursor
        )
        return functions.getHttpsCallable("listAdminMessageLogs").call(data).onSuccessTask { result ->
            val response = result.data as Map<*, *>
            val logs = (response["logs"] as List<*>).map { row ->
                val entry = row as Map<*, *>
                AdminMessageLog(
                    path = entry["path"] as String,
                    senderId = entry["senderId"] as String,
                    senderName = entry["senderName"] as String,
                    recipientId = entry["recipientId"] as String,
                    recipientName = entry["recipientName"] as String,
                    campsiteId = entry["campsiteId"] as String,
                    campsiteName = entry["campsiteName"] as String,
                    reservationId = entry["reservationId"] as String,
                    text = entry["text"] as String,
                    sentAtMillis = (entry["sentAtMillis"] as Number).toLong()
                )
            }
            Tasks.forResult(
                AdminMessageLogPage(logs, response["nextCursor"] as? Map<*, *>)
            )
        }
    }
}
