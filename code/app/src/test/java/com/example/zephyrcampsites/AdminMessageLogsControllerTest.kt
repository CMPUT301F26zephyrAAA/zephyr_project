// Checks filtering, retry, and request ordering for the administrator's message log.
package com.example.zephyrcampsites

import android.os.Looper
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.functions.FirebaseFunctionsException
import java.time.Instant
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.annotation.LooperMode

// AI Citation [AI-14-Bhav] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Tested date filters, load failures, retry, and response ordering.
// See Bhav's entry in the team's AI Documentation.
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@LooperMode(LooperMode.Mode.PAUSED)
class AdminMessageLogsControllerTest {
    private val model = mock(AdminMessageLogsModel::class.java)
    private val controller = AdminMessageLogsController(model)

    // AI Citation [AI-26-Bhav]. Use the recorded Edmonton fall-back in 2021.
    // See Bhav's entry in the team AI Documentation.
    @Test
    fun endDateIncludesTheWholeLocalDayAcrossDaylightSavingTime() {
        val day = Instant.parse("2021-11-07T00:00:00Z").toEpochMilli()
        val zone = TimeZone.getTimeZone("America/Edmonton")

        assertEquals(
            Instant.parse("2021-11-07T06:00:00Z").toEpochMilli(),
            localDayBoundary(day, zone = zone)
        )
        assertEquals(
            Instant.parse("2021-11-08T07:00:00Z").toEpochMilli(),
            localDayBoundary(day, nextDay = true, zone = zone)
        )
    }

    @Test
    fun startAndEndDatesCanBeTheSameButMayNotBeReversed() {
        assertTrue(AdminMessageLogFilters(fromDay = 0L, throughDay = 0L).hasValidDateRange)
        assertTrue(AdminMessageLogFilters(throughDay = 0L).hasValidDateRange)
        assertFalse(AdminMessageLogFilters(fromDay = 86400000L, throughDay = 0L).hasValidDateRange)
    }

    @Test
    fun loadFailureShowsAnErrorAndStopsLoading() {
        val request = TaskCompletionSource<AdminMessageLogPage>()
        `when`(model.load(AdminMessageLogFilters(), null)).thenReturn(request.task)

        controller.loadPage()
        assertTrue(controller.loading)
        request.setException(failure(FirebaseFunctionsException.Code.UNAVAILABLE))
        finishCallbacks()

        assertEquals("Unable to load message logs.", controller.error)
        assertTrue(controller.logs.isEmpty())
        assertFalse(controller.loading)
    }

    @Test
    fun successfulRetryUsesTheSameFiltersAndClearsTheError() {
        val filters = AdminMessageLogFilters(sender = "Casey", campsite = "Golden Lake")
        val first = TaskCompletionSource<AdminMessageLogPage>()
        val retry = TaskCompletionSource<AdminMessageLogPage>()
        `when`(model.load(filters, null)).thenReturn(first.task, retry.task)
        val page = messagePage("arrival")

        controller.search(filters)
        first.setException(failure(FirebaseFunctionsException.Code.UNAVAILABLE))
        finishCallbacks()

        controller.loadPage()
        assertNull(controller.error)
        assertTrue(controller.loading)
        retry.setResult(page)
        finishCallbacks()

        verify(model, times(2)).load(filters, null)
        assertEquals(page.logs, controller.logs)
        assertNull(controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun deniedPageClearsPreviouslyLoadedLogsAndCursor() {
        val filters = AdminMessageLogFilters()
        val cursor = mapOf("path" to "reservationChat/golden-lake/messages/arrival")
        val first = TaskCompletionSource<AdminMessageLogPage>()
        val next = TaskCompletionSource<AdminMessageLogPage>()
        val page = messagePage("arrival").copy(nextCursor = cursor)
        `when`(model.load(filters, null)).thenReturn(first.task)
        `when`(model.load(filters, cursor)).thenReturn(next.task)

        controller.loadPage()
        first.setResult(page)
        finishCallbacks()
        assertEquals(page.logs, controller.logs)
        assertTrue(controller.canLoadOlder)

        controller.loadPage()
        next.setException(
            failure(FirebaseFunctionsException.Code.PERMISSION_DENIED)
        )
        finishCallbacks()

        assertTrue(controller.logs.isEmpty())
        assertFalse(controller.canLoadOlder)
        assertEquals("Admin access is required to view message logs.", controller.error)
        assertFalse(controller.loading)
    }

    @Test
    fun olderResponseCannotOverwriteANewerFilterSearch() {
        val oldFilters = AdminMessageLogFilters(sender = "Robin")
        val newFilters = AdminMessageLogFilters(sender = "Casey")
        val oldRequest = TaskCompletionSource<AdminMessageLogPage>()
        val newRequest = TaskCompletionSource<AdminMessageLogPage>()
        val oldPage = messagePage("older").copy(nextCursor = mapOf("path" to "older"))
        val newPage = messagePage("arrival")
        `when`(model.load(oldFilters, null)).thenReturn(oldRequest.task)
        `when`(model.load(newFilters, null)).thenReturn(newRequest.task)

        controller.search(oldFilters)
        controller.search(newFilters)
        newRequest.setResult(newPage)
        finishCallbacks()
        oldRequest.setResult(oldPage)
        finishCallbacks()

        assertEquals(newPage.logs, controller.logs)
        assertFalse(controller.canLoadOlder)
        assertNull(controller.error)
        assertFalse(controller.loading)
    }

    private fun finishCallbacks() {
        shadowOf(Looper.getMainLooper()).idle()
    }

    private fun failure(code: FirebaseFunctionsException.Code): FirebaseFunctionsException {
        val error = mock(FirebaseFunctionsException::class.java)
        `when`(error.code).thenReturn(code)
        return error
    }

    private fun messagePage(messageId: String) = AdminMessageLogPage(
        logs = listOf(
            AdminMessageLog(
                path = "reservationChat/golden-lake/messages/$messageId",
                senderId = "auth_casey",
                senderName = "Casey Morgan",
                recipientId = "auth_taylor",
                recipientName = "Taylor North",
                campsiteId = "golden-lake",
                campsiteName = "Golden Lake",
                reservationId = "golden-lake",
                text = "The gate code is in your booking notes.",
                sentAtMillis = 1795700000000L
            )
        ),
        nextCursor = null
    )
}
