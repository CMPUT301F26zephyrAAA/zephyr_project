// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Saves a reservation receipt using Android's document picker.
package com.example.zephyrcampsites

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import java.io.IOException
import java.io.OutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun ReservationCsvDownload(
    receipt: ReservationReceipt,
    openOutput: ((Uri) -> OutputStream?)? = null,
    confirmationStyle: Boolean = false,
    modifier: Modifier = Modifier
) {
    ReservationCsvDownload(
        filename = receipt.filename,
        csv = receipt::csv,
        openOutput = openOutput,
        confirmationStyle = confirmationStyle,
        modifier = modifier
    )
}

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Reuses the document picker for cancellation receipts.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Saves a receipt as a CSV at the location chosen in Android's document picker. */
@Composable
internal fun ReservationCsvDownload(
    filename: String,
    csv: () -> String,
    openOutput: ((Uri) -> OutputStream?)? = null,
    confirmationStyle: Boolean = false,
    modifier: Modifier = Modifier,
    buttonText: String = if (confirmationStyle) "DOWNLOAD CSV" else "Download CSV"
) {
    val resolver = LocalContext.current.contentResolver
    val scope = rememberCoroutineScope()
    var pendingCsv by rememberSaveable(filename) { mutableStateOf<String?>(null) }
    var message by rememberSaveable(filename) { mutableStateOf<String?>(null) }
    var failed by rememberSaveable(filename) { mutableStateOf(false) }
    val failureMessage = "Could not save the reservation CSV. Try again."
    val createDocument = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("text/csv")
    ) { uri ->
        val csv = pendingCsv
        if (uri == null || csv == null) {
            pendingCsv = null
        } else {
            scope.launch {
                try {
                    withContext(Dispatchers.IO) {
                        writeReservationCsv(csv) {
                            if (openOutput == null) {
                                resolver.openOutputStream(uri, "wt")
                            } else {
                                openOutput(uri)
                            }
                        }
                    }
                    message = "Reservation CSV saved."
                } catch (exception: CancellationException) {
                    throw exception
                } catch (_: IOException) {
                    failed = true
                    message = failureMessage
                } catch (_: RuntimeException) {
                    failed = true
                    message = failureMessage
                } finally {
                    pendingCsv = null
                }
            }
        }
    }

    OutlinedButton(
        enabled = pendingCsv == null,
        onClick = {
            failed = false
            message = null
            pendingCsv = csv()
            try {
                createDocument.launch(filename)
            } catch (_: RuntimeException) {
                pendingCsv = null
                failed = true
                message = failureMessage
            }
        },
        colors = if (confirmationStyle) {
            ButtonDefaults.outlinedButtonColors(
                containerColor = whiteLabelActionColor(RESERVATION_ACTION_GREEN),
                contentColor = Color.White
            )
        } else {
            ButtonDefaults.outlinedButtonColors()
        },
        shape = if (confirmationStyle) RoundedCornerShape(5.dp) else ButtonDefaults.outlinedShape,
        modifier = modifier.testTag("downloadReservationCsv")
    ) {
        Text(buttonText)
    }
    message?.let {
        val color = when {
            failed -> MaterialTheme.colorScheme.error
            confirmationStyle -> accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurface)
            else -> MaterialTheme.colorScheme.onSurface
        }
        Text(it, color = color)
    }
}

