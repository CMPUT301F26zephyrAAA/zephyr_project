// Observes an owner's authorized lottery waitlist from Firestore.
package com.example.zephyrcampsites

import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.firestore
import com.google.firebase.functions.FirebaseFunctions

/**
 * Reads live waitlist registrations for a selected lottery.
 *
 * Firestore rules verify that the signed-in account owns the selected lottery
 * before the listener may read entrant display names or lottery results.
 *
 * @param firestore Database that stores lottery registrations.
 */
internal class LotteryWaitlistModel(
    private val firestore: FirebaseFirestore = Firebase.firestore,
    private val functions: FirebaseFunctions = FirebaseFunctions.getInstance()
) {
    private val lotteries = firestore.collection("lottery")

    /**
     * Observes all registrations for a lottery in joining order.
     *
     * @param lotteryId Lottery to observe.
     * @param onSuccess Receives the current live waitlist snapshot.
     * @param onError Receives validation, authorization, or listener failures.
     * @return The active listener, or null when the lottery ID is invalid.
     */
    fun observeWaitlist(
        lotteryId: String,
        onSuccess: (List<WaitingUser>) -> Unit,
        onError: (String) -> Unit
    ): ListenerRegistration? {
        if (lotteryId.isBlank()) {
            onError("Lottery ID is missing.")
            return null
        }

        var requestVersion = 0
        return lotteries
            .document(lotteryId)
            .addSnapshotListener { _, exception ->
                if (exception != null) {
                    onError(exception.message ?: "Unable to load the waitlist.")
                    return@addSnapshotListener
                }

                // The public lottery document changes when entrants join, leave, or receive
                // results. The callable then rechecks ownership before returning names.
                val version = ++requestVersion
                functions.getHttpsCallable("getOwnerLotteryWaitlist")
                    .call(mapOf("lotteryId" to lotteryId))
                    .addOnSuccessListener { result ->
                        if (version == requestVersion) {
                            onSuccess(readRegistrations(result.data))
                        }
                    }
                    .addOnFailureListener { error ->
                        if (version == requestVersion) {
                            onError(error.message ?: "Unable to load the waitlist.")
                        }
                    }
            }
    }

    private fun readRegistrations(data: Any?): List<WaitingUser> = (data as? List<*>)
        .orEmpty()
        .mapNotNull { row ->
            val values = row as? Map<*, *> ?: return@mapNotNull null
            val id = values["id"] as? String ?: return@mapNotNull null
            val joinedAt = values["joinedAt"] as? Number ?: return@mapNotNull null
            WaitingUser(id).apply {
                name = values["name"] as? String ?: ""
                lotteryId = values["lotteryId"] as? String ?: ""
                accountId = values["accountId"] as? String ?: ""
                this.joinedAt = joinedAt.toLong()
                drawStatus = values["drawStatus"] as? String ?: "WAITING"
                backupPosition = (values["backupPosition"] as? Number)?.toInt() ?: 0
            }
        }
}
