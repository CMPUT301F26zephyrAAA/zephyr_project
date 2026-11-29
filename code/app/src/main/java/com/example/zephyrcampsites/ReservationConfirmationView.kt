// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Displays the booking rules and the receipt shown after Firebase confirms a stay.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import java.text.NumberFormat
import java.util.Locale

internal val ReservationActionGreen = Color(0xFF193C32)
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
    var accepted by remember(campsite.id, rules, policies) { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!confirming) onDismiss() },
        containerColor = Color.White,
        titleContentColor = Color.Black,
        textContentColor = Color.Black,
        shape = RoundedCornerShape(8.dp),
        title = { Text("RULES AND POLICY", fontWeight = FontWeight.Bold) },
        text = {
            Column(
                Modifier.heightIn(max = 320.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (policies.isEmpty()) {
                    Text("Campsite Rules and Cancellation Policy:", color = ReservationActionGreen)
                    Text(rules.ifBlank { "No rules or policies provided." })
                } else {
                    Text("Campsite Rules:", color = ReservationActionGreen)
                    Text(rules.ifBlank { "No separate campsite rules provided." })
                    Text("Cancellation Policy:", color = ReservationActionGreen)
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
                        colors = CheckboxDefaults.colors(checkedColor = ReservationActionGreen)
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
                colors = ButtonDefaults.buttonColors(containerColor = ReservationActionGreen)
            ) { Text(if (confirming) "CONFIRMING…" else "CONFIRM") }
        },
        dismissButton = {
            Button(
                onClick = onDismiss,
                enabled = !confirming,
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SecondaryButtonGray,
                    contentColor = Color.Black
                )
            ) { Text("CANCEL") }
        }
    )
}

@Composable
internal fun ReservationConfirmedDialog(
    receipt: ReservationReceipt,
    notificationsEnabled: Boolean,
    onDone: () -> Unit
) {
    val currency = NumberFormat.getCurrencyInstance(Locale.CANADA)
    val nightlyPrice = receipt.bookedNightlyPrice?.let(currency::format)
    val cost = receipt.reservationCost?.let(currency::format)
    Dialog(
        onDismissRequest = onDone,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().background(Color.White).padding(16.dp)
        ) {
            Column(
                modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Text(
                    "RESERVATION CONFIRMED",
                    color = Color.Black,
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold
                )
                Text("Good day!", color = Color.Black)
                Text(
                    "Your reservation at ${receipt.campsiteName} has been confirmed " +
                        "for ${receipt.confirmationCheckIn} to ${receipt.confirmationCheckout}.",
                    color = Color.Black
                )
                Text(
                    "Number of Guests: ${receipt.guestCount ?: "N/A"}\n" +
                        "Booked Nightly Price: ${nightlyPrice ?: "Unavailable"}\n" +
                        "Reservation Cost: ${cost ?: "Unavailable"}",
                    color = Color.Black
                )
                if (notificationsEnabled) {
                    Text("Check your notifications for a copy of this confirmation.", color = Color.Black)
                }
                Text("Kind Regards,\nCampsite Owner", color = Color.Black)
            }
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(Modifier.weight(1f)) {
                    ReservationCsvDownload(
                        receipt = receipt,
                        confirmationStyle = true,
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                Button(
                    onClick = onDone,
                    modifier = Modifier.weight(1f),
                    shape = RoundedCornerShape(5.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = ReservationActionGreen)
                ) { Text("DONE") }
            }
            Button(
                onClick = onDone,
                modifier = Modifier.align(Alignment.End),
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = SecondaryButtonGray,
                    contentColor = Color.Black
                )
            ) { Text("BACK") }
        }
    }
}

