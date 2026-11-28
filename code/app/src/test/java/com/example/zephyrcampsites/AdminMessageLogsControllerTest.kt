// Checks inclusive local-date filtering for the administrator's message log.
package com.example.zephyrcampsites

import java.time.Instant
import java.util.TimeZone
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Tested local day boundaries and date range validation.
// See Bhav's entry in the team's AI Documentation Google Doc.
class AdminMessageLogsControllerTest {
    @Test
    fun endDateIncludesTheWholeLocalDayAcrossDaylightSavingTime() {
        val day = Instant.parse("2026-11-01T00:00:00Z").toEpochMilli()
        val zone = TimeZone.getTimeZone("America/Edmonton")

        assertEquals(
            Instant.parse("2026-11-01T06:00:00Z").toEpochMilli(),
            localDayBoundary(day, zone = zone)
        )
        assertEquals(
            Instant.parse("2026-11-02T07:00:00Z").toEpochMilli(),
            localDayBoundary(day, nextDay = true, zone = zone)
        )
    }

    @Test
    fun startAndEndDatesCanBeTheSameButMayNotBeReversed() {
        assertTrue(AdminMessageLogFilters(fromDay = 0L, throughDay = 0L).hasValidDateRange)
        assertTrue(AdminMessageLogFilters(throughDay = 0L).hasValidDateRange)
        assertFalse(AdminMessageLogFilters(fromDay = 86400000L, throughDay = 0L).hasValidDateRange)
    }
}
