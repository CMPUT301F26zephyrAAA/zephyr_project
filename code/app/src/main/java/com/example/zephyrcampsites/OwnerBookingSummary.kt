// Displays the selected campsite's reservation totals on the owner's details screen.
// AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue

@Composable
internal fun OwnerBookingSummary(campsiteId: String, model: ReservationsModel) {
    var summary by remember(campsiteId, model) { mutableStateOf("Loading booking summary…") }
    LaunchedEffect(campsiteId, model) {
        model.getOwnerReservations(
            campsiteId = campsiteId,
            onSuccess = { result ->
                val controller = ReservationsController(model)
                val active = controller.filterActiveOwnerReservations(result.reservations, result.serverMillis)
                val past = controller.filterPastOwnerReservations(result.reservations, result.serverMillis)
                val cancelled = controller.filterCancelledOwnerReservations(result.reservations)
                summary = "Active ${active.size} · Past ${past.size} · Cancelled ${cancelled.size}"
            },
            onError = { summary = "Unable to load booking summary." }
        )
    }
    Text(summary)
}
