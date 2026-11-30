// Renders the owner-only, live-updating view of a lottery's waitlist.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Shows an owner's current lottery registrations, including names, joined dates, and draw results.
 *
 * @param lottery Lottery whose authorized waitlist is displayed.
 * @param onBack Returns to the lottery details screen.
 * @param model Firestore listener used to retrieve live registrations.
 */
@Composable
internal fun OwnerLotteryWaitlistScreen(
    lottery: Lottery,
    onBack: () -> Unit,
    model: LotteryWaitlistSource = remember { LotteryWaitlistModel() }
) {
    var entrants by remember(lottery.id) { mutableStateOf<List<WaitingUser>>(emptyList()) }
    var loading by remember(lottery.id) { mutableStateOf(true) }
    var errorMessage by remember(lottery.id) { mutableStateOf("") }
    var searchQuery by remember(lottery.id) { mutableStateOf("") }
    var statusFilter by remember(lottery.id) { mutableStateOf(LotteryWaitlistFilter.ALL) }
    var retryAttempt by remember(lottery.id) { mutableStateOf(0) }

    DisposableEffect(lottery.id, retryAttempt) {
        val listener = model.observeWaitlist(
            lotteryId = lottery.id,
            onSuccess = { updatedEntrants ->
                entrants = updatedEntrants
                loading = false
                errorMessage = ""
            },
            onError = { message ->
                loading = false
                errorMessage = message
            }
        )
        onDispose { listener?.remove() }
    }

    val visibleEntrants = filteredWaitlistEntrants(entrants, searchQuery, statusFilter)
    val winnerCount = entrants.count { it.drawStatus == "WINNER" }
    val backupCount = entrants.count { it.drawStatus == "BACKUP" }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        Button(onClick = onBack) {
            Text("Back")
        }
        Spacer(modifier = Modifier.height(12.dp))
        Text("Lottery Waitlist", style = MaterialTheme.typography.headlineSmall)
        Text(lottery.lotteryName, style = MaterialTheme.typography.titleMedium)
        Spacer(modifier = Modifier.height(16.dp))

        WaitlistSummary(
            entrantCount = entrants.size,
            winnerCount = winnerCount,
            backupCount = backupCount,
            drawCompleted = lottery.drawCompleted
        )

        Spacer(modifier = Modifier.height(16.dp))
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            label = { Text("Search entrants") },
            modifier = Modifier
                .fillMaxWidth()
                .testTag("lotteryWaitlist.search"),
            singleLine = true
        )
        Spacer(modifier = Modifier.height(12.dp))
        SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
            LotteryWaitlistFilter.entries.forEachIndexed { index, filter ->
                SegmentedButton(
                    selected = statusFilter == filter,
                    onClick = { statusFilter = filter },
                    shape = SegmentedButtonDefaults.itemShape(
                        index = index,
                        count = LotteryWaitlistFilter.entries.size,
                        baseShape = RoundedCornerShape(8.dp)
                    ),
                    icon = {}
                ) {
                    Text("${filter.label} (${filterCount(entrants, filter)})")
                }
            }
        }
        Spacer(modifier = Modifier.height(16.dp))

        when {
            loading -> Text("Loading waitlist…")
            errorMessage.isNotEmpty() -> {
                Text(
                    text = "Unable to load the waitlist. $errorMessage",
                    color = MaterialTheme.colorScheme.error
                )
                Spacer(modifier = Modifier.height(8.dp))
                Button(
                    onClick = {
                        loading = true
                        errorMessage = ""
                        retryAttempt++
                    },
                    modifier = Modifier.testTag("lotteryWaitlist.retry")
                ) {
                    Text("Retry")
                }
            }

            entrants.isEmpty() -> Text("No entrants have joined this waitlist yet.")
            visibleEntrants.isEmpty() -> Text("No entrants match this filter.")
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
                    .testTag("lotteryWaitlist.entrants"),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                items(visibleEntrants, key = { it.id }) { entrant ->
                    WaitlistEntrantCard(entrant)
                }
            }
        }
    }
}

@Composable
private fun WaitlistSummary(
    entrantCount: Int,
    winnerCount: Int,
    backupCount: Int,
    drawCompleted: Boolean
) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.secondaryContainer
        )
    ) {
        Column(modifier = Modifier.padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column {
                    Text("Total entrants", style = MaterialTheme.typography.labelLarge)
                    Text(entrantCount.toString(), style = MaterialTheme.typography.headlineMedium)
                }
                Text(if (drawCompleted) "Draw completed" else "Draw pending")
            }
            if (drawCompleted) {
                Spacer(modifier = Modifier.height(12.dp))
                Text("Winners: $winnerCount    Backup list: $backupCount")
            }
        }
    }
}

@Composable
private fun WaitlistEntrantCard(entrant: WaitingUser) {
    val formatter = remember {
        SimpleDateFormat("MMM d, yyyy", Locale.US).apply {
            timeZone = TimeZone.getTimeZone("America/Edmonton")
        }
    }
    val colors = MaterialTheme.colorScheme
    val (badgeColor, badgeText) = when (entrant.drawStatus) {
        "WINNER" -> accessibilityColor(Color(0xFFDDEEE0), colors.primaryContainer) to
            accessibilityColor(Color.Black, colors.onPrimaryContainer)
        "BACKUP" -> accessibilityColor(Color(0xFFFFE8B8), colors.tertiaryContainer) to
            accessibilityColor(Color.Black, colors.onTertiaryContainer)
        else -> accessibilityColor(Color(0xFFE8EDE8), colors.surfaceVariant) to
            accessibilityColor(Color.Black, colors.onSurfaceVariant)
    }
    Card(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = entrant.name.ifBlank { "Name unavailable" },
                    style = MaterialTheme.typography.titleSmall
                )
                Text(
                    text = "Joined: ${formatter.format(Date(entrant.joinedAt))}",
                    style = MaterialTheme.typography.bodySmall
                )
            }
            Surface(
                shape = RoundedCornerShape(8.dp),
                color = badgeColor,
                contentColor = badgeText
            ) {
                Text(
                    text = entrant.waitlistStatusLabel(),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 5.dp),
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }
    }
}

private fun filterCount(
    entrants: List<WaitingUser>,
    filter: LotteryWaitlistFilter
): Int = entrants.count(filter::matches)
