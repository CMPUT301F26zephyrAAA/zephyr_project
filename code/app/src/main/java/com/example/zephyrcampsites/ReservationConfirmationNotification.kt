// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Posts confirmed reservation details on the device that made the booking.
package com.example.zephyrcampsites

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

private const val RESERVATION_CHANNEL = "reservation_confirmations"

/** Returns the notification text only when the entrant opted in. */
internal fun reservationConfirmationMessage(
    notificationsEnabled: Boolean,
    receipt: ReservationReceipt
): String? = if (notificationsEnabled) receipt.notificationText() else null

/** Posts immediately or requests Android's permission before posting. */
@Composable
internal fun rememberReservationConfirmationNotifier(
    accountId: String,
    notificationsEnabled: Boolean
): (ReservationReceipt) -> Unit {
    val context = LocalContext.current
    var pendingId by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    var pendingText by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val id = pendingId
        val message = pendingText
        pendingId = null
        pendingText = null
        if (granted && notificationsEnabled && id != null && message != null) {
            postReservationNotification(context, id, message)
        }
    }

    return notify@{ receipt ->
        val message = reservationConfirmationMessage(notificationsEnabled, receipt)
            ?: return@notify
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingId = receipt.id
            pendingText = message
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            postReservationNotification(context, receipt.id, message)
        }
    }
}

private fun postReservationNotification(context: Context, id: String, message: String) {
    val notifications = NotificationManagerCompat.from(context)
    if (!notifications.areNotificationsEnabled()) {
        return
    }
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
        context.getSystemService(NotificationManager::class.java).createNotificationChannel(
            NotificationChannel(
                RESERVATION_CHANNEL,
                "Reservation confirmations",
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    val notification = NotificationCompat.Builder(context, RESERVATION_CHANNEL)
        .setSmallIcon(android.R.drawable.ic_dialog_info)
        .setContentTitle("Reservation confirmed")
        .setContentText(message.lineSequence().first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true)
        .build()
    try {
        notifications.notify(id, 0, notification)
    } catch (_: SecurityException) {
        // The OS permission can be revoked between checking and posting.
    }
}

