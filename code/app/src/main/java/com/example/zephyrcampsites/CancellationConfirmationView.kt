// Displays the confirmed cancellation and its download action in My Trips.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Implements the entrant's cancellation confirmation page.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Shows the saved cancellation details with actions from the entrant storyboard. */
@Composable
internal fun CancellationConfirmationView(
    receipt: CancellationReceipt,
    onDone: () -> Unit,
    onBack: () -> Unit
) {
    Column(
        modifier = Modifier.fillMaxSize().background(accessibilityColor(Color.White, MaterialTheme.colorScheme.surface)).padding(16.dp)
    ) {
        Column(
            modifier = Modifier.weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            Text(
                "CANCELLATION CONFIRMED",
                color = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurface),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            Text(
                "Your reservation at ${receipt.campsiteName} from ${receipt.checkIn} " +
                    "to ${receipt.checkout} has been cancelled.",
                color = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurface)
            )
            Text("Cancelled on ${receipt.displayCancellationTime()}", color = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurface))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(Modifier.weight(1f)) {
                ReservationCsvDownload(
                    filename = receipt.filename,
                    csv = receipt::csv,
                    confirmationStyle = true,
                    modifier = Modifier.fillMaxWidth()
                )
            }
            Button(
                onClick = onDone,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN),
                    contentColor = Color.White
                )
            ) { Text("DONE") }
        }
        Button(
            onClick = onBack,
            modifier = Modifier.align(Alignment.End),
            shape = RoundedCornerShape(5.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = accessibilityColor(Color(0xFFD9D9D9), MaterialTheme.colorScheme.surfaceVariant),
                contentColor = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurfaceVariant)
            )
        ) { Text("BACK") }
    }
}
