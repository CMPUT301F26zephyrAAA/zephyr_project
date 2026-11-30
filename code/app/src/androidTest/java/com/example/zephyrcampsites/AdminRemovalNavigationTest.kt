// Exercises administrator sign-in, selection, confirmation and deletion against the emulators.
// AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.compose.ui.test.hasScrollToIndexAction
import androidx.test.espresso.Espresso.pressBack
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import java.util.concurrent.TimeUnit
import kotlin.random.Random
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class AdminRemovalNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 30, TimeUnit.SECONDS)

    @Test
    fun adminCanCancelThenConfirmRemovalFromCampsiteDetails() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationEmulator") == "true")
        val project = checkNotNull(FirebaseApp.getInstance().options.projectId)
        require(project == "demo-zephyr-notifications")
        val auth = FirebaseAuth.getInstance().apply { useEmulator("127.0.0.1", 9099) }
        val db = FirebaseFirestore.getInstance().apply { useEmulator("127.0.0.1", 8082) }
        FirebaseFunctions.getInstance().useEmulator("127.0.0.1", 5001)
        FirebaseStorage.getInstance().useEmulator("127.0.0.1", 9199)
        auth.signOut()
        val user = checkNotNull(await(auth.signInAnonymously()).user)
        val accountId = "auth_${user.uid}"
        await(db.document("accounts/$accountId").set(mapOf(
            "id" to accountId, "userType" to listOf("entrant", "owner"), "notificationsEnabled" to true
        )))
        await(db.document("accounts/$accountId").update("name", "Storyboard admin"))
        val siteId = Random.nextInt(1_000_000_000, Int.MAX_VALUE).toString()
        val site = db.document("campsite/$siteId")
        await(site.set(Campsite(siteId).apply {
            name = "Removal $siteId"
            ownerID = accountId
            val bitmap = android.graphics.Bitmap.createBitmap(24, 24, android.graphics.Bitmap.Config.ARGB_8888)
            bitmap.eraseColor(android.graphics.Color.GREEN)
            val bytes = java.io.ByteArrayOutputStream()
            check(bitmap.compress(android.graphics.Bitmap.CompressFormat.JPEG, 85, bytes))
            bitmap.recycle()
            compressedImages = listOf(android.util.Base64.encodeToString(bytes.toByteArray(), android.util.Base64.NO_WRAP))
        }))
        grantLocalAdminClaim(user, project)
        await(user.getIdToken(true))
        ActivityScenario.launch(MainActivity::class.java).use {
            val admin = hasText("Admin") and isEnabled()
            compose.waitUntil(30_000) { compose.onAllNodes(admin).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(admin).performClick()
            // AI Citation [AI-23-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
            compose.onNodeWithText("Browse Profiles").performScrollTo().performClick()
            compose.onNodeWithText("Owners").performClick()
            val profile = hasTestTag("ProfileItem_$accountId")
            val profileList = compose.onNode(hasScrollToIndexAction())
            compose.waitUntil(30_000) { compose.onAllNodes(hasText("Loading...")).fetchSemanticsNodes().isEmpty() }
            profileList.performScrollToNode(profile)
            compose.onNode(profile).performClick()
            compose.onNodeWithText("PROFILE DETAILS").assertExists()
            pressBack()
            compose.onNodeWithText("Owners").assertExists()
            compose.onNodeWithText("BACK").performClick()
            compose.onNodeWithText("Uploaded Images").performScrollTo().performClick()
            val photo = hasTestTag("AdminImage_${siteId}_0")
            compose.waitUntil(30_000) { compose.onAllNodes(hasScrollToIndexAction()).fetchSemanticsNodes().isNotEmpty() }
            compose.onNode(hasScrollToIndexAction()).performScrollToNode(photo)
            compose.onNode(photo).performClick()
            compose.onNodeWithText("IMAGE DETAILS").assertExists()
            compose.onNodeWithText("BACK TO BROWSE").performClick()
            compose.onNodeWithText("Uploaded Images").assertExists()
            pressBack()
            compose.onNodeWithText("Browse Campsites").performScrollTo().performClick()
            val card = "AdminCampsite_$siteId"
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasText("Loading campsites...")).fetchSemanticsNodes().isEmpty() &&
                    compose.onAllNodes(hasTestTag("AdminCampsiteList")).fetchSemanticsNodes().isNotEmpty()
            }
            compose.onNodeWithTag("AdminCampsiteList").performScrollToNode(hasTestTag(card))
            compose.onNodeWithTag(card).performClick()
            compose.onNodeWithTag("DetailsBack").performClick()
            compose.onNodeWithTag("AdminCampsiteList").performScrollToNode(hasTestTag(card))
            compose.onNodeWithTag(card).performClick()
            compose.onNodeWithTag("RemoveCampsite").performClick()
            compose.onNodeWithText("CANCEL").performClick()
            assertTrue(await(site.get(Source.SERVER)).exists())
            compose.onNodeWithTag("RemoveCampsite").performClick()
            compose.onNodeWithTag("ConfirmRemoveCampsite").performClick()
            compose.waitUntil(30_000) {
                compose.onAllNodes(hasTestTag("AdminCampsiteList")).fetchSemanticsNodes().isNotEmpty()
            }
            assertFalse(await(site.get(Source.SERVER)).exists())
        }
    }
}
