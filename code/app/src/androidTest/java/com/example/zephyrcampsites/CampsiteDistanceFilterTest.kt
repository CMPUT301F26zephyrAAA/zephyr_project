// Checks distance selection through the entrant browse controls and the real booking-site list.
// AI Citation [AI-27-Bhav]. See Bhav's entry in the team AI Documentation.
package com.example.zephyrcampsites

import android.Manifest
import android.location.Location
import android.os.Build
import android.os.SystemClock
import androidx.activity.compose.setContent
import androidx.activity.compose.LocalActivityResultRegistryOwner
import androidx.activity.result.ActivityResultRegistry
import androidx.activity.result.ActivityResultRegistryOwner
import androidx.activity.result.contract.ActivityResultContract
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.core.app.ActivityOptionsCompat
import androidx.test.core.app.ActivityScenario
import androidx.test.espresso.Espresso
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.location.LocationServices
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.functions.FirebaseFunctions
import java.util.Date
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertEquals
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test

class CampsiteDistanceFilterTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val instrumentation get() = InstrumentationRegistry.getInstrumentation()

    private fun selectRadius(km: Int) {
        compose.onNodeWithTag("DistanceLimitMenu").performScrollTo().performClick()
        compose.onNodeWithTag("DistanceOption$km").performClick()
    }

    @Test
    fun deniedPermissionKeepsTheRadiusAndShowsRecoveryUntilReset() {
        var requests = 0
        val denied = object : ActivityResultRegistryOwner {
            override val activityResultRegistry = object : ActivityResultRegistry() {
                override fun <I, O> onLaunch(code: Int, contract: ActivityResultContract<I, O>,
                    input: I, options: ActivityOptionsCompat?) {
                    requests++
                    dispatchResult(code, mapOf(Manifest.permission.ACCESS_COARSE_LOCATION to false,
                        Manifest.permission.ACCESS_FINE_LOCATION to false))
                }
            }
        }
        val context = instrumentation.targetContext
        // Install this screen in the Compose test host without starting the Firebase app flow.
        ActivityScenario.launch(androidx.activity.ComponentActivity::class.java).use { scenario ->
            scenario.onActivity { activity ->
                activity.setContent {
                    CompositionLocalProvider(LocalActivityResultRegistryOwner provides denied) {
                        val screen = remember { CampsiteSummaryView() }
                        screen.SummaryView(null, {}, { emptyList() }, {}, { _, _ -> },
                            remember { LocationServices.getFusedLocationProviderClient(context) },
                            onViewChanged = null)
                    }
                }
            }
            compose.onNodeWithTag("FilterButton").performClick()
            compose.onNodeWithTag("DistanceLimitMenu").performScrollTo().performClick()
            compose.runOnIdle { assertEquals(0, requests) }
            compose.onNodeWithTag("DistanceOption15").performClick()
            compose.onNodeWithTag("FilterButton").performClick()
            compose.onNodeWithText("Location permission is needed.", substring = true).assertExists()
            compose.onNodeWithTag("FilterButton").performClick()
            compose.onNodeWithTag("DistanceLimitMenu").assertTextContains("15km")
            compose.runOnIdle { assertEquals(1, requests) }
            compose.onNodeWithTag("ResetFilter").performScrollTo().performClick()
            compose.onNodeWithText("Location permission is needed.", substring = true).assertDoesNotExist()
        }
    }

    /** Requires local demo Firebase emulators and Android mock-location access for the debug app. */
    @Test
    fun entrantFiltersRealSitesReturnsFromDetailsAndResets() {
        val args = InstrumentationRegistry.getArguments()
        assumeTrue(args.getString("distanceFilterEmulator") == "true")
        val offset = args.getString("distanceFilterPortOffset")?.toInt() ?: 0
        val app = FirebaseApp.getInstance()
        val project = requireNotNull(app.options.projectId)
        require(project.startsWith("demo-"))
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099 + offset) }
        val db = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082 + offset) }
        FirebaseFunctions.getInstance(app).useEmulator("127.0.0.1", 5001 + offset)
        val context = instrumentation.targetContext
        for (permission in listOf(Manifest.permission.ACCESS_COARSE_LOCATION, Manifest.permission.ACCESS_FINE_LOCATION)) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, permission)
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            instrumentation.uiAutomation.grantRuntimePermission(context.packageName, Manifest.permission.POST_NOTIFICATIONS)
        }
        val client = LocationServices.getFusedLocationProviderClient(context)
        val user = requireNotNull(await(auth.signInAnonymously()).user)
        val owner = "auth_${user.uid}"
        val label = "Radius ${UUID.randomUUID().toString().take(8)}"
        fun site(latitude: Double) = Campsite((UUID.randomUUID().hashCode() and Int.MAX_VALUE).toString()).apply {
            name = "$label $id"
            ownerID = owner
            maxOccupancy = 4
            geolocation = GeoPoint(latitude, -113.49)
            bookingPeriodEnd = Date(System.currentTimeMillis() + 86_400_000L)
        }
        val inside = site(53.549) // Approximately 1 km north.
        val outside = site(53.72) // Approximately 20 km north.
        try {
            await(db.document("accounts/$owner").set(mapOf("id" to owner, "userType" to listOf("entrant", "owner"),
                "notificationsEnabled" to false)))
            for (record in listOf(inside, outside)) {
                await(db.document("campsite/${record.id}").set(record))
            }
            await(client.setMockMode(true))
            ActivityScenario.launch(MainActivity::class.java).use {
                val entrant = hasText("Entrant") and isEnabled()
                compose.waitUntil(timeoutMillis = 20_000) { compose.onAllNodes(entrant).fetchSemanticsNodes().isNotEmpty() }
                compose.onNode(entrant).performClick()
                compose.onNodeWithText("Browse Campsites").performClick()
                compose.onNodeWithTag("CampsiteSearch").performTextReplacement(label)
                Espresso.closeSoftKeyboard()
                waitForRow(inside.id)
                waitForRow(outside.id)
                compose.onNodeWithTag("FilterButton").performClick()
                selectRadius(15)
                await(client.setMockLocation(Location("fused").apply {
                    latitude = 53.54
                    longitude = -113.49
                    time = System.currentTimeMillis()
                    elapsedRealtimeNanos = SystemClock.elapsedRealtimeNanos()
                    accuracy = 2f
                }))
                compose.onNodeWithTag("FilterButton").performClick()
                compose.waitUntil(timeoutMillis = 30_000) {
                    compose.onAllNodesWithTag("CampsiteRow${inside.id}").fetchSemanticsNodes().isNotEmpty() &&
                        compose.onAllNodesWithTag("CampsiteRow${outside.id}").fetchSemanticsNodes().isEmpty()
                }
                compose.onNodeWithTag("CampsiteRow${inside.id}").performClick()
                compose.onNodeWithTag("CampsiteDetailsScreen").assertExists()
                Espresso.pressBack()
                waitForRow(inside.id)
                compose.onNodeWithTag("CampsiteRow${outside.id}").assertDoesNotExist()
                compose.onNodeWithTag("FilterButton").performClick()
                compose.onNodeWithTag("DistanceLimitMenu").assertTextContains("15km")
                compose.onNodeWithTag("ResetFilter").performScrollTo().performClick()
                compose.onNodeWithTag("FilterButton").performClick()
                compose.onNodeWithTag("CampsiteSearch").performTextReplacement(label)
                Espresso.closeSoftKeyboard()
                waitForRow(inside.id)
                waitForRow(outside.id)
            }
        } finally {
            try {
                await(client.setMockMode(false))
            } finally {
                for (path in listOf("campsite/${inside.id}", "campsite/${outside.id}", "accounts/$owner")) {
                    localFixtureRequest(project, offset, "DELETE", path)
                }
                await(user.delete())
            }
        }
    }

    private fun waitForRow(id: String) {
        compose.waitUntil(timeoutMillis = 20_000) {
            compose.onAllNodesWithTag("CampsiteRow$id").fetchSemanticsNodes().isNotEmpty()
        }
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 30, TimeUnit.SECONDS)
}
