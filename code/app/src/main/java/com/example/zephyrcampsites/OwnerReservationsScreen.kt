// Coordinates the owner's active and past reservations, details, chat, and rejection flow.
package com.example.zephyrcampsites

import android.os.SystemClock
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

private const val OWNER_RESERVATION_REFRESH_INTERVAL_MS = 30_000L
private const val OWNER_RESERVATION_CLOCK_TICK_MS = 60_000L

internal enum class OwnerReservationTab {
    ACTIVE,
    PAST,
    CANCELLED
}

// AI Citation [AI-39] (Bhav Saluja). OpenAI, Codex, generated owner reservation confirmation.
// AI Citation [AI-49] (Bhav Saluja)
// OpenAI, Codex, November 27, 2026. Connected owner reservation details to the shared chat.
// See Bhav's entry in the team's AI Documentation Google Doc.
@Composable
internal fun OwnerReservationsScreen(
    owner: Account,
    controller: ReservationsController,
    accountsController: AccountsController,
    onBack: () -> Unit
) {
    val chatModel = remember { ReservationChatModel() }
    val activeListState = rememberLazyListState()
    val pastListState = rememberLazyListState()
    val cancelledListState = rememberLazyListState()
    var bookings by remember(owner.id) { mutableStateOf<OwnerReservationList?>(null) }
    var loadedAt by remember(owner.id) { mutableLongStateOf(0L) }
    var serverNowMillis by remember(owner.id) { mutableLongStateOf(0L) }
    var isLoading by remember(owner.id) { mutableStateOf(true) }
    var isRefreshing by remember(owner.id) { mutableStateOf(false) }
    var errorMessage by remember(owner.id) { mutableStateOf<String?>(null) }
    var selectedReservationId by remember(owner.id) { mutableStateOf<String?>(null) }
    var showChat by remember(owner.id, selectedReservationId) { mutableStateOf(false) }
    var rejectionTarget by remember(owner.id) { mutableStateOf<OwnerReservation?>(null) }
    var rejectionReason by remember(owner.id) { mutableStateOf("") }
    var rejectionError by remember(owner.id) { mutableStateOf<String?>(null) }
    var isRejecting by remember(owner.id) { mutableStateOf(false) }
    var successMessage by remember(owner.id) { mutableStateOf<String?>(null) }
    var selectedTab by remember(owner.id) { mutableStateOf(OwnerReservationTab.ACTIVE) }

    fun serverNow(): Long {
        val currentBookings = bookings ?: return 0L
        return currentBookings.serverMillis + SystemClock.elapsedRealtime() - loadedAt
    }

    fun loadReservations() {
        if (isRefreshing) {
            return
        }

        isRefreshing = true
        errorMessage = null
        controller.loadOwnerReservations(
            onSuccess = { result ->
                bookings = result
                loadedAt = SystemClock.elapsedRealtime()
                serverNowMillis = result.serverMillis
                isLoading = false
                isRefreshing = false
            },
            onError = {
                errorMessage = "Unable to load reservations."
                isLoading = false
                isRefreshing = false
            }
        )
    }

    LaunchedEffect(owner.id) {
        loadReservations()
        while (isActive) {
            delay(OWNER_RESERVATION_REFRESH_INTERVAL_MS)
            loadReservations()
        }
    }

    LaunchedEffect(bookings?.serverMillis, loadedAt) {
        while (bookings != null && isActive) {
            serverNowMillis = serverNow()
            delay(OWNER_RESERVATION_CLOCK_TICK_MS)
        }
    }

    val activeReservations = controller.filterActiveOwnerReservations(
        reservations = bookings?.reservations.orEmpty(),
        currentTimeMillis = serverNowMillis
    )
    val pastReservations = controller.filterPastOwnerReservations(
        reservations = bookings?.reservations.orEmpty(),
        currentTimeMillis = serverNowMillis
    )
    val cancelledReservations = controller.filterCancelledOwnerReservations(
        reservations = bookings?.reservations.orEmpty()
    )
    val isPast = selectedTab == OwnerReservationTab.PAST
    val displayedReservations = when (selectedTab) {
        OwnerReservationTab.ACTIVE -> activeReservations
        OwnerReservationTab.PAST -> pastReservations
        OwnerReservationTab.CANCELLED -> cancelledReservations
    }

    val reservation = displayedReservations.firstOrNull { it.id == selectedReservationId }
    LaunchedEffect(selectedReservationId, reservation) {
        if (selectedReservationId != null && reservation == null) {
            selectedReservationId = null
        }
    }

    BackHandler(enabled = reservation != null) {
        if (showChat) {
            showChat = false
        } else {
            selectedReservationId = null
        }
    }

    val chatReservation = reservation?.toChatReservation()
    if (showChat && reservation != null && chatReservation != null) {
        ReservationChatScreen(
            reservation = chatReservation,
            ownerId = owner.id,
            campsiteName = reservation.campsiteName,
            accountsController = accountsController,
            chatModel = chatModel,
            onBack = { showChat = false },
            ownerReply = true,
            entrantName = reservation.entrantName
        )
    } else if (reservation == null) {
        OwnerReservationsListView(
            reservations = displayedReservations,
            currentTimeMillis = serverNowMillis,
            ownerId = owner.id,
            selectedTab = selectedTab,
            isLoading = isLoading,
            isRefreshing = isRefreshing,
            errorMessage = errorMessage,
            successMessage = successMessage,
            onRefresh = ::loadReservations,
            onRetry = ::loadReservations,
            onSelectTab = { tab ->
                selectedTab = tab
                selectedReservationId = null
            },
            onViewDetails = { selectedReservationId = it.id },
            onBack = onBack,
            listState = when (selectedTab) {
                OwnerReservationTab.ACTIVE -> activeListState
                OwnerReservationTab.PAST -> pastListState
                OwnerReservationTab.CANCELLED -> cancelledListState
            }
        )
    } else {
        OwnerReservationDetailsView(
            reservation = reservation,
            currentTimeMillis = serverNowMillis,
            isPast = isPast,
            cancelledByLabel = if (reservation.isCancelled()) {
                reservation.cancellationActorLabel(owner.id)
            } else {
                null
            },
            errorMessage = errorMessage,
            onMessageEntrant = if (chatReservation != null) { { showChat = true } } else { null },
            onReject = if (reservation.canBeRejected(serverNowMillis)) {
                {
                    rejectionTarget = reservation
                    rejectionReason = ""
                    rejectionError = null
                }
            } else {
                null
            },
            onBack = { selectedReservationId = null }
        )
    }

    rejectionTarget?.let { target ->
        AlertDialog(
            onDismissRequest = {
                if (!isRejecting) {
                    rejectionTarget = null
                }
            },
            title = { Text("Reject Reservation?") },
            text = {
                Column {
                    Text(
                        "The entrant will be notified, and these dates will become available again."
                    )
                    OutlinedTextField(
                        value = rejectionReason,
                        onValueChange = { value ->
                            if (value.length <= 500) {
                                rejectionReason = value
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("Rejection reason (optional)") },
                        supportingText = { Text("Up to 500 characters") },
                        enabled = !isRejecting
                    )
                    rejectionError?.let {
                        Text(it, color = androidx.compose.material3.MaterialTheme.colorScheme.error)
                    }
                }
            },
            dismissButton = {
                TextButton(
                    onClick = { rejectionTarget = null },
                    enabled = !isRejecting
                ) {
                    Text("Go Back")
                }
            },
            confirmButton = {
                Button(
                    modifier = Modifier.testTag("confirmReservationRejection"),
                    enabled = !isRejecting,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.error
                    ),
                    onClick = {
                        if (target.startMillis <= serverNow()) {
                            rejectionTarget = null
                            errorMessage =
                                "This reservation has already started and cannot be rejected."
                        } else {
                            isRejecting = true
                            rejectionError = null
                            controller.rejectOwnerReservation(
                                reservation = target,
                                owner = owner,
                                reason = rejectionReason.trim(),
                                onSuccess = { result ->
                                    isRejecting = false
                                    rejectionTarget = null
                                    selectedReservationId = null
                                    selectedTab = OwnerReservationTab.PAST
                                    successMessage = if (result.entrantNotified) {
                                        "Reservation rejected. The entrant has been notified."
                                    } else {
                                        "Reservation rejected. The entrant has notifications turned off."
                                    }
                                    loadReservations()
                                },
                                onError = {
                                    isRejecting = false
                                    rejectionError =
                                        "Unable to reject. Refresh to check the reservation's current status."
                                }
                            )
                        }
                    }
                ) {
                    Text(if (isRejecting) "Rejecting…" else "Reject Reservation")
                }
            }
        )
    }
}
