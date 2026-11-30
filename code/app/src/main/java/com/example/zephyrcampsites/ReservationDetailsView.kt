// Displays an entrant's reservation details and available actions.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import com.example.zephyrcampsites.ui.theme.ACCESSIBLE_LIGHT_COLORS
import java.text.NumberFormat
import java.util.Date
import java.util.Locale

private val RESERVATION_RED = Color(0xFFF44343)
private val BackButtonGrey = Color(0xFFD9D9D9)

/**
 * Displays the full details of an entrant's campsite reservation.
 * This view receives all data from its caller.
 * @param reservation Reservation being displayed.
 * @param campsite Associated campsite, or null if unavailable.
 * @param isPast Whether to display the past-reservation layout.
 * @param imageContent Existing campsite image composable.
 * @param onViewMap Called when VIEW MAP is selected.
 * @param onMessageOwner Called when MESSAGE OWNER is selected.
 * @param onCancelReservation Called when CANCEL RESERVATION is selected.
 * @param onRateCampsite Called when RATE CAMPSITE is selected.
 * @param onBack Called when BACK is selected.
 * @param numberOfGuests Number of guests, if available.
 * @param totalPaid Formatted total payment, if available.
 * @param userRating Entrant's saved rating, if available.
 * @param currentTime Time shared with the Trips list to determine the reservation's status.
 * @param cancellationPending Whether My Trips is waiting for Firebase to verify the cancellation.
 */
// AI Citation [AI-21]
// OpenAI, ChatGPT assisted with active and past
// reservation details layouts and action callbacks.
// AI usage and citation documented in the GitHub Wiki.
@Composable
fun ReservationDetailsView(
    reservation: ReservedUser,
    campsite: Campsite?,
    isPast: Boolean,
    imageContent: @Composable (Campsite) -> Unit,
    onViewMap: () -> Unit,
    onMessageOwner: () -> Unit,
    onCancelReservation: () -> Unit,
    onRateCampsite: () -> Unit,
    onBack: () -> Unit,
    numberOfGuests: Int? = null,
    totalPaid: String? = null,
    userRating: String? = null,
    currentTime: Date = Date(),
    cancellationPending: Boolean = false
) {
    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Keeps saved dates and prices in My Trips.
    // See the team AI Documentation Google Doc.
    val receipt = ReservationReceipt(reservation, campsite)
    val startDate = receipt.confirmationCheckIn.ifEmpty { "N/A" }
    val endDate = receipt.confirmationCheckout.ifEmpty { "N/A" }
    val paidAmount = totalPaid?.takeIf { it.isNotBlank() }
    val savedCost = reservation.totalPriceCents?.let {
        NumberFormat.getCurrencyInstance(Locale.CANADA).format(it / 100.0)
    }
    val priceText = if (paidAmount == null && savedCost != null) {
        "Reservation Cost: $savedCost"
    } else {
        "Total Paid: " + (paidAmount ?: "N/A")
    }

    val status = reservation.displayStatus(currentTime, campsite?.ownerID)
    val closed = reservation.isClosed()
    val canCancel = !isPast && !cancellationPending && canCancelReservation(reservation, currentTime)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(accessibilityColor(Color.White, MaterialTheme.colorScheme.surface))
            .testTag("reservationDetailsScreen")
    ) {
        Column(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
        ) {
            // Campsite image at the top of the page.
            if (campsite != null) {
                imageContent(campsite)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(155.dp)
                        .background(accessibilityColor(Color(0xFFE5E9E5), MaterialTheme.colorScheme.surfaceVariant)),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Campsite image unavailable")
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 23.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(9.dp)
            ) {
                Text(
                    text = campsite?.name
                        ?.takeIf { it.isNotBlank() }
                        ?: "Campsite unavailable",
                    fontSize = 29.sp,
                    fontWeight = FontWeight.Normal,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.testTag(
                        "reservationDetailsCampsiteName"
                    )
                )

                Text(
                    text = campsite?.location
                        ?.takeIf { it.isNotBlank() }
                        ?: "N/A",
                    fontSize = 19.sp,
                    modifier = Modifier.testTag(
                        "reservationDetailsLocation"
                    )
                )

                Spacer(modifier = Modifier.height(4.dp))

                Text(
                    text = "Dates: $startDate to $endDate",
                    fontSize = 15.sp,
                    modifier = Modifier.testTag(
                        "reservationDetailsDates"
                    )
                )

                Text(
                    text = "Number of Guests: " +
                            (numberOfGuests?.toString() ?: "N/A"),
                    fontSize = 15.sp
                )

                Text(
                    text = priceText,
                    fontSize = 15.sp
                )

                Text(
                    text = "Status: $status",
                    fontSize = 15.sp,
                    modifier = Modifier.testTag(
                        "reservationDetailsStatus"
                    )
                )

                // AI Citation [AI-56] (Bhav Saluja).
                // OpenAI, Codex, US 01.07.01, 2026-11-29. Shows the booked policy and refund state.
                // See the team AI Documentation Google Doc.
                if (reservation.isOwnerRejected(campsite?.ownerID)) {
                    Text("Refund status: ${reservation.displayRefundStatus()}", fontSize = 15.sp)
                }
                if (canCancel) {
                    Text("Cancellation policy", fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(reservation.cancellationPolicyText(campsite), fontSize = 15.sp)
                }
                if (cancellationPending && !closed) {
                    Text("Waiting for Firebase to confirm the cancellation.", fontSize = 15.sp)
                }

                if (reservation.canDownloadReceipt()) {
                    ReservationCsvDownload(receipt)
                }
                // AI Citation [AI-57]
                // OpenAI, Codex, US 01.07.02, 2026-11-29. Reopens a saved cancellation export.
                // See Bhav's entry in the team's AI Documentation Google Doc.
                if (isPast) {
                    CancellationReceipt.fromSavedCancellation(reservation, campsite)?.let { cancellation ->
                        ReservationCsvDownload(
                            filename = cancellation.filename,
                            csv = cancellation::csv,
                            buttonText = "Download Cancellation CSV"
                        )
                    }
                }

                if (isPast && !closed) {
                    Text(
                        text = "Your Rating: " +
                                (userRating
                                    ?.takeIf { it.isNotBlank() }
                                    ?: "Not rated"),
                        fontSize = 15.sp,
                        modifier = Modifier.testTag(
                            "reservationDetailsRating"
                        )
                    )
                }
            }
        }
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 23.dp)
                .padding(bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            if (!isPast) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(18.dp)
                ) {
                    Button(
                        onClick = onViewMap,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 50.dp)
                            .testTag("viewReservationMapButton"),
                        shape = RoundedCornerShape(5.dp),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN),
                            contentColor = Color.White
                        ),
                        contentPadding = PaddingValues(horizontal = 4.dp)
                    ) {
                        Text("VIEW MAP", fontSize = 13.sp)
                    }

                    if (!closed) {
                        MessageOwnerButton(onMessageOwner, Modifier.weight(1f))
                    }
                }

            }
            if (canCancel) {
                Button(
                    onClick = onCancelReservation,
                    modifier = Modifier
                        .heightIn(min = 50.dp)
                        .testTag("cancelReservationButton"),
                    shape = RoundedCornerShape(5.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accessibilityColor(RESERVATION_RED, ACCESSIBLE_LIGHT_COLORS.error),
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = "CANCEL RESERVATION",
                        fontSize = 14.sp
                    )
                }
            }
            if (isPast && !closed) {
                MessageOwnerButton(onMessageOwner)
                Button(
                    onClick = onRateCampsite,
                    modifier = Modifier
                        .heightIn(min = 50.dp)
                        .testTag("rateReservationCampsiteButton"),
                    shape = RoundedCornerShape(5.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN),
                        contentColor = Color.White
                    )
                ) {
                    Text(
                        text = "RATE CAMPSITE",
                        fontSize = 14.sp
                    )
                }
            }

            Spacer(modifier = Modifier.height(55.dp))

            Button(
                onClick = onBack,
                modifier = Modifier
                    .align(Alignment.End)
                    .width(110.dp)
                    .heightIn(min = 42.dp)
                    .testTag("reservationDetailsBackButton"),
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = BackButtonGrey,
                    contentColor = Color.Black
                )
            ) {
                Text("BACK", fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun MessageOwnerButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 50.dp).testTag("messageReservationOwnerButton"),
        shape = RoundedCornerShape(5.dp),
        colors = ButtonDefaults.buttonColors(containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN), contentColor = Color.White),
        contentPadding = PaddingValues(horizontal = 4.dp)
    ) {
        Text("MESSAGE OWNER", fontSize = 12.sp)
    }
}

/** Returns the acknowledged policy, with the current campsite text as a legacy fallback. */
internal fun ReservedUser.cancellationPolicyText(campsite: Campsite?): String {
    return (bookedPolicy ?: campsite?.rulesAndPoliciesText().orEmpty())
        .ifBlank { "No cancellation policy provided." }
}
