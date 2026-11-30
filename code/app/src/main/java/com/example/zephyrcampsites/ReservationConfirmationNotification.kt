// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Posts booking and cancellation confirmations on the device that made the change.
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
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat

private const val RESERVATION_CHANNEL = "reservation_confirmations"
private const val CANCELLATION_NOTIFICATION_PREFERENCES = "cancellation_notification_attempts"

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
    val enabled by rememberUpdatedState(notificationsEnabled)
    val notify = rememberReservationNotifier(accountId, notificationsEnabled, "Reservation confirmed")
    return { receipt ->
        reservationConfirmationMessage(enabled, receipt)?.let { message ->
            notify(receipt.id, message)
        }
    }
}

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Posts a separate cancellation notification.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Creates the notifier for a server-confirmed entrant cancellation. */
@Composable
internal fun rememberCancellationConfirmationNotifier(
    accountId: String,
    notificationsEnabled: Boolean
): (CancellationReceipt) -> Unit {
    val context = LocalContext.current.applicationContext
    val enabled by rememberUpdatedState(notificationsEnabled)
    val notify = rememberReservationNotifier(accountId, notificationsEnabled, "Cancellation confirmed")
    return notifyCancellation@{ receipt ->
        if (!enabled) {
            return@notifyCancellation
        }
        val preferences = context.getSharedPreferences(
            CANCELLATION_NOTIFICATION_PREFERENCES, Context.MODE_PRIVATE
        )
        val key = "$accountId/${receipt.reservationId}"
        // Record the attempt before requesting permission or posting so a retry
        // cannot post again after the original notification has been dismissed.
        val claimed = synchronized(preferences) {
            !preferences.getBoolean(key, false) && preferences.edit().putBoolean(key, true).commit()
        }
        if (claimed) {
            notify("cancellation:${receipt.reservationId}", receipt.notificationText())
        }
    }
}

// AI Citation [AI-57]
// OpenAI, Codex, US 01.07.02, 2026-11-29. Shares permission and delivery handling with cancellation.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Posts a reservation notification when the account and Android both allow delivery. */
@Composable
private fun rememberReservationNotifier(
    accountId: String,
    notificationsEnabled: Boolean,
    title: String
): (String, String) -> Unit {
    val context = LocalContext.current
    val enabled by rememberUpdatedState(notificationsEnabled)
    var pendingId by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    var pendingText by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    val permission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val id = pendingId
        val message = pendingText
        pendingId = null
        pendingText = null
        if (granted && enabled && id != null && message != null) {
            postReservationNotification(context, id, title, message)
        }
    }

    return notify@{ id, message ->
        if (!enabled) {
            return@notify
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            pendingId = id
            pendingText = message
            permission.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            postReservationNotification(context, id, title, message)
        }
    }
}

private fun postReservationNotification(context: Context, id: String, title: String, message: String) {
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
        .setContentTitle(title)
        .setContentText(message.lineSequence().first())
        .setStyle(NotificationCompat.BigTextStyle().bigText(message))
        .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
        .setOnlyAlertOnce(true)
        .build()
    try {
        notifications.notify(id, 0, notification)
    } catch (_: SecurityException) { // Permission can be revoked after the initial check.
    }
}

