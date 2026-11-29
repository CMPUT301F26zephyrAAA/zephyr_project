// Checks the real Android notification posted by the booking confirmation callback.
package com.example.zephyrcampsites

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.os.Build
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.test.platform.app.InstrumentationRegistry
import java.util.Date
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
}

