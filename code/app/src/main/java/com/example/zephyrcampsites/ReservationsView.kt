// Displays the entrant's Trips tabs and reservation cards.
package com.example.zephyrcampsites

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Displays an entrant's active and past campsite reservations.
 * Provides navigation between Lotteries, Reservations, and Past Reservations.
 * Reservation cards show campsite details and allow the entrant to open the selected reservation.
 * @param activeReservations Active and upcoming reservations.
 * @param pastReservations Completed, cancelled, and rejected reservations sorted newest first.
 * @param campsiteForId Returns an already loaded campsite for a campsite ID.
 * @param onViewDetails Called when the entrant selects VIEW DETAILS.
 * @param lotteriesContent Displays the entrant’s joined lotteries.
 * @param unreadIndicator Displays unread message status for a reservation and its campsite owner.
 * @param imageContent Composable used to display an existing campsite image.
 * @param currentTime Time used to display the same status as reservation details.
 */
// AI Citation [AI-18], [AI-19]
// OpenAI, ChatGPT assisted with Compose reservation
// UI structure, tabs, test tags, and accessibility.
// AI usage and citations documented in the GitHub Wiki.
// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
@Composable fun ReservationsView(
    activeReservations: List<ReservedUser>,
    pastReservations: List<ReservedUser>,
    selectedTab: Int = 1,
    onSelectedTabChange: (Int) -> Unit = {},
    campsiteForId: (String) -> Campsite?,
    onViewDetails: (ReservedUser) -> Unit,
    lotteriesContent: @Composable () -> Unit,
    reservationsStateContent: (@Composable () -> Unit)? = null,
    unreadIndicator: @Composable (ReservedUser, String) -> Unit = { _, _ -> },
    imageContent: @Composable (Campsite) -> Unit = {
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(145.dp)
                .background(accessibilityColor(Color(0xFFE5E9E5), MaterialTheme.colorScheme.surfaceVariant)),
            contentAlignment = Alignment.Center
        ) {
            Text("Campsite image")
        }
    },
    currentTime: Date = Date()
) {
    val reservations = if (selectedTab == 1) {
        activeReservations
    } else
    {
        pastReservations
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(accessibilityColor(Color.White, MaterialTheme.colorScheme.surface))
            .padding(top = 12.dp)
            .testTag("tripsScreen")
    ) {
        Text(
            text = "TRIPS",
            fontSize = 14.sp,
            modifier = Modifier
                .padding(horizontal = 16.dp)
                .testTag("tripsHeading")
        )

        Spacer(modifier = Modifier.height(16.dp))
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp)
                .heightIn(min = 52.dp).height(IntrinsicSize.Min)
        ) {
            listOf(
                "Lotteries",
                "Reservations",
                "Past Reservations"
            ).forEachIndexed { index, title ->

                val selected = selectedTab == index
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .background(
                            if (selected) {
                                accessibilityColor(Color.White, MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                accessibilityColor(Color(0xFFE1E1E1), MaterialTheme.colorScheme.surfaceVariant)
                            }
                        )
                        .selectable(
                            selected = selected,
                            role = Role.Tab,
                            onClick = { onSelectedTabChange(index) }
                        )
                        .testTag(
                            when (index) {
                                0 -> "lotteriesTab"
                                1 -> "reservationsTab"
                                else -> "pastReservationsTab"
                            }
                        )
                        .padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = title,
                        color = accessibilityColor(
                            Color.Black,
                            if (selected) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        ),
                        fontSize = 12.sp,
                        fontWeight = if (selected) {
                            FontWeight.SemiBold
                        } else {
                            FontWeight.Normal
                        }
                    )
                }
            }
        }

        HorizontalDivider(color = accessibilityColor(Color.DarkGray, MaterialTheme.colorScheme.outline))

        if (selectedTab == 0) {
            lotteriesContent()
        } else if (reservationsStateContent != null) {
            reservationsStateContent()
        } else if (reservations.isEmpty()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("reservationsEmptyState"),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = if (selectedTab == 1) {
                        "No active reservations."
                    } else {
                        "No past reservations."
                    },
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(
                    horizontal = 34.dp,
                    vertical = 42.dp
                ),
                verticalArrangement = Arrangement.spacedBy(20.dp)
            ) {
                items(
                    items = reservations,
                    key = { it.id }
                ) { reservation ->
                    val campsite = campsiteForId(reservation.campsiteId)
                    ReservationCard(
                        reservation = reservation,
                        campsite = campsite,
                        imageContent = imageContent,
                        currentTime = currentTime,
                        unreadIndicator = { unreadIndicator(reservation, campsite?.ownerID.orEmpty()) },
                        onViewDetails = {
                            onViewDetails(reservation)
                        }
                    )
                }
            }
        }
    }
}

/**
 * Displays a campsite reservation card using the team's Trips UI layout.
 * @param reservation Reservation associated with the card.
 * @param campsite Campsite details, or null if unavailable.
 * @param imageContent Composable used to display the campsite image.
 * @param onViewDetails Called when VIEW DETAILS is selected.
 * @param unreadIndicator Displays unread status above the reservation information.
 * @param currentTime Time used to derive the displayed reservation status.
 */
@Composable
private fun ReservationCard(
    reservation: ReservedUser,
    campsite: Campsite?,
    currentTime: Date,
    imageContent: @Composable (Campsite) -> Unit,
    unreadIndicator: @Composable () -> Unit,
    onViewDetails: () -> Unit
) {
    val dateFormat = remember(reservation.bookingTimeZone) {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).apply {
            reservation.bookingTimeZone?.let { timeZone = TimeZone.getTimeZone(it) }
        }
    }

    val startDate = reservation.bookedPeriodStart
        ?.let { dateFormat.format(it) } ?: "N/A"

    val endDate = reservation.bookedPeriodEnd
        ?.let { dateFormat.format(it) } ?: "N/A"

    // AI Citation [AI-56] (Bhav Saluja).
    // OpenAI, Codex, US 01.07.01, 2026-11-29. Shows owner rejection on reservation cards.
    // See the team AI Documentation Google Doc.
    val status = reservation.displayStatus(currentTime, campsite?.ownerID)

    Card(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("reservationCard_${reservation.id}"),
        shape = RoundedCornerShape(10.dp),
        border = BorderStroke(
            1.dp,
            accessibilityColor(Color(0xFFE5E5E5), MaterialTheme.colorScheme.outlineVariant)
        ),
        colors = CardDefaults.cardColors(
            containerColor = accessibilityColor(Color.White, MaterialTheme.colorScheme.surfaceContainerLow),
            contentColor = MaterialTheme.colorScheme.onSurface
        ),
        elevation = CardDefaults.cardElevation(
            defaultElevation = 2.dp
        )
    ) {
        Column {
            if (campsite != null) {
                imageContent(campsite)
            } else {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(145.dp)
                        .background(Color.LightGray),
                    contentAlignment = Alignment.Center
                ) {
                    Text("Campsite unavailable")
                }
            }

            Column(
                modifier = Modifier.padding(12.dp)
            ) {
                Text(
                    text = campsite?.name
                        ?.takeIf { it.isNotBlank() }
                        ?: "Campsite unavailable",
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = campsite?.location.orEmpty(),
                    fontSize = 12.sp,
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant),
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = "Dates: $startDate - $endDate",
                    fontSize = 12.sp,
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
                )

                Text(
                    text = "Status: $status",
                    fontSize = 12.sp,
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant),
                    modifier = Modifier.testTag(
                        "reservationStatus_${reservation.id}"
                    )
                )
                unreadIndicator()
            }

            HorizontalDivider(
                color = accessibilityColor(Color(0xFFE5E5E5), MaterialTheme.colorScheme.outlineVariant)
            )

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text(
                    text = "Max Occupancy: " +
                            (campsite?.maxOccupancy ?: "—"),
                    fontSize = 12.sp,
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
                )

                Text(
                    text = "Rating: " +
                            (campsite?.averageRating?.toString()
                                ?: "N/A"),
                    fontSize = 12.sp,
                    color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
                )
            }

            HorizontalDivider(
                color = accessibilityColor(Color(0xFFE5E5E5), MaterialTheme.colorScheme.outlineVariant)
            )

            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(12.dp),
                contentAlignment = Alignment.Center
            ) {
                Button(
                    onClick = onViewDetails,
                    modifier = Modifier
                        .fillMaxWidth(0.75f)
                        .heightIn(min = 54.dp)
                        .testTag(
                            "viewReservationDetails_${reservation.id}"
                        ),
                    shape = RoundedCornerShape(2.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN)
                    )
                ) {
                    Text(
                        text = "VIEW DETAILS",
                        color = Color.White
                    )
                }
            }
        }
    }
}
