package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Verifies presentation logic for the owner lottery waitlist. */
class LotteryWaitlistPresenterTest {
    @Test
    fun `filters entrants by name and backup status`() {
        val winner = registration("James Wilson", "WINNER")
        val backup = registration("Sarah Johnson", "BACKUP", backupPosition = 2)
        val waiting = registration("Daniel Brown", "WAITING")

        assertEquals(
            listOf(backup),
            filteredWaitlistEntrants(
                entrants = listOf(winner, backup, waiting),
                searchQuery = "sarah",
                statusFilter = LotteryWaitlistFilter.BACKUPS
            )
        )
    }

    @Test
    fun `formats winner and numbered backup statuses`() {
        assertEquals("Winner", registration("James", "WINNER").waitlistStatusLabel())
        assertEquals(
            "Backup #3",
            registration("Sarah", "BACKUP", backupPosition = 3).waitlistStatusLabel()
        )
        assertTrue(LotteryWaitlistFilter.ALL.matches(registration("Daniel", "WAITING")))
    }

    @Test
    fun `formats declined and unknown statuses instead of presenting them as waiting`() {
        assertEquals("Declined", registration("Daniel", "DECLINED").waitlistStatusLabel())
        assertEquals(
            "Offer Expired",
            registration("Chris", "OFFER_EXPIRED").waitlistStatusLabel()
        )
        assertEquals("Unknown", registration("Robin", "").waitlistStatusLabel())
    }

    private fun registration(
        name: String,
        drawStatus: String,
        backupPosition: Int = 0
    ): WaitingUser = WaitingUser("id-$name").apply {
        this.name = name
        this.drawStatus = drawStatus
        this.backupPosition = backupPosition
    }
}
