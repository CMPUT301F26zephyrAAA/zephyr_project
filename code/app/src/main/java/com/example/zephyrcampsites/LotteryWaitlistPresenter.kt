// Provides pure display and filtering helpers for the owner lottery waitlist.
package com.example.zephyrcampsites

import java.util.Locale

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
    "WAITING" -> "Waiting"
    else -> drawStatus.toDisplayStatus()
}

/** Converts a persisted status value into a readable label without hiding new states. */
private fun String.toDisplayStatus(): String {
    val words = trim()
        .lowercase(Locale.US)
        .split(Regex("[_\\s-]+"))
        .filter(String::isNotBlank)
    return words.joinToString(" ") { word ->
        word.replaceFirstChar { letter -> letter.titlecase(Locale.US) }
    }.ifBlank { "Unknown" }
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
