// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Covers My Trips lottery membership, registration cutoff and ordering.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Test

class JoinedLotteriesOrderTest {
    @Test
    fun showsJoinedOpenLotteriesFirstAndSortsEachGroupByLatestRegistrationStart() {
        fun lottery(id: String, start: Long, end: Long) = Lottery(id).apply {
            registrationStart = start
            registrationEnd = end
        }
        val rows = listOf(
            lottery("old-closed", 10, 80),
            lottery("old-open", 20, 110),
            lottery("cutoff", 40, 100),
            lottery("new-open", 50, 110),
            lottery("draw-started", 60, 110).apply { drawStatus = "PROCESSING" },
            lottery("cancelled", 70, 110).apply { drawStatus = "CANCELLED" },
            lottery("unjoined", 90, 110)
        )
        val joined = rows.map { it.id }.toSet() - "unjoined"
        assertEquals(
            listOf("new-open", "old-open", "cancelled", "draw-started", "cutoff", "old-closed"),
            joinedLotteriesInDisplayOrder(rows, joined, now = 100).map { it.id }
        )
    }
}

