// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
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
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import com.example.zephyrcampsites.ui.theme.accessibilityColor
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
 * @param receipt Export details for a newly saved reservation.
 * @param notificationsEnabled Whether the entrant opted into notifications.
 * @param onClose Returns the entrant to the booking entry point or inbox.
 */
@Composable
internal fun ReservationConfirmationDialog(
    confirmation: ReservationConfirmation,
    receipt: ReservationReceipt? = null,
    notificationsEnabled: Boolean = false,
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

    val nightlyPrice = confirmation.bookedNightlyPrice?.let {
        NumberFormat.getCurrencyInstance(Locale.CANADA).format(it)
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
                        if (nightlyPrice != null) {
                            Text("Booked Nightly Price: $nightlyPrice")
                        }
                        Text("Total price: $totalPrice")
                    }
                }
                if (notificationsEnabled) {
                    Text("Check your notifications for a copy of this confirmation.")
                }
                if (receipt != null && !confirmation.cancelled) {
                    ReservationCsvDownload(
                        receipt = receipt,
                        confirmationStyle = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Button(
                    onClick = onClose,
                    modifier = Modifier.fillMaxWidth(),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = accessibilityColor(RESERVATION_ACTION_GREEN, MaterialTheme.colorScheme.primary),
                        contentColor = MaterialTheme.colorScheme.onPrimary
                    )
                ) {
                    Text("Done")
                }
            }
        }
    }
}

internal val RESERVATION_ACTION_GREEN = Color(0xFF193C32)
private val SecondaryButtonGray = Color(0xFFD9D9D9)

@Composable
internal fun ReservationRulesDialog(
    campsite: Campsite,
    confirming: Boolean,
    error: String?,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit
) {
    val rules = campsite.rules.trim()
    val policies = campsite.rulesPolicies.map(String::trim).filter { it.isNotEmpty() && it != rules }
    val rulesAccent = accessibilityColor(RESERVATION_ACTION_GREEN, MaterialTheme.colorScheme.primary)
    val colors = MaterialTheme.colorScheme
    var accepted by remember(campsite.id, rules, policies) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!confirming) onDismiss() },
        containerColor = accessibilityColor(Color.White, colors.surfaceContainerHigh),
        titleContentColor = accessibilityColor(Color.Black, colors.onSurface),
        textContentColor = accessibilityColor(Color.Black, colors.onSurface),
        shape = RoundedCornerShape(8.dp),
        title = { Text("RULES AND POLICY", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (policies.isEmpty()) {
                    Text("Campsite Rules and Cancellation Policy:", color = rulesAccent)
                    Text(rules.ifBlank { "No rules or policies provided." })
                } else {
                    Text("Campsite Rules:", color = rulesAccent)
                    Text(rules.ifBlank { "No separate campsite rules provided." })
                    Text("Cancellation Policy:", color = rulesAccent)
                    Text(policies.joinToString("\n"))
                }

                Row(
                    modifier = Modifier.fillMaxWidth().toggleable(
                        value = accepted,
                        enabled = !confirming,
                        role = Role.Checkbox,
                        onValueChange = { accepted = it }
                    ).padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Checkbox(
                        checked = accepted,
                        onCheckedChange = null,
                        colors = CheckboxDefaults.colors(checkedColor = rulesAccent)
                    )
                    Text(
                        "I have read and agree to the campsite rules and policies.",
                        modifier = Modifier.padding(start = 8.dp)
                    )
                }
                error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            Button(
                onClick = { if (accepted && !confirming) onConfirm() },
                enabled = accepted && !confirming,
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = rulesAccent,
                    contentColor = colors.onPrimary
                )
            ) { Text(if (confirming) "CONFIRMING…" else "CONFIRM") }
        },
        dismissButton = {
            Button(
                onClick = onDismiss,
                enabled = !confirming,
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = accessibilityColor(SecondaryButtonGray, colors.surfaceVariant),
                    contentColor = accessibilityColor(Color.Black, colors.onSurfaceVariant)
                )
            ) { Text("CANCEL") }
        }
    )
}
