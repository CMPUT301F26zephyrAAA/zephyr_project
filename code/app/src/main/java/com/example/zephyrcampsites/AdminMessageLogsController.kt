// Coordinates filter validation and loading for the administrator's message log.
package com.example.zephyrcampsites

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.firebase.functions.FirebaseFunctionsException
import java.util.Calendar
import java.util.TimeZone

/**
 * Optional criteria applied together to the owner message log.
 *
 * @property sender Owner name or account ID search.
 * @property recipient Entrant name or account ID search.
 * @property campsite Campsite name or ID search.
 * @property reservation Reservation ID search.
 * @property fromDay Start date represented as UTC midnight by the Compose date picker.
 * @property throughDay Inclusive end date represented as UTC midnight by the date picker.
 */
internal data class AdminMessageLogFilters(
    val sender: String = "",
    val recipient: String = "",
    val campsite: String = "",
    val reservation: String = "",
    val fromDay: Long? = null,
    val throughDay: Long? = null
) {
    val hasValidDateRange: Boolean
        get() = fromDay == null || throughDay == null || fromDay <= throughDay
}

/**
 * Converts a date picker's UTC calendar day into a midnight in the device time zone.
 *
 * @param utcDay Calendar day at midnight UTC.
 * @param nextDay Whether to use the next midnight as an exclusive upper bound.
 * @param zone Time zone used to display messages and interpret the filter.
 * @return Local day boundary in milliseconds since the Unix epoch.
 */
internal fun localDayBoundary(
    utcDay: Long,
    nextDay: Boolean = false,
    zone: TimeZone = TimeZone.getDefault()
): Long {
    val day = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply { timeInMillis = utcDay }
    return Calendar.getInstance(zone).apply {
        clear()
        set(day.get(Calendar.YEAR), day.get(Calendar.MONTH), day.get(Calendar.DAY_OF_MONTH))
        if (nextDay) {
            add(Calendar.DAY_OF_MONTH, 1)
        }
    }.timeInMillis
}

// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Coordinated combined filters, pagination, and read failures.
// See Bhav's entry in the team's AI Documentation Google Doc.
/**
 * Applies filters and manages the loaded pages for one visit to Message Logs.
 *
 * @param model Source of log pages for the signed-in account.
 */
internal class AdminMessageLogsController(private val model: AdminMessageLogsModel) {
    var logs by mutableStateOf<List<AdminMessageLog>>(emptyList())
        private set
    var loading by mutableStateOf(true)
        private set
    var error by mutableStateOf<String?>(null)
        private set

    private var filters = AdminMessageLogFilters()
    private var cursor by mutableStateOf<Map<*, *>?>(null)
    private var requestNumber = 0

    val canLoadOlder: Boolean
        get() = cursor != null

    /** Starts a new search using the selected filters. */
    fun search(filters: AdminMessageLogFilters) {
        if (!filters.hasValidDateRange) {
            return
        }
        this.filters = filters
        cursor = null
        logs = emptyList()
        loadPage()
    }

    /** Continues the current search or retries the most recent failed request. */
    fun loadPage() {
        val request = ++requestNumber
        loading = true
        error = null
        model.load(filters, cursor).addOnSuccessListener { page ->
            if (request == requestNumber) {
                logs = logs + page.logs
                cursor = page.nextCursor
                loading = false
            }
        }.addOnFailureListener { failure ->
            if (request == requestNumber) {
                handleFailure(failure)
            }
        }
    }

    private fun handleFailure(failure: Exception) {
        val code = (failure as? FirebaseFunctionsException)?.code
        error = when (code) {
            FirebaseFunctionsException.Code.PERMISSION_DENIED,
            FirebaseFunctionsException.Code.UNAUTHENTICATED -> {
                logs = emptyList()
                cursor = null
                "Admin access is required to view message logs."
            }
            else -> "Unable to load message logs."
        }
        loading = false
    }
}
