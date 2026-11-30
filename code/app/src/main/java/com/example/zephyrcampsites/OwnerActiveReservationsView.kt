// Renders the selected owner-reservation history returned by the authenticated booking callable.
package com.example.zephyrcampsites

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Displays the selected active or past reservation list for the current owner. */
@Composable
internal fun OwnerReservationsListView(
    reservations: List<OwnerReservation>,
    currentTimeMillis: Long,
    selectedTab: OwnerReservationTab,
    isLoading: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    successMessage: String?,
    onRefresh: () -> Unit,
    onRetry: () -> Unit,
    onSelectTab: (OwnerReservationTab) -> Unit,
    onViewDetails: (OwnerReservation) -> Unit,
    onBack: () -> Unit,
    listState: LazyListState
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp)
    ) {
        TextButton(onClick = onBack) {
            Text("‹ Back")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Reservations",
                modifier = Modifier.weight(1f),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            LotteryListAction(
                label = if (isRefreshing) "Updating…" else "Refresh",
                onClick = onRefresh,
                enabled = !isRefreshing
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        PrimaryTabRow(selectedTabIndex = selectedTab.ordinal) {
            Tab(
                selected = selectedTab == OwnerReservationTab.ACTIVE,
                onClick = { onSelectTab(OwnerReservationTab.ACTIVE) },
                text = { Text("Active") }
            )
            Tab(
                selected = selectedTab == OwnerReservationTab.PAST,
                onClick = { onSelectTab(OwnerReservationTab.PAST) },
                text = { Text("Past") }
            )
            Tab(
                selected = selectedTab == OwnerReservationTab.CANCELLED,
                onClick = { onSelectTab(OwnerReservationTab.CANCELLED) },
                text = { Text("Cancelled") }
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        if (errorMessage != null && !isLoading && reservations.isNotEmpty()) {
            Text(
                text = errorMessage,
                color = MaterialTheme.colorScheme.error
            )
            Spacer(modifier = Modifier.height(12.dp))
        }
        if (successMessage != null && !isLoading) {
            Text(
                text = successMessage,
                color = MaterialTheme.colorScheme.primary
            )
            Spacer(modifier = Modifier.height(12.dp))
        }

        when {
            isLoading -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }

            errorMessage != null && reservations.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(16.dp)
                    ) {
                        Text(
                            text = errorMessage,
                            color = MaterialTheme.colorScheme.error
                        )
                        Button(onClick = onRetry) {
                            Text("Retry")
                        }
                    }
                }
            }

            reservations.isEmpty() -> {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        when (selectedTab) {
                            OwnerReservationTab.ACTIVE -> "No active reservations."
                            OwnerReservationTab.PAST -> "No past reservations."
                            OwnerReservationTab.CANCELLED -> "No cancelled reservations."
                        }
                    )
                }
            }

            else -> {
                Text(
                    text = if (selectedTab == OwnerReservationTab.ACTIVE) {
                        "${reservations.size} active reservations"
                    } else if (selectedTab == OwnerReservationTab.PAST) {
                        "${reservations.size} past reservations"
                    } else {
                        "${reservations.size} cancelled reservations"
                    },
                    style = MaterialTheme.typography.bodyMedium
                )

                Spacer(modifier = Modifier.height(12.dp))

                LazyColumn(
                    state = listState,
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    items(reservations, key = { it.id }) { reservation ->
                        OwnerReservationCard(
                            reservation = reservation,
                            currentTimeMillis = currentTimeMillis,
                            onClick = { onViewDetails(reservation) }
                        )
                    }
                }
            }
        }
    }
}

/** Displays a selectable summary of an owner reservation. */
@Composable
private fun OwnerReservationCard(
    reservation: OwnerReservation,
    currentTimeMillis: Long,
    onClick: () -> Unit
) {
    val dateFormat = remember {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
    }
    val status = reservation.displayStatus(currentTimeMillis)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick),
        colors = CardDefaults.cardColors(
            containerColor = MaterialTheme.colorScheme.surfaceVariant
        )
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = reservation.entrantName.ifBlank { "Entrant name unavailable" },
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(reservation.campsiteName.ifBlank { "Campsite" })
                Text("${dateFormat.format(Date(reservation.startMillis))} – ${dateFormat.format(Date(reservation.endMillis))}")
                HorizontalDivider()
                Text(
                    text = status,
                    modifier = Modifier.testTag("ownerReservationStatus_${reservation.id}"),
                    color = if (status == "Cancelled" || status == "Rejected") {
                        MaterialTheme.colorScheme.error
                    } else {
                        MaterialTheme.colorScheme.primary
                    },
                    fontWeight = FontWeight.Medium
                )
                if (reservation.isCancelled()) {
                    Text("Cancelled by: ${reservation.cancellationActorLabel()}")
                    reservation.cancelledAtMillis?.let { cancelledAtMillis ->
                        Text("Cancellation date: ${dateFormat.format(Date(cancelledAtMillis))}")
                    }
                }
            }

            Spacer(modifier = Modifier.width(12.dp))
            Text(
                text = "›",
                style = MaterialTheme.typography.headlineMedium
            )
        }
    }
}
