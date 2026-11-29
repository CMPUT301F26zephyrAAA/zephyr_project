// Checks the real Admin menu, Firebase message logs, and detail return path on Android.
package com.example.zephyrcampsites

import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasScrollAction
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso.pressBack
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Exercised the admin route and added fixture cleanup.
// See Bhav's entry in the team's AI Documentation Google Doc.
/** Requires adminMessageLogsEmulator=true and local Auth, Firestore, and Functions emulators. */
@RunWith(AndroidJUnit4::class)
class AdminMessageLogsNavigationTest {
    @get:Rule
    val compose = createEmptyComposeRule()

    @Test
    fun onlyAdminCanOpenLogsAndBackPreservesFilters() {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("adminMessageLogsEmulator") == "true"
        )
        val app = FirebaseApp.getInstance()
        val projectId = "demo-zephyr-notifications"
        assertEquals(projectId, app.options.projectId)
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099) }
        FirebaseFirestore.getInstance(app).useEmulator("127.0.0.1", 8082)
        FirebaseFunctions.getInstance(app).useEmulator("127.0.0.1", 5001)

        auth.signOut()
        val user = checkNotNull(Tasks.await(auth.signInAnonymously(), 15, TimeUnit.SECONDS).user)
        val site = UUID.randomUUID().toString().take(8)
        val campsiteName = "Whispering Pines $site"
        val reservationId = "whispering-pines-$site"
        val ownerId = "auth_casey-$site"
        val entrantId = "auth_taylor-$site"
        val message = "The north gate opens at eight. Your site is across from the trailhead."
        val documents = "projects/$projectId/databases/(default)/documents"
        val firestore = "http://127.0.0.1:8082/v1/$documents"
        val authEndpoint = "http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/projects/$projectId"
        val chat = "reservationChat/$reservationId"
        val arrival = "$chat/messages/arrival"
        val fixturePaths = listOf(
            arrival, chat, "campsite/$site", "accounts/$ownerId",
            "accounts/$entrantId", "accounts/auth_${user.uid}"
        )

        try {
            ActivityScenario.launch(MainActivity::class.java).use {
                compose.waitUntil(20_000) {
                    compose.onAllNodes(hasText("Owner") and isEnabled()).fetchSemanticsNodes().isNotEmpty()
                }
                compose.onNodeWithText("Admin").assertDoesNotExist()
            }

            request(
                "$authEndpoint/accounts:update",
                "POST",
                JSONObject().put("localId", user.uid)
                    .put("customAttributes", JSONObject().put("admin", true).toString())
            )

            fixture("$firestore/accounts/$ownerId", "name" to "Casey Morgan")
            fixture("$firestore/accounts/$entrantId", "name" to "Taylor North")
            fixture("$firestore/campsite/$site", "name" to campsiteName, "ownerID" to ownerId)
            fixture(
                "$firestore/$chat",
                "ownerAccountId" to ownerId,
                "entrantAccountId" to entrantId,
                "campsiteId" to site
            )
            fixture(
                "$firestore/$arrival",
                "senderAccountId" to ownerId,
                "recipientAccountId" to entrantId,
                "reservationId" to reservationId,
                "text" to message,
                "sentAt" to Instant.now()
            )

            ActivityScenario.launch(MainActivity::class.java).use {
                waitFor("Admin")
                compose.onNodeWithText("Admin").performClick()
                compose.onNode(hasScrollAction()).performScrollToNode(hasText("Message Logs"))
                compose.onNodeWithText("Message Logs").performClick()

                waitFor(campsiteName)
                editFilters("casey", "taylor", site, reservationId)
                waitFor(campsiteName)
                compose.onNodeWithText(campsiteName).performClick()
                waitFor("Message details")
                compose.onNodeWithText("Sender: Casey Morgan ($ownerId)").assertIsDisplayed()
                compose.onNodeWithText("Recipient: Taylor North ($entrantId)").assertIsDisplayed()
                compose.onNodeWithText("Reservation: $reservationId").assertIsDisplayed()
                compose.onNode(hasText(message) and hasAnyAncestor(isDialog())).assertIsDisplayed()

                pressBack()
                waitFor("Clear filters")
                compose.onNodeWithText(campsiteName).assertIsDisplayed()
                editFilters("no matching owner", "", "", "")
                for (attempt in 1..10) {
                    compose.waitUntil(20_000) {
                        hasNode("Search older messages") || hasNode("No matching message logs.")
                    }
                    if (hasNode("No matching message logs.")) {
                        break
                    }
                    compose.onNodeWithText("Search older messages").performClick()
                }
                compose.onNodeWithText("No matching message logs.").assertIsDisplayed()
                compose.onNodeWithText("Clear filters").performClick()
                waitFor(campsiteName)
                compose.onNodeWithText("Back").performClick()
                compose.onNode(hasScrollAction()).performScrollToNode(hasText("Message Logs"))
                compose.onNodeWithText("Message Logs").assertIsDisplayed()
            }
        } finally {
            try {
                val writes = JSONArray(fixturePaths.map { JSONObject().put("delete", "$documents/$it") })
                request("$firestore:commit", "POST", JSONObject().put("writes", writes))
            } finally {
                auth.signOut()
                request("$authEndpoint/accounts:delete", "POST", JSONObject().put("localId", user.uid))
            }
        }
    }

    private fun editFilters(sender: String, recipient: String, campsite: String, reservation: String) {
        compose.onNodeWithText("Filters").performClick()
        val fields = mapOf(
            "Sender name or ID" to sender,
            "Recipient name or ID" to recipient,
            "Campsite name or ID" to campsite,
            "Reservation ID" to reservation
        )
        for ((label, value) in fields) {
            val field = compose.onNode(hasText(label) and hasSetTextAction())
            field.performScrollTo().performClick()
            field.performTextClearance()
            if (value.isNotEmpty()) {
                field.performTextInput(value)
            }
        }
        compose.onNodeWithText("Apply").performClick()
    }

    private fun waitFor(text: String) {
        compose.waitUntil(20_000) { hasNode(text) }
    }

    private fun hasNode(text: String): Boolean =
        compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty()

    private fun fixture(url: String, vararg fields: Pair<String, Any>) {
        val data = JSONObject()
        for ((field, value) in fields) {
            val type = if (value is Instant) "timestampValue" else "stringValue"
            data.put(field, JSONObject().put(type, value.toString()))
        }
        request(url, "PATCH", JSONObject().put("fields", data))
    }

    private fun request(url: String, method: String, body: JSONObject) {
        val connection = URI(url).toURL().openConnection() as HttpURLConnection
        try {
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            connection.requestMethod = method
            connection.doOutput = true
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.outputStream.use { it.write(body.toString().toByteArray()) }
            assertEquals(200, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }
}
