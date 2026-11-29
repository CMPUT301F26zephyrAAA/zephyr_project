// Shows the saved booking details after confirmation and from the entrant inbox.
// AI Citation [AI-54]
// OpenAI, Codex, US 01.05.01, 2026-11-28. See Bhav's entry in the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.unit.dp
import java.math.BigDecimal
import java.text.DateFormat
import java.text.NumberFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/**
 * Shows the committed reservation with Back and Done returning to the source screen.
 *
 * @param confirmation Details saved by the booking transaction.
 * @param onClose Returns the entrant to the booking entry point or inbox.
 */
@Composable
internal fun ReservationConfirmationDialog(
    confirmation: ReservationConfirmation,
    onClose: () -> Unit
) {
    val dateFormat = remember(confirmation.bookingTimeZone) {
        DateFormat.getDateInstance(DateFormat.MEDIUM).apply {
            confirmation.bookingTimeZone?.let { timeZone = TimeZone.getTimeZone(it) }
        }
    }
    val totalPrice = remember(confirmation.totalPriceCents) {
        confirmation.totalPriceCents?.let { cents ->
            NumberFormat.getCurrencyInstance(Locale.CANADA).format(BigDecimal.valueOf(cents, 2))
        } ?: "Unavailable"
    }

    Dialog(
        onDismissRequest = onClose,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(modifier = Modifier.fillMaxSize().testTag("ReservationConfirmation")) {
            Column(
                modifier = Modifier
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                TextButton(onClick = onClose) { Text("Back") }
                val title = if (confirmation.cancelled) {
                    "Reservation cancelled"
                } else {
                    "Reservation confirmed"
                }
                Text(title, style = MaterialTheme.typography.headlineSmall)
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(confirmation.campsiteName, style = MaterialTheme.typography.titleLarge)
                        Text("Check-in: ${dateFormat.format(Date(confirmation.startMillis))}")
                        Text("Check-out: ${dateFormat.format(Date(confirmation.endMillis))}")
                        Text("Guests: ${confirmation.numberOfGuests ?: "Not recorded"}")
                        Text("Total price: $totalPrice")
                    }
                }
                Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                    Text("Done")
                }
            }
        }
    }
}
