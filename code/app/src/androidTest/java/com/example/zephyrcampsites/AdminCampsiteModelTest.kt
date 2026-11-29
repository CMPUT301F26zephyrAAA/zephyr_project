package com.example.zephyrcampsites

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.firebase.firestore.Source
import org.junit.After
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies the controller blocks non-admin campsite removal using local fixtures. */
@RunWith(AndroidJUnit4::class)
class AdminCampsiteModelTest : AdminEmulatorTest() {
    private lateinit var model: CampsiteModel
    private val campsiteId = "site-$suffix"

    @After
    fun stopListener() {
        if (this::model.isInitialized) {
            model.stopListening()
        }
    }

    @Test
    fun entrantAndOwnerCannotRequestRemoval() {
        put("campsite/$campsiteId", mapOf("id" to campsiteId))
        model = CampsiteModel(firestore)
        for (role in listOf("entrant", "owner")) {
            val result = TaskCompletionSource<Boolean>()
            CampsiteController(model)
                .removeCampsite(
                    Account("account-$suffix", userType = listOf(role)),
                    Campsite(campsiteId),
                    onSuccess = { result.setResult(true) },
                    onFailure = { result.setResult(false) },
                )
            assertFalse(await(result.task))
        }
        assertTrue(await(firestore.document("campsite/$campsiteId").get(Source.SERVER)).exists())
    }
}
