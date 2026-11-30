// Coordinates Trips tabs, reservation details, chat, and cancellation.
package com.example.zephyrcampsites

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import kotlinx.coroutines.delay
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

private const val MY_TRIPS_LOTTERIES_TAB = 0
private const val MY_TRIPS_PAST_TAB = 2
private const val TRIPS_CLOCK_REFRESH_MS = 60_000L
private const val RESERVATIONS_LOAD_TIMEOUT_MS = 10_000L
private const val PENDING_CANCELLATIONS_PREFERENCES = "pending_reservation_cancellations"

private enum class ReservationPage {
    DETAILS,
    MESSAGE_OWNER
}

@Composable
fun MyTripsNavigation(
    accountId: String,
    accountsController: AccountsController,
    reservationsController: ReservationsController,
    lotteryModel: LotteryModel,
    waitingListModel: WaitingListModel,
    campsiteForId: (String) -> Campsite?,
    imageContent: @Composable (Campsite) -> Unit,
    onOpenCampsite: (Int) -> Unit,
    onRateCampsite: (String) -> Unit,
    onBack: () -> Unit,
    notificationsEnabled: Boolean = false
) {
    val chatModel = remember { ReservationChatModel() }
    val notifyCancellation = rememberCancellationConfirmationNotifier(accountId, notificationsEnabled)
    var cancellationReceipt by rememberSaveable(accountId) { mutableStateOf<CancellationReceipt?>(null) }
    val context = LocalContext.current.applicationContext
    val pendingPreferences = remember(context) {
        context.getSharedPreferences(PENDING_CANCELLATIONS_PREFERENCES, Context.MODE_PRIVATE)
    }
    var pendingCancellationVersions by remember(accountId, pendingPreferences) {
        mutableStateOf(pendingPreferences.getStringSet(accountId, emptySet()).orEmpty().associateWith { 0 })
    }
    var selectedTab by rememberSaveable(accountId) {
        mutableIntStateOf(MY_TRIPS_LOTTERIES_TAB)
    }

    var selectedReservationId by rememberSaveable(accountId) {
        mutableStateOf<String?>(null)
    }
    var page by rememberSaveable(accountId) {
        mutableStateOf(ReservationPage.DETAILS)
    }
    var showCancelDialog by remember(accountId) { mutableStateOf(false) }
    var cancellationInProgress by remember(accountId) { mutableStateOf(false) }
    var cancellationError by remember(accountId) { mutableStateOf<String?>(null) }
    var reservations by remember(accountId) {
        mutableStateOf<List<ReservedUser>?>(null)
    }
    var serverReservations by remember(accountId) {
        mutableStateOf(emptyList<ReservedUser>())
    }
    var serverSnapshotVersion by remember(accountId) { mutableIntStateOf(0) }
    var error by remember(accountId) { mutableStateOf<String?>(null) }
    var retry by remember(accountId) { mutableIntStateOf(0) }

    DisposableEffect(accountId, reservationsController, retry) {
        var requestActive = true
        reservations = null
        error = null

        val listener = reservationsController.observeReservations(
            accountId = accountId,
            onSuccess = { result ->
                if (requestActive) {
                    serverReservations = result
                    serverSnapshotVersion++
                    reservations = result
                    error = null
                }
            },
            onError = { exception ->
                if (requestActive) {
                    error = exception.message ?: "Unable to load reservations."
                }
            }
        )

        onDispose {
            requestActive = false
            listener?.remove()
        }
    }

    LaunchedEffect(accountId, retry) {
        delay(RESERVATIONS_LOAD_TIMEOUT_MS)
        if (reservations == null && error == null) {
            error = "Unable to connect to load reservations."
        }
    }

    fun savePendingCancellations(versions: Map<String, Int>) {
        pendingCancellationVersions = versions
        pendingPreferences.edit().putStringSet(accountId, versions.keys.toSet()).apply()
    }

    fun isCancellationPending(reservationId: String): Boolean {
        val versionAtRequest = pendingCancellationVersions[reservationId] ?: return false
        return serverSnapshotVersion <= versionAtRequest
    }

    fun showCancellationReceipt(cancelled: ReservedUser) {
        val receipt = CancellationReceipt.fromSavedCancellation(
            cancelled, campsiteForId(cancelled.campsiteId)
        ) ?: return
        selectedReservationId = cancelled.id
        selectedTab = MY_TRIPS_PAST_TAB
        page = ReservationPage.DETAILS
        showCancelDialog = false
        cancellationReceipt = receipt
        notifyCancellation(receipt)
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Resolves pending cancellations and enables safe retries.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    LaunchedEffect(
        serverSnapshotVersion, pendingCancellationVersions, cancellationReceipt,
        cancellationInProgress, showCancelDialog, selectedReservationId
    ) {
        if (pendingCancellationVersions.isEmpty()) {
            return@LaunchedEffect
        }

        val byId = serverReservations.associateBy { it.id }
        // A fresh open booking enables a manual retry. Keep watching it because
        // the original request may commit after this snapshot.
        val remaining = pendingCancellationVersions.filter { (id, versionAtRequest) ->
            val reservation = byId[id]
            serverSnapshotVersion <= versionAtRequest ||
                (reservation != null &&
                    (!reservation.isClosed() || reservation.entrantCancellationTime(accountId) != null))
        }
        val confirmed = serverReservations.firstOrNull { reservation ->
            reservation.id in remaining && reservation.entrantCancellationTime(accountId) != null &&
                (!showCancelDialog || reservation.id == selectedReservationId)
        }
        if (confirmed != null && cancellationReceipt == null && !cancellationInProgress) {
            savePendingCancellations(remaining - confirmed.id)
            showCancellationReceipt(confirmed)
        } else if (remaining != pendingCancellationVersions) {
            savePendingCancellations(remaining)
        }
    }

    fun goBack() {
        when {
            cancellationReceipt != null -> cancellationReceipt = null
            page != ReservationPage.DETAILS -> page = ReservationPage.DETAILS
            selectedReservationId != null -> selectedReservationId = null
            else -> onBack()
        }
    }

    BackHandler(
        enabled = !showCancelDialog &&
                (cancellationReceipt != null || selectedReservationId != null ||
                    page != ReservationPage.DETAILS)
    ) {
        goBack()
    }

    cancellationReceipt?.let { receipt ->
        CancellationConfirmationView(
            receipt = receipt,
            onDone = {
                cancellationReceipt = null
                selectedReservationId = null
            },
            onBack = ::goBack
        )
        return
    }

    val selected = reservations?.firstOrNull { it.id == selectedReservationId }
    var now by remember { mutableStateOf(Date()) }
    LaunchedEffect(reservations) {
        while (true) {
            val currentTime = System.currentTimeMillis()
            now = Date(currentTime)
            val nextBoundary = reservations.orEmpty().asSequence()
                .filterNot { it.isClosed() }
                .flatMap { sequenceOf(it.bookedPeriodStart?.time, it.bookedPeriodEnd?.time) }
                .filterNotNull()
                .filter { it > currentTime }
                .minOrNull()
            delay(nextBoundary?.minus(currentTime)?.coerceAtMost(TRIPS_CLOCK_REFRESH_MS)
                ?: TRIPS_CLOCK_REFRESH_MS)
        }
    }

    when (page) {
        ReservationPage.MESSAGE_OWNER -> {
            when {
                selected != null -> {
                    val campsite = campsiteForId(selected.campsiteId)
                    ReservationChatScreen(
                        reservation = selected,
                        ownerId = campsite?.ownerID.orEmpty(),
                        campsiteName = campsite?.name.orEmpty(),
                        accountsController = accountsController,
                        chatModel = chatModel,
                        onBack = ::goBack
                    )
                }
                reservations == null && error == null -> {
                    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                        CircularProgressIndicator()
                    }
                }
                else -> FeaturePage("Reservation unavailable", ::goBack)
            }
            return
        }

        ReservationPage.DETAILS -> Unit
    }

    if (selected != null) {
        val campsite = campsiteForId(selected.campsiteId)
        val cancellationPending = isCancellationPending(selected.id)
        val canCancel = !cancellationPending && canCancelReservation(selected, now)
        ReservationDetailsView(
            reservation = selected,
            campsite = campsite,
            isPast = selectedTab == MY_TRIPS_PAST_TAB || selected.isClosed() ||
                    selected.bookedPeriodEnd?.after(now) == false,
            imageContent = imageContent,
            onViewMap = {
                selected.campsiteId.toIntOrNull()?.let(onOpenCampsite)
            },
            onMessageOwner = { page = ReservationPage.MESSAGE_OWNER },
            onCancelReservation = {
                cancellationError = null
                showCancelDialog = true
            },
            onRateCampsite = { onRateCampsite(selected.campsiteId) },
            onBack = { goBack() },
            numberOfGuests = selected.numberOfGuests,
            totalPaid = selected.totalPaid?.let {
                NumberFormat.getCurrencyInstance(Locale.CANADA).format(it)
            },
            currentTime = now,
            cancellationPending = cancellationPending
        )

        if (showCancelDialog) {
            // AI Citation [AI-56] (Bhav Saluja).
            // OpenAI, Codex, US 01.07.01, 2026-11-29. Wires the confirmation to Firebase.
            // See the team AI Documentation Google Doc.
            CancelReservationDialog(
                policy = selected.cancellationPolicyText(campsite),
                canCancel = canCancel,
                saving = cancellationInProgress,
                error = cancellationError,
                onDismiss = { showCancelDialog = false },
                onConfirm = confirm@{
                    if (!canCancel || cancellationInProgress || isCancellationPending(selected.id)) {
                        return@confirm
                    }
                    val versionAtRequest = serverSnapshotVersion
                    cancellationInProgress = true
                    cancellationError = null
                    reservationsController.cancelEntrantReservation(
                        reservation = selected,
                        accountId = accountId,
                        onSuccess = { cancelled ->
                            reservations = reservations.orEmpty().map { booking ->
                                if (booking.id == cancelled.id && !booking.isClosed()) {
                                    cancelled
                                } else {
                                    booking
                                }
                            }
                            cancellationInProgress = false
                            showCancelDialog = false
                            if (cancelled.id in pendingCancellationVersions) {
                                savePendingCancellations(pendingCancellationVersions - cancelled.id)
                            }
                            showCancellationReceipt(cancelled)
                        },
                        onVerificationPending = {
                            savePendingCancellations(pendingCancellationVersions + (selected.id to versionAtRequest))
                            cancellationInProgress = false
                            showCancelDialog = false
                        },
                        onError = { exception ->
                            cancellationInProgress = false
                            cancellationError = exception.message ?: "Unable to cancel the reservation."
                        }
                    )
                }
            )
        }
        return
    }

    val loadedReservations = reservations
    val loadError = error

    Column(modifier = Modifier.fillMaxSize()) {
        TextButton(onClick = { goBack() },
            modifier = Modifier.padding(8.dp),
            shape = RoundedCornerShape(10.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = whiteLabelActionColor(Color(0xFF2E7D32)),
                contentColor = Color.White)
        ) {
            Text("Back")
        }

        // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
        Box(modifier = Modifier.weight(1f)) {
            ReservationsView(
                activeReservations = reservationsController
                    .filterActiveReservations(loadedReservations.orEmpty(), now),
                pastReservations = reservationsController
                    .filterPastReservations(loadedReservations.orEmpty(), now),
                selectedTab = selectedTab,
                onSelectedTabChange = { selectedTab = it },
                campsiteForId = campsiteForId,
                onViewDetails = { selectedReservationId = it.id },
                lotteriesContent = {
                    JoinedLotteriesView(
                        accountId = accountId,
                        waitingListModel = waitingListModel,
                        lotteryModel = lotteryModel,
                        campsiteForId = campsiteForId,
                        onOpenCampsite = onOpenCampsite
                    )
                },
                reservationsStateContent = when {
                    loadError != null -> ({
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(loadError)
                            Button(onClick = { retry++ }) { Text("Retry") }
                        }
                    })
                    loadedReservations == null -> ({
                        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    })
                    else -> null
                },
                unreadIndicator = { booking, ownerId ->
                    ReservationUnreadBadge(booking, ownerId, chatModel)
                },
                imageContent = imageContent,
                currentTime = now
            )
        }
    }
}

/** Asks the entrant to confirm after reviewing the policy for the reservation. */
@Composable
private fun CancelReservationDialog(
    policy: String,
    canCancel: Boolean,
    saving: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    AlertDialog(
        onDismissRequest = {
            if (!saving) {
                onDismiss()
            }
        },
        title = { Text("Cancel reservation?") },
        text = {
            Column(
                modifier = Modifier.heightIn(max = 240.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                } else if (!canCancel && !saving) {
                    Text("This reservation can no longer be cancelled.")
                }
                Text("Cancellation policy", style = MaterialTheme.typography.titleSmall)
                Text(policy)
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirm,
                enabled = canCancel && !saving,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError
                )
            ) {
                Text(if (saving) "Cancelling…" else "Cancel reservation")
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                enabled = !saving,
                colors = ButtonDefaults.textButtonColors(
                    contentColor = MaterialTheme.colorScheme.onSurface
                )
            ) {
                Text("Keep reservation")
            }
        }
    )
}
