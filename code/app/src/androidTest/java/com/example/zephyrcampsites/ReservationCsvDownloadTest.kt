// Exercises reservation CSV actions through Compose and a fake document picker.
package com.example.zephyrcampsites

import android.app.Activity
import android.content.Intent
import android.net.Uri
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.*
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.core.app.ActivityOptionsCompat
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.io.OutputStream
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class ReservationCsvDownloadTest {
    @get:Rule
    val compose = createComposeRule()

    private val booking = ReservedUser(
        id = "stay-42",
        campsiteId = "12",
        bookedPeriodStart = Date(1785542400000L),
        bookedPeriodEnd = Date(1785628800000L),
        numberOfGuests = 2,
        totalPaid = 55.0
    )
    private val campsite = Campsite("12").apply {
        name = "Pine Lake"
        location = "Alberta"
    }

    @Test
    fun cancelledReservationStatusUsesThePaletteAndRestoresItsOriginalColor() {
        val cancelled = booking.copy(cancelled = true)
        compose.assertRenderedAccessibilityColors(
            component = compose.onNodeWithTag("reservationStatus_${booking.id}"),
            defaultColors = { listOf(Color.Gray) },
            accessibleColors = { listOf(it.onSurfaceVariant) }
        ) {
            ReservationsView(
                activeReservations = emptyList(),
                pastReservations = listOf(cancelled),
                selectedTab = 2,
                campsiteForId = { campsite },
                onViewDetails = {},
                lotteriesContent = {}
            )
        }
        compose.onNodeWithTag("reservationStatus_${booking.id}").assertTextEquals("Status: Cancelled")
    }

    @Test
    fun confirmedPastReservationDetailsShowTheDownloadAction() {
        showDetails(booking)
        compose.onNodeWithTag("downloadReservationCsv").performScrollTo().assertIsDisplayed()
    }

    @Test
    fun cancelledReservationDetailsHideTheDownloadAction() {
        showDetails(booking.copy(cancelled = true))
        compose.onNodeWithTag("downloadReservationCsv").assertDoesNotExist()
    }

    @Test
    fun downloadSuggestsCsvFilenameAndWritesReceiptToTheChosenDestination() {
        val output = ByteArrayOutputStream()
        val picker = showDownload { output }
        compose.onNodeWithTag("downloadReservationCsv").performClick().assertIsNotEnabled()
        compose.runOnIdle {
            assertEquals("reservation-stay-42.csv", picker.filename)
            picker.finish()
        }
        awaitText("Reservation CSV saved.")
        assertEquals(ReservationReceipt(booking, campsite).csv(), output.toString("UTF-8"))
        compose.onNodeWithTag("downloadReservationCsv").assertIsEnabled()
    }

    // AI Citation [AI-57]
    // OpenAI, Codex, US 01.07.02, 2026-11-29. Checks the receipt screen and its CSV action.
    // See Bhav's entry in the team's AI Documentation Google Doc.
    @Test
    fun cancellationConfirmationOffersTheCancellationCsvAndReturnsWithDone() {
        val receipt = requireNotNull(
            CancellationReceipt.from(booking, campsite, Date(1785456000000L))
        )
        val picker = DocumentPicker()
        var done = false
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                CancellationConfirmationView(receipt, onDone = { done = true }, onBack = {})
            }
        }

        compose.onNodeWithText("CANCELLATION CONFIRMED").assertIsDisplayed()
        compose.onNodeWithText("Cancelled on ${receipt.displayCancellationTime()}")
            .assertIsDisplayed()
        compose.onNodeWithTag("downloadReservationCsv").performClick()
        compose.runOnIdle {
            assertEquals("cancellation-stay-42.csv", picker.filename)
            picker.finish(cancelled = true)
        }
        compose.onNodeWithText("DONE").performClick()
        compose.runOnIdle { assertEquals(true, done) }
    }

    @Test
    fun saveFailureShowsAnErrorAndAllowsRetry() {
        var calls = 0
        val picker = showDownload {
            if (calls++ == 0) {
                throw IOException("Provider cannot save the document")
            }
            ByteArrayOutputStream()
        }
        compose.onNodeWithTag("downloadReservationCsv").performClick()
        compose.runOnIdle { picker.finish() }
        awaitText("Could not save the reservation CSV. Try again.")
        compose.onNodeWithTag("downloadReservationCsv").assertIsEnabled().performClick()
        compose.runOnIdle { picker.finish() }
        awaitText("Reservation CSV saved.")
        compose.onNodeWithText("Could not save the reservation CSV. Try again.").assertDoesNotExist()
    }

    @Test
    fun cancellingThePickerDoesNotWriteOrShowAnError() {
        val picker = showDownload { error("No document was selected") }
        compose.onNodeWithTag("downloadReservationCsv").performClick()
        compose.runOnIdle { picker.finish(cancelled = true) }
        compose.onNodeWithTag("downloadReservationCsv").assertIsEnabled()
        compose.onNodeWithText("Could not save the reservation CSV. Try again.").assertDoesNotExist()
        compose.onNodeWithText("Reservation CSV saved.").assertDoesNotExist()
    }

    private fun showDetails(reservation: ReservedUser) {
        compose.setContent {
            ReservationDetailsView(
                reservation = reservation,
                campsite = campsite,
                isPast = true,
                imageContent = {},
                onViewMap = {},
                onMessageOwner = {},
                onCancelReservation = {},
                onRateCampsite = {},
                onBack = {}
            )
        }
    }

    private fun showDownload(openOutput: (Uri) -> OutputStream?): DocumentPicker {
        val picker = DocumentPicker()
        compose.setContent {
            CompositionLocalProvider(LocalActivityResultRegistryOwner provides picker) {
                ReservationCsvDownload(ReservationReceipt(booking, campsite), openOutput)
            }
        }
        return picker
    }

    private fun awaitText(message: String) {
        compose.waitUntil(5_000) {
            compose.onAllNodesWithText(message).fetchSemanticsNodes().isNotEmpty()
        }
        compose.onNodeWithText(message).assertIsDisplayed()
    }

    private class DocumentPicker : ActivityResultRegistryOwner {
        private var requestCode = 0
        var filename: String? = null
            private set

        override val activityResultRegistry = object : ActivityResultRegistry() {
            override fun <I, O> onLaunch(
                requestCode: Int,
                contract: ActivityResultContract<I, O>,
                input: I,
                options: ActivityOptionsCompat?
            ) {
                this@DocumentPicker.requestCode = requestCode
                filename = input as String
            }
        }

        fun finish(cancelled: Boolean = false) {
            val result = if (cancelled) Activity.RESULT_CANCELED else Activity.RESULT_OK
            val intent = Intent().setData(Uri.parse("content://test/reservation.csv"))
            activityResultRegistry.dispatchResult(requestCode, result, intent)
        }
    }
}

