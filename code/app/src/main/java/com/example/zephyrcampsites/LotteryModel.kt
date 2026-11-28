// Hiral - [AI-09] OpenAI ChatGPT Implement lottery list edits
// Persists lottery settings and observes lottery records in Firestore.
package com.example.zephyrcampsites

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.mutableStateListOf
import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions
import java.util.UUID

// AI Citation [AI-42]
// Anthropic, Claude Code assisted with making Firestore and Functions
// injectable for emulator tests and stopping the listener.
// AI usage and citation documented in the team AI Documentation.
/**
 * Manages campsite lotteries and connects them to Firebase.
 *
 * @param firestore Database used for lotteries. Tests pass a local emulator instance.
 * @param functions Cloud Functions used to save lotteries. Tests pass a local emulator instance.
 * @property lotteries Local copy of the lottery collection, updated by a snapshot listener.
 */
class LotteryModel(
    private val firestore: FirebaseFirestore = Firebase.firestore,
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) : ObservableModel<LotteryModel>() {

    val lotteries = mutableStateListOf<Lottery>()

    var isLoading by mutableStateOf(true)
        private set
    var loadFailed by mutableStateOf(false)
        private set

    private val connector = FirebaseConnector("lottery", firestore)
    private var lotteryListener: ListenerRegistration? = null

    /**
     * Creates a lottery for a campsite.
     */
    fun createLottery(
        lotteryName: String,
        campsiteIds: List<String>,
        registrationStart: Long,
        registrationEnd: Long,
        bookingStart: Long,
        bookingEnd: Long,
        numberOfWinners: Int = 1,
        waitlistCapacity: Int?,
        onSuccess: (String) -> Unit,
        onFailure: (Exception) -> Unit
    ): String {
        require(campsiteIds.isNotEmpty()) { "Select at least one campsite." }

        // validate the lottery name
        require(lotteryName.isNotBlank()) {
            "Enter a lottery name."
        }

        // Registration must start in the future.
        LotteryValidator().validateFutureRegistrationStart(
            registrationStart,
            System.currentTimeMillis()
        )

        LotteryValidator().validateRegistrationPeriod(
            registrationStart,
            registrationEnd
        )

        LotteryValidator().validateBookingPeriod(
            bookingStart,
            bookingEnd
        )

        // Booking must start after registration ends.
        require(bookingStart > registrationEnd) {
            "Booking must start after registration ends."
        }

        require(numberOfWinners > 0) {
            "Number of winners must be positive."
        }
        require(waitlistCapacity == null || waitlistCapacity > 0) {
            "Waitlist capacity must be positive."
        }

        // Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
        val lotteryId = UUID.randomUUID().toString()
        functions.getHttpsCallable("saveLotterySettings")
            .call(
                mapOf(
                    "create" to true,
                    "lotteryId" to lotteryId,
                    "campsiteIds" to campsiteIds,
                    "lotteryName" to lotteryName,
                    "registrationStart" to registrationStart,
                    "registrationEnd" to registrationEnd,
                    "bookingStart" to bookingStart,
                    "bookingEnd" to bookingEnd,
                    "numberOfWinners" to numberOfWinners,
                    "waitlistCapacity" to waitlistCapacity
                )
            )
            .addOnSuccessListener { onSuccess(lotteryId) }
            .addOnFailureListener { onFailure(it) }
        return lotteryId
    }


    // AI citation. OpenAI Codex, US 02.04.06 lottery edit form, navigation and Firebase write, 2026-11-27 (Edmonton).
    /** Saves listing settings after checking the current owner and registration cutoff. */
    fun updateLottery(
        lotteryId: String,
        campsiteIds: List<String>,
        lotteryName: String,
        registrationStart: Long,
        registrationEnd: Long,
        bookingStart: Long,
        bookingEnd: Long,
        numberOfWinners: Int,
        waitlistCapacity: Int?,
        onSuccess: () -> Unit,
        onFailure: (Exception) -> Unit
    ) {
        require(campsiteIds.isNotEmpty()) { "Select at least one campsite." }
        functions.getHttpsCallable("saveLotterySettings")
            .call(
                mapOf(
                    "lotteryId" to lotteryId,
                    "campsiteIds" to campsiteIds,
                    "lotteryName" to lotteryName,
                    "registrationStart" to registrationStart,
                    "registrationEnd" to registrationEnd,
                    "bookingStart" to bookingStart,
                    "bookingEnd" to bookingEnd,
                    "numberOfWinners" to numberOfWinners,
                    "waitlistCapacity" to waitlistCapacity
                )
            )
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { onFailure(it) }
    }

    /**
     * Stops the lottery snapshot listener.
     */
    fun stopListening() {
        lotteryListener?.remove()
        lotteryListener = null
    }

    init {
        lotteryListener = connector.initializeListener(
            localList = lotteries,
            type = Lottery::class.java,
            waitForServerWhenEmpty = true,
            onError = { error ->
                loadFailed = true
                isLoading = false
                android.util.Log.e(
                    "LotteryModel",
                    "Failed to load lotteries",
                    error
                )
            },
            onSuccess = {
                loadFailed = false
                isLoading = false
                android.util.Log.d(
                    "LotteryModel",
                    "Lotteries loaded successfully"
                )
            }
        )
    }
}
