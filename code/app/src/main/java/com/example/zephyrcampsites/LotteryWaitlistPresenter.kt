// Provides pure display and filtering helpers for the owner lottery waitlist.
package com.example.zephyrcampsites

/** Filters available waitlist rows for the owner-facing list. */
internal fun filteredWaitlistEntrants(
    entrants: List<WaitingUser>,
    searchQuery: String,
    statusFilter: LotteryWaitlistFilter
): List<WaitingUser> {
    val normalizedQuery = searchQuery.trim().lowercase()
    return entrants.filter { entrant ->
        val matchesSearch = normalizedQuery.isEmpty() ||
            entrant.name.lowercase().contains(normalizedQuery)
        matchesSearch && statusFilter.matches(entrant)
    }
}

/** Formats a registration's saved draw state for display to the campsite owner. */
internal fun WaitingUser.waitlistStatusLabel(): String = when (drawStatus) {
    "WINNER" -> "Winner"
    "BACKUP" -> if (backupPosition > 0) "Backup #$backupPosition" else "Backup"
    else -> "Waiting"
}

/** Selects the status segment used to filter a lottery's waitlist. */
internal enum class LotteryWaitlistFilter(val label: String) {
    ALL("All"),
    WINNERS("Winners"),
    BACKUPS("Backup");

    fun matches(entrant: WaitingUser): Boolean = when (this) {
        ALL -> true
        WINNERS -> entrant.drawStatus == "WINNER"
        BACKUPS -> entrant.drawStatus == "BACKUP"
    }
}
