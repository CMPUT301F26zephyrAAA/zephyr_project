// Checks the real Android notifications posted after booking or cancelling a reservation.
package com.example.zephyrcampsites

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.compose.foundation.layout.Column
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Date
import java.util.UUID
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test

class ReservationConfirmationNotificationTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun successfulConfirmationPostsDetailsOnlyWhenTheEntrantIsOptedIn() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName, Manifest.permission.POST_NOTIFICATIONS
            )
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val receipt = ReservationReceipt(
            ReservedUser(
                id = "notification-test-reservation",
                bookedPeriodStart = Date(1785542400000L),
                bookedPeriodEnd = Date(1785628800000L),
                numberOfGuests = 2,
                totalPaid = 62.0
            ),
            Campsite("test-site").apply {
                name = "Pine Lake"
                location = "Alberta"
            }
        )
        manager.cancel(receipt.id, 0)
        val optedIn = mutableStateOf(false)
        try {
            compose.setContent {
                val notify = rememberReservationConfirmationNotifier("test-account", optedIn.value)
                Button(onClick = { notify(receipt) }) { Text("Confirm test reservation") }
            }

            compose.onNodeWithText("Confirm test reservation").performClick()
            compose.waitForIdle()
            assertNull(manager.activeNotifications.firstOrNull { it.tag == receipt.id })

            compose.runOnIdle { optedIn.value = true }
            compose.onNodeWithText("Confirm test reservation").performClick()
            compose.waitUntil(5_000) { manager.activeNotifications.any { it.tag == receipt.id } }
            val extras = manager.activeNotifications.first { it.tag == receipt.id }.notification.extras
            assertEquals("Reservation confirmed", extras.getCharSequence(Notification.EXTRA_TITLE).toString())
            assertEquals(receipt.notificationText(), extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString())
        } finally {
            manager.cancel(receipt.id, 0)
        }
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Checks cancellation delivery and opt-out.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    @Test
    fun cancellationPostsOnlyWhenOptedInAndKeepsTheBookingNotification() {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(
                context.packageName, Manifest.permission.POST_NOTIFICATIONS
            )
        }
        val manager = context.getSystemService(NotificationManager::class.java)
        val reservation = ReservedUser(
            id = "cancellation-${UUID.randomUUID()}",
            bookedPeriodStart = Date(1796284800000L),
            bookedPeriodEnd = Date(1796371200000L)
        )
        val campsite = Campsite("test-site").apply { name = "Pine Lake" }
        val bookingReceipt = ReservationReceipt(reservation, campsite)
        val receipt = requireNotNull(
            CancellationReceipt.from(reservation, campsite, Date(1795975200123L))
        )
        val cancellationTag = "cancellation:${receipt.reservationId}"
        val optedIn = mutableStateOf(false)

        manager.cancel(reservation.id, 0)
        manager.cancel(cancellationTag, 0)
        try {
            compose.setContent {
                val notifyBooking = rememberReservationConfirmationNotifier("test-account", true)
                val notifyCancellation = rememberCancellationConfirmationNotifier(
                    "test-account",
                    optedIn.value
                )
                Column {
                    Button(onClick = { notifyBooking(bookingReceipt) }) { Text("Book") }
                    Button(onClick = { notifyCancellation(receipt) }) { Text("Cancel stay") }
                }
            }

            compose.onNodeWithText("Cancel stay").performClick()
            compose.waitForIdle()
            assertNull(manager.activeNotifications.firstOrNull { it.tag == cancellationTag })

            compose.runOnIdle { optedIn.value = true }
            compose.onNodeWithText("Book").performClick()
            compose.onNodeWithText("Cancel stay").performClick()
            compose.waitUntil(5_000) {
                val activeTags = manager.activeNotifications.map { it.tag }
                cancellationTag in activeTags && reservation.id in activeTags
            }
            val entries = manager.activeNotifications.associateBy { it.tag }
            val extras = entries.getValue(cancellationTag).notification.extras
            assertEquals(
                "Cancellation confirmed",
                extras.getCharSequence(Notification.EXTRA_TITLE).toString()
            )
            assertEquals(
                receipt.notificationText(),
                extras.getCharSequence(Notification.EXTRA_BIG_TEXT).toString()
            )
            assertEquals(
                "Reservation confirmed",
                entries.getValue(reservation.id).notification.extras
                    .getCharSequence(Notification.EXTRA_TITLE).toString()
            )
            manager.cancel(cancellationTag, 0)
            compose.waitUntil(5_000) { manager.activeNotifications.none { it.tag == cancellationTag } }
            compose.onNodeWithText("Cancel stay").performClick()
            compose.waitForIdle()
            assertNull(manager.activeNotifications.firstOrNull { it.tag == cancellationTag })
        } finally {
            manager.cancel(reservation.id, 0)
            manager.cancel(cancellationTag, 0)
        }
    }
}

