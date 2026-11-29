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
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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

/**
 * Verifies the winning offer and opens its date picker or campsite selection.
 *
 * @param accountId Signed-in entrant's account ID.
 * @param notificationsEnabled Whether the entrant opted in to reservation notifications.
 * @param lottery Lottery the entrant won.
 * @param campsites Campsites the entrant may see. Others in the lottery are left out.
 * @param controller Loads the draw result and availability and confirms the stay.
 * @param onBack Returns to the previous screen.
 * @param reservations Reads the entrant's reservations. Tests pass an emulator instance.
 */
@Composable
internal fun LotteryWinReservationScreen(
    accountId: String,
    notificationsEnabled: Boolean,
    lottery: Lottery,
    campsites: List<Campsite>,
    controller: ReservationOfferController,
    onBack: () -> Unit,
    reservations: ReservationsModel = remember { ReservationsModel() }
) {
    val sites = lottery.participatingCampsiteIds().mapNotNull { id ->
        campsites.firstOrNull { it.id == id }
    }.distinctBy { it.id }
    var selectedSiteId by rememberSaveable(lottery.id) { mutableStateOf<String?>(null) }
    var confirmed by rememberSaveable(accountId, lottery.id) { mutableStateOf(false) }
    // AI Citation [AI-45] Anthropic, Claude Code, multi-campsite win choice. See the AI Documentation.
    var confirmedSiteName by rememberSaveable(accountId, lottery.id) { mutableStateOf("") }
    // AI Citation [AI-54]
    // OpenAI, Codex, US 01.05.01, 2026-11-28. Shows the saved confirmation from the win push flow.
    // See Bhav's entry in the team AI Documentation Google Doc.
    var confirmation by rememberSaveable(accountId, lottery.id) {
        mutableStateOf<ReservationConfirmation?>(null)
    }
    val notifyReservation = rememberReservationConfirmationNotifier(accountId, notificationsEnabled)
    var message by remember(accountId, lottery.id) { mutableStateOf<String?>(null) }
    var loadFailed by remember(accountId, lottery.id) { mutableStateOf(false) }
    var canBook by remember(accountId, lottery.id) { mutableStateOf(false) }
    var attempt by remember(accountId, lottery.id) { mutableStateOf(0) }
    // AI Citation [AI-45] Anthropic, Claude Code, declining from the campsite choice. See the AI Documentation.
    // A winner can decline here as on the campsite page, without going back to it.
    var declined by rememberSaveable(lottery.id) { mutableStateOf(false) }
    var showDeclineConfirmation by remember(lottery.id) { mutableStateOf(false) }
    var declining by remember(lottery.id) { mutableStateOf(false) }
    var declineError by remember(lottery.id) { mutableStateOf<String?>(null) }
    // AI Citation [AI-45] Anthropic, Claude Code, live lottery cancellation. See the AI Documentation.
    // Read on every lottery update, so a cancellation closes the offer while this screen is open.
    // Removing the owner cancels the lottery and its offers.
    val cancelled = lottery.drawStatus == "CANCELLED"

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
            cancelled -> item {
                Text("This lottery was cancelled, so its reservation offer is closed.")
            }
            confirmed -> item {
                Text("Reservation confirmed at $confirmedSiteName. View it in My Trips.")
            }
            declined -> item { Text("You have declined this reservation opportunity.") }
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
                item {
                    OutlinedButton(
                        onClick = { showDeclineConfirmation = true },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Decline Reservation")
                    }
                }
            }
        }
    }

    val selectedSite = sites.singleOrNull() ?: sites.firstOrNull { it.id == selectedSiteId }
    confirmation?.let { saved ->
        ReservationConfirmationDialog(
            confirmation = saved,
            receipt = saved.toReceipt(selectedSite),
            notificationsEnabled = notificationsEnabled,
            onClose = { confirmation = null }
        )
    }
    if (canBook && !cancelled && !confirmed && !declined && selectedSite != null) {
        ReservationDateSelectionDialog(
            lottery = lottery,
            campsite = selectedSite,
            controller = controller,
            otherCampsiteNames = sites.filter { it.id != selectedSite.id }
                .map { it.name.ifBlank { "Campsite" } },
            onDismiss = {
                if (sites.size == 1) {
                    onBack()
                } else {
                    selectedSiteId = null
                }
            },
            onConfirmed = { saved ->
                confirmedSiteName = saved.campsiteName
                confirmed = true
                confirmation = saved
                notifyReservation(saved.toReceipt(selectedSite))
            },
            onDecline = { showDeclineConfirmation = true }
        )
    }

    if (showDeclineConfirmation && !cancelled) {
        AlertDialog(
            onDismissRequest = {
                if (!declining) {
                    showDeclineConfirmation = false
                    declineError = null
                }
            },
            title = { Text("Decline reservation?") },
            text = {
                // The error stays in this dialog so it shows above the date picker too.
                Text(
                    declineError
                        ?: "You will not be able to reclaim this reservation opportunity."
                )
            },
            confirmButton = {
                TextButton(
                    enabled = !declining,
                    onClick = {
                        declining = true
                        declineError = null
                        controller.declineReservationOffer(
                            lotteryId = lottery.id,
                            accountId = accountId,
                            onSuccess = {
                                declining = false
                                showDeclineConfirmation = false
                                declined = true
                            },
                            onError = { error ->
                                declining = false
                                declineError = error
                            }
                        )
                    }
                ) {
                    Text(if (declining) "Declining..." else "Yes, Decline")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        showDeclineConfirmation = false
                        declineError = null
                    },
                    enabled = !declining
                ) { Text("Cancel") }
            }
        )
    }
}
