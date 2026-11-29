// Opens the existing booking calendar from a lottery win notification.
// AI Citation [AI-53]
// OpenAI, Codex, US 01.03.01, 2026-11-28. See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** Verifies the tapped offer and opens its date picker or campsite selection. */
@Composable
internal fun LotteryWinReservationScreen(
    accountId: String,
    lottery: Lottery,
    campsites: List<Campsite>,
    controller: ReservationOfferController,
    onBack: () -> Unit
) {
    val reservations = remember { ReservationsModel() }
    val sites = lottery.participatingCampsiteIds().mapNotNull { id ->
        campsites.firstOrNull { it.id == id }
    }.distinctBy { it.id }
    var selectedSiteId by rememberSaveable(lottery.id) { mutableStateOf<String?>(null) }
    var confirmed by rememberSaveable(lottery.id) { mutableStateOf(false) }
    var message by remember(accountId, lottery.id) { mutableStateOf<String?>(null) }
    var loadFailed by remember(accountId, lottery.id) { mutableStateOf(false) }
    var canBook by remember(accountId, lottery.id) { mutableStateOf(false) }
    var attempt by remember(accountId, lottery.id) { mutableStateOf(0) }

    LaunchedEffect(accountId, lottery.id, attempt) {
        message = null
        loadFailed = false
        controller.getEntrantDrawStatus(
            lotteryId = lottery.id,
            accountId = accountId,
            onResult = { status ->
                if (status == "WINNER") {
                    reservations.getEntrantReservations(
                        accountId = accountId,
                        onSuccess = { existing ->
                            message = when {
                                existing.any { it.usesLotteryOffer(lottery) } ->
                                    "This lottery offer has already been used. See My Trips."
                                System.currentTimeMillis() >= lottery.bookingEnd ->
                                    "The booking period for this lottery has ended."
                                else -> null
                            }
                            canBook = message == null
                        },
                        onError = {
                            message = "Could not check your reservations."
                            loadFailed = true
                        }
                    )
                } else {
                    message = "You do not have a current winning offer for this lottery."
                }
            },
            onError = {
                message = "Could not check your lottery result."
                loadFailed = true
            }
        )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            TextButton(onClick = onBack) { Text("Back") }
            Text("Reserve a Campsite", style = MaterialTheme.typography.headlineSmall)
            Text(lottery.lotteryName, style = MaterialTheme.typography.titleMedium)
        }
        when {
            confirmed -> item { Text("Reservation confirmed. View it in My Trips.") }
            message != null -> item {
                Text(message.orEmpty())
                if (loadFailed) {
                    TextButton(onClick = { attempt++ }) { Text("Retry") }
                }
            }
            !canBook -> item { Text("Checking your reservation offer…") }
            sites.isEmpty() -> item { Text("The campsites for this lottery are unavailable.") }
            sites.size > 1 -> {
                item { Text("Choose a campsite to view its reservation dates.") }
                items(sites, key = { it.id }) { site ->
                    Button(
                        onClick = { selectedSiteId = site.id },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text(site.name.ifBlank { "Campsite" })
                    }
                }
            }
        }
    }

    val selectedSite = sites.singleOrNull() ?: sites.firstOrNull { it.id == selectedSiteId }
    if (canBook && !confirmed && selectedSite != null) {
        ReservationDateSelectionDialog(
            lottery = lottery,
            campsite = selectedSite,
            controller = controller,
            otherCampsiteNames = sites.filter { it.id != selectedSite.id }.map { it.name },
            onDismiss = {
                if (sites.size == 1) {
                    onBack()
                } else {
                    selectedSiteId = null
                }
            },
            onConfirmed = { confirmed = true }
        )
    }
}
