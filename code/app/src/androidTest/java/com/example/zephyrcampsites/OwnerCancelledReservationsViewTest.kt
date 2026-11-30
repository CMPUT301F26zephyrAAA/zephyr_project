// Exercises the owner Cancelled Reservations controls without Firebase.
package com.example.zephyrcampsites

import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import org.junit.Rule
import org.junit.Test
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class OwnerCancelledReservationsViewTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun cancelledTabShowsCancelledAndRejectedReservationsOnly() {
        val active = reservation(id = "active", campsiteName = "Active Pines")
        val completed = reservation(
            id = "completed",
            campsiteName = "Completed Pines",
            startMillis = 20_000L,
            endMillis = 90_000L
        )
        val cancelled = reservation(
            id = "cancelled",
            campsiteName = "Cancelled Lake",
            cancelled = true,
            status = "cancelled",
            cancelledByRole = "entrant"
        )
        val rejected = cancelled.copy(
            id = "rejected",
            campsiteName = "Rejected Lake",
            status = "rejected",
            cancelledByRole = "owner"
        )

        compose.setContent {
            OwnerReservationListHarness(listOf(active, completed, cancelled, rejected))
        }

        compose.onNodeWithText("Active Pines").assertExists()
        compose.onNodeWithText("Cancelled Lake").assertDoesNotExist()
        compose.onNodeWithText("Rejected Lake").assertDoesNotExist()
        compose.onNodeWithText("Cancelled").performClick()
        compose.onNodeWithText("Cancelled Lake").assertExists()
        compose.onNodeWithText("Rejected Lake").assertExists()
        compose.onNodeWithText("Active Pines").assertDoesNotExist()
        compose.onNodeWithText("Completed Pines").assertDoesNotExist()
        compose.onNodeWithText("Past").performClick()
        compose.onNodeWithText("Completed Pines").assertExists()
        compose.onNodeWithText("Cancelled Lake").assertDoesNotExist()
        compose.onNodeWithText("Rejected Lake").assertDoesNotExist()
    }

    @Test
    fun cancelledCardShowsBookingSummaryAndOpensCancellationDetails() {
        val reservation = reservation(
            id = "cancelled",
            campsiteName = "Northern Lights Haven",
            entrantName = "Daniel Johnson",
            startMillis = 1_700_000_000_000L,
            endMillis = 1_700_172_800_000L,
            cancelled = true,
            status = "cancelled",
            cancelledByRole = "owner",
            cancelledAtMillis = 1_699_900_000_000L,
            cancellationReason = "The access road is closed."
        )
        val dateFormat = SimpleDateFormat("MMM d, yyyy", Locale.getDefault())
        val bookingDates = "${dateFormat.format(Date(reservation.startMillis))} – " +
            dateFormat.format(Date(reservation.endMillis))

        compose.setContent {
            var selectedReservation by remember { mutableStateOf<OwnerReservation?>(null) }
            if (selectedReservation == null) {
                OwnerReservationsListView(
                    reservations = listOf(reservation),
                    currentTimeMillis = CURRENT_TIME_MILLIS,
                    selectedTab = OwnerReservationTab.CANCELLED,
                    isLoading = false,
                    isRefreshing = false,
                    errorMessage = null,
                    successMessage = null,
                    onRefresh = {},
                    onRetry = {},
                    onSelectTab = {},
                    onViewDetails = { selectedReservation = it },
                    onBack = {},
                    listState = rememberLazyListState()
                )
            } else {
                val selected = checkNotNull(selectedReservation)
                OwnerReservationDetailsView(
                    reservation = selected,
                    currentTimeMillis = CURRENT_TIME_MILLIS,
                    isPast = false,
                    cancelledByLabel = selected.cancellationActorLabel(),
                    errorMessage = null,
                    onMessageEntrant = null,
                    onReject = null,
                    onBack = { selectedReservation = null }
                )
            }
        }

        compose.onNodeWithText("Northern Lights Haven").assertExists()
        compose.onNodeWithText("Daniel Johnson").assertExists()
        compose.onNodeWithText(bookingDates).assertExists()
        compose.onNodeWithText("Cancelled by: Owner").assertExists()
        compose.onNodeWithText("Northern Lights Haven").performClick()
        compose.onNodeWithText("Cancellation Details").assertIsDisplayed()
        compose.onNodeWithText("Owner").assertExists()
        compose.onNodeWithText("The access road is closed.").assertExists()
    }

    @Test
    fun missingCancellationMetadataIsShownAsUnknown() {
        val reservation = reservation(
            id = "legacy",
            campsiteName = "Legacy Pines",
            cancelled = true,
            status = "cancelled"
        )

        compose.setContent {
            OwnerReservationDetailsView(
                reservation = reservation,
                currentTimeMillis = CURRENT_TIME_MILLIS,
                isPast = false,
                cancelledByLabel = reservation.cancellationActorLabel(),
                errorMessage = null,
                onMessageEntrant = null,
                onReject = null,
                onBack = {}
            )
        }

        compose.onNodeWithText("Unknown").assertExists()
        compose.onNodeWithText("Not recorded").assertExists()
        compose.onNodeWithText("No reason provided.").assertExists()
    }

    @Test
    fun cancelledTabShowsEmptyAndErrorStates() {
        var showError by mutableStateOf(false)
        compose.setContent {
            OwnerReservationsListView(
                reservations = emptyList(),
                currentTimeMillis = CURRENT_TIME_MILLIS,
                selectedTab = OwnerReservationTab.CANCELLED,
                isLoading = false,
                isRefreshing = false,
                errorMessage = if (showError) "Unable to load reservations." else null,
                successMessage = null,
                onRefresh = {},
                onRetry = {},
                onSelectTab = {},
                onViewDetails = {},
                onBack = {},
                listState = rememberLazyListState()
            )
        }
        compose.onNodeWithText("No cancelled reservations.").assertIsDisplayed()
        compose.runOnIdle {
            showError = true
        }
        compose.onNodeWithText("Unable to load reservations.").assertIsDisplayed()
        compose.onNodeWithText("Retry").assertExists()
    }

    @Test
    fun refreshedRejectedReservationAppearsInCancelledTab() {
        val rejected = reservation(
            id = "rejected",
            campsiteName = "Refreshed Rejection",
            cancelled = true,
            status = "rejected",
            cancelledByRole = "owner",
            cancelledAtMillis = CURRENT_TIME_MILLIS
        )

        compose.setContent {
            var reservations by remember { mutableStateOf(emptyList<OwnerReservation>()) }
            val controller = remember { ReservationsController() }
            OwnerReservationsListView(
                reservations = controller.filterCancelledOwnerReservations(reservations),
                currentTimeMillis = CURRENT_TIME_MILLIS,
                selectedTab = OwnerReservationTab.CANCELLED,
                isLoading = false,
                isRefreshing = false,
                errorMessage = null,
                successMessage = null,
                onRefresh = { reservations = listOf(rejected) },
                onRetry = {},
                onSelectTab = {},
                onViewDetails = {},
                onBack = {},
                listState = rememberLazyListState()
            )
        }

        compose.onNodeWithText("Refreshed Rejection").assertDoesNotExist()
        compose.onNodeWithText("Refresh").performClick()
        compose.onNodeWithText("Refreshed Rejection").assertExists()
        compose.onNodeWithText("Rejected").assertExists()
    }

    @Composable
    private fun OwnerReservationListHarness(reservations: List<OwnerReservation>) {
        var selectedTab by remember { mutableStateOf(OwnerReservationTab.ACTIVE) }
        val controller = remember { ReservationsController() }
        val displayedReservations = when (selectedTab) {
            OwnerReservationTab.ACTIVE -> controller.filterActiveOwnerReservations(
                reservations,
                CURRENT_TIME_MILLIS
            )
            OwnerReservationTab.PAST -> controller.filterPastOwnerReservations(
                reservations,
                CURRENT_TIME_MILLIS
            )
            OwnerReservationTab.CANCELLED -> controller.filterCancelledOwnerReservations(reservations)
        }
        OwnerReservationsListView(
            reservations = displayedReservations,
            currentTimeMillis = CURRENT_TIME_MILLIS,
            selectedTab = selectedTab,
            isLoading = false,
            isRefreshing = false,
            errorMessage = null,
            successMessage = null,
            onRefresh = {},
            onRetry = {},
            onSelectTab = { selectedTab = it },
            onViewDetails = {},
            onBack = {},
            listState = rememberLazyListState()
        )
    }

    private fun reservation(
        id: String,
        campsiteName: String,
        entrantName: String = "Taylor",
        startMillis: Long = 200_000L,
        endMillis: Long = 300_000L,
        cancelled: Boolean = false,
        status: String = "confirmed",
        cancelledByRole: String? = null,
        cancelledAtMillis: Long? = null,
        cancellationReason: String? = null
    ): OwnerReservation {
        return OwnerReservation(
            id = id,
            campsiteName = campsiteName,
            entrantName = entrantName,
            startMillis = startMillis,
            endMillis = endMillis,
            cancelled = cancelled,
            status = status,
            cancelledByRole = cancelledByRole,
            cancelledAtMillis = cancelledAtMillis,
            cancellationReason = cancellationReason
        )
    }

    private companion object {
        const val CURRENT_TIME_MILLIS = 100_000L
    }
}
