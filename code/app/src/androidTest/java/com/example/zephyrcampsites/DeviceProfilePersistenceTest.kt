// AI Citation [AI-46]
// Anthropic, Claude Code assisted with the US 01.09.01 device profile persistence tests.
// AI usage and citation documented in the team AI Documentation.
// Checks that a device keeps its profile, reservations, and waiting lists across launches, and
// that another device gets a separate profile. Uses firebase.notifications.test.json with
// --project demo-zephyr-notifications, the deviceProfileEmulator=true runner argument, and
// adb reverse for ports 8082, 9099, and 5001. Never points at the live Firebase project.
package com.example.zephyrcampsites

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import java.util.UUID
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

/** Verifies US 01.09.01 through the real AccountsModel sign-in on the Firebase emulators. */
@RunWith(AndroidJUnit4::class)
class DeviceProfilePersistenceTest {
    private companion object {
        const val PROJECT_ID = "demo-zephyr-notifications"
        const val DAY_SECONDS = 86_400L
    }

    /** One installation of the app, with its own Firebase app and saved sign-in. */
    private class Device(val app: FirebaseApp) {
        val auth: FirebaseAuth = FirebaseAuth.getInstance(app).apply {
            useEmulator("127.0.0.1", 9099)
        }
        var firestore: FirebaseFirestore = connectFirestore()
            private set
        var accounts = AccountsModel(database = firestore, auth = auth)
            private set

        private fun connectFirestore() = FirebaseFirestore.getInstance(app).apply {
            useEmulator("127.0.0.1", 8082)
        }

        /**
         * Starts over with new Firestore and account objects, as on a later launch. The saved
         * sign-in is kept, so the app has to find the profile again from it.
         */
        fun relaunch() {
            Tasks.await(firestore.terminate(), 20, TimeUnit.SECONDS)
            firestore = connectFirestore()
            accounts = AccountsModel(database = firestore, auth = auth)
        }
    }

    private val suffix = UUID.randomUUID().toString().take(8)
    private val deviceAName = "device-a-$suffix"
    private val seeded = mutableListOf<String>()
    private val devices = mutableListOf<Device>()

    @Before
    fun requireEmulators() {
        assumeTrue(
            InstrumentationRegistry.getArguments().getString("deviceProfileEmulator") == "true"
        )
    }

    @After
    fun removeTestData() {
        seeded.forEach { request("DELETE", it) }
        // Apps are left open: deleting one breaks Firebase Auth for later tests in this process.
        devices.forEach { device ->
            runCatching { device.auth.signOut() }
            runCatching { await(device.firestore.terminate()) }
        }
    }

    @Test
    fun deviceKeepsItsProfileReservationsAndWaitingListAcrossLaunches() {
        // First launch: a profile is created for this installation with no login.
        val firstLaunch = openDevice(deviceAName)
        val created = createOrLoadAccount(firstLaunch)
        val uid = checkNotNull(firstLaunch.auth.currentUser).uid
        assertEquals("auth_$uid", created.id)
        seeded.add("accounts/${created.id}")
        val saved = await(firstLaunch.firestore.document("accounts/${created.id}").get())
        assertEquals(listOf("entrant", "owner"), saved.get("userType"))
        assertEquals(true, saved.getBoolean("notificationsEnabled"))
        await(firstLaunch.firestore.document("accounts/${created.id}").update("name", "Taylor North"))

        // Activity on this profile: a confirmed stay and a waiting list it joined.
        val reservationId = "device-stay-$suffix"
        val lotteryId = "device-lottery-$suffix"
        seed(
            "reservation/$reservationId",
            mapOf(
                "id" to reservationId,
                "accountId" to created.id,
                "campsiteId" to "910201",
                "status" to "confirmed",
                "cancelled" to false,
                "bookedPeriodStart" to Instant.now().plusSeconds(7 * DAY_SECONDS),
                "bookedPeriodEnd" to Instant.now().plusSeconds(9 * DAY_SECONDS)
            )
        )
        seed(
            "waitingList/${lotteryId}_${created.id}",
            mapOf(
                "id" to "${lotteryId}_${created.id}",
                "lotteryId" to lotteryId,
                "accountId" to created.id,
                "drawStatus" to "WAITING"
            )
        )

        // Later launch: everything starts over except the saved sign-in.
        firstLaunch.relaunch()
        val laterLaunch = firstLaunch
        val recognized = createOrLoadAccount(laterLaunch)
        assertEquals(created.id, recognized.id)
        assertEquals("Taylor North", recognized.name)

        val reservations = await { done, fail ->
            ReservationsModel(laterLaunch.firestore)
                .getEntrantReservations(recognized.id, done, fail)
        }
        assertEquals(listOf(reservationId), reservations.map { it.id })
        val joined = await<Boolean> { done, fail ->
            WaitingListModel(laterLaunch.firestore).isEntrantJoined(
                lotteryId,
                recognized.id,
                done
            ) { message -> fail(IllegalStateException(message)) }
        }
        assertTrue(joined)
    }

    @Test
    fun differentDevicesHaveSeparateProfiles() {
        val deviceA = openDevice(deviceAName)
        val deviceB = openDevice("device-b-$suffix")
        val profileA = createOrLoadAccount(deviceA)
        val profileB = createOrLoadAccount(deviceB)
        seeded.add("accounts/${profileA.id}")
        seeded.add("accounts/${profileB.id}")

        assertNotEquals(profileA.id, profileB.id)
        val stayId = "device-a-stay-$suffix"
        seed(
            "reservation/$stayId",
            mapOf(
                "id" to stayId,
                "accountId" to profileA.id,
                "campsiteId" to "910202",
                "status" to "confirmed",
                "cancelled" to false,
                "bookedPeriodStart" to Instant.now().plusSeconds(3 * DAY_SECONDS),
                "bookedPeriodEnd" to Instant.now().plusSeconds(4 * DAY_SECONDS)
            )
        )

        // Device B sees none of device A's activity and cannot read its profile.
        val bReservations = await { done, fail ->
            ReservationsModel(deviceB.firestore).getEntrantReservations(profileB.id, done, fail)
        }
        assertTrue(bReservations.isEmpty())
        val denied = runCatching {
            await(deviceB.firestore.document("accounts/${profileA.id}").get())
        }.exceptionOrNull()
        val code = ((denied as? ExecutionException)?.cause as? FirebaseFirestoreException)?.code
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, code)
    }

    @Test
    fun anotherDeviceCannotReadOrChangeTheFirstDevicesData() {
        val deviceA = openDevice(deviceAName)
        val deviceB = openDevice("device-b-$suffix")
        val profileA = createOrLoadAccount(deviceA)
        val profileB = createOrLoadAccount(deviceB)
        seeded.add("accounts/${profileA.id}")
        seeded.add("accounts/${profileB.id}")

        // Device A has a stay, has joined one open lottery, and has not joined another.
        val stayId = "device-a-private-stay-$suffix"
        val joinedLottery = "device-a-joined-$suffix"
        val otherLottery = "device-a-other-$suffix"
        seed(
            "reservation/$stayId",
            mapOf(
                "id" to stayId,
                "accountId" to profileA.id,
                "campsiteId" to "910203",
                "status" to "confirmed",
                "cancelled" to false,
                "bookedPeriodStart" to Instant.now().plusSeconds(3 * DAY_SECONDS),
                "bookedPeriodEnd" to Instant.now().plusSeconds(4 * DAY_SECONDS)
            )
        )
        seedOpenLottery(joinedLottery, entrantCount = 1L)
        seedOpenLottery(otherLottery, entrantCount = 0L)
        seed(
            "waitingList/${joinedLottery}_${profileA.id}",
            mapOf(
                "id" to "${joinedLottery}_${profileA.id}",
                "lotteryId" to joinedLottery,
                "accountId" to profileA.id,
                "drawStatus" to "WAITING"
            )
        )
        val b = deviceB.firestore

        // Reading device A's reservations, waiting list, or profile directly.
        assertDenied(b.collection("reservation").whereEqualTo("accountId", profileA.id).get())
        assertDenied(b.document("reservation/$stayId").get())
        assertDenied(b.document("waitingList/${joinedLottery}_${profileA.id}").get())
        assertDenied(b.document("accounts/${profileA.id}").get())

        // Changing them: cancelling the stay, renaming the profile, or joining or leaving as A.
        assertDenied(b.document("reservation/$stayId").update("cancelled", true))
        assertDenied(b.document("accounts/${profileA.id}").update("name", "Not mine"))
        val joinError = await<String> { done, _ ->
            WaitingListModel(b).joinWaitingList(otherLottery, profileA.id, {
                done("Device B joined a lottery as device A")
            }) { message -> done(message) }
        }
        assertNotEquals("Device B joined a lottery as device A", joinError)
        val leaveError = await<String> { done, _ ->
            WaitingListModel(b).leaveWaitingList(joinedLottery, profileA.id, {
                done("Device B removed device A from a lottery")
            }) { message -> done(message) }
        }
        assertNotEquals("Device B removed device A from a lottery", leaveError)

        // Device A's data is unchanged.
        assertEquals(404, status("waitingList/${otherLottery}_${profileA.id}"))
        assertEquals(200, status("waitingList/${joinedLottery}_${profileA.id}"))
        val stay = await(deviceA.firestore.document("reservation/$stayId").get())
        assertEquals(false, stay.getBoolean("cancelled"))

        // The refusals come from identity: A can do both from its own device.
        await<Unit> { done, fail ->
            WaitingListModel(deviceA.firestore).joinWaitingList(otherLottery, profileA.id, {
                done(Unit)
            }) { message -> fail(IllegalStateException(message)) }
        }
        seeded.add("waitingList/${otherLottery}_${profileA.id}")
        assertEquals(200, status("waitingList/${otherLottery}_${profileA.id}"))

        // Likewise, A can leave the lottery B could not remove it from.
        await<Unit> { done, fail ->
            WaitingListModel(deviceA.firestore).leaveWaitingList(joinedLottery, profileA.id, {
                done(Unit)
            }) { message -> fail(IllegalStateException(message)) }
        }
        assertEquals(404, status("waitingList/${joinedLottery}_${profileA.id}"))
    }

    /**
     * Saves an open lottery, with registration started two days ago for emulator clock skew.
     *
     * @param lotteryId Lottery to save.
     * @param entrantCount Entrants already on its waiting list.
     */
    private fun seedOpenLottery(lotteryId: String, entrantCount: Long) {
        val now = Instant.now()
        // Joining requires the lottery's campsite to have an owner whose access is not removed.
        seed("campsite/910203", mapOf("id" to "910203", "ownerID" to "auth_device-test-owner"))
        seed(
            "lottery/$lotteryId",
            mapOf(
                "id" to lotteryId,
                "lotteryName" to "Device test draw",
                "campsiteId" to "910203",
                "registrationStart" to now.minusSeconds(2 * DAY_SECONDS).toEpochMilli(),
                "registrationEnd" to now.plusSeconds(2 * DAY_SECONDS).toEpochMilli(),
                "bookingStart" to now.plusSeconds(5 * DAY_SECONDS).toEpochMilli(),
                "bookingEnd" to now.plusSeconds(9 * DAY_SECONDS).toEpochMilli(),
                "numberOfWinners" to 1L,
                "entrantCount" to entrantCount,
                "drawCompleted" to false,
                "drawStatus" to "PENDING"
            )
        )
    }

    /** Waits for a Firestore call and checks the rules refused it. */
    private fun assertDenied(task: Task<*>) {
        val error = runCatching { await(task) }.exceptionOrNull()
        val code = ((error as? ExecutionException)?.cause as? FirebaseFirestoreException)?.code
        assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED, code)
    }

    /**
     * Starts an installation's Firebase app, restoring its saved sign-in if it has one.
     *
     * @param name Firebase app name, one per installation.
     */
    private fun openDevice(name: String): Device {
        val options = FirebaseOptions.Builder()
            .setProjectId(PROJECT_ID)
            .setApplicationId("1:123456789:android:0123456789abcdef")
            .setApiKey("AIza" + "x".repeat(35))
            .build()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return Device(FirebaseApp.initializeApp(context, options, name)).also { devices.add(it) }
    }

    private fun createOrLoadAccount(device: Device): Account =
        await { done, fail -> device.accounts.getOrCreateAccount(done, fail) }

    /**
     * Writes a fixture as a trusted writer would, bypassing the emulator's rules.
     *
     * @param path Document path.
     * @param data Fields to save.
     */
    private fun seed(path: String, data: Map<String, Any>) {
        seeded.add(path)
        val fields = JSONObject()
        data.forEach { (key, value) ->
            fields.put(
                key,
                when (value) {
                    is String -> JSONObject().put("stringValue", value)
                    is Boolean -> JSONObject().put("booleanValue", value)
                    is Long -> JSONObject().put("integerValue", value.toString())
                    is Instant -> JSONObject().put("timestampValue", value.toString())
                    else -> error("Unsupported fixture value $value")
                }
            )
        }
        request("PATCH", path, JSONObject().put("fields", fields))
    }

    /** Reads a document's status code as a trusted reader, bypassing the emulator's rules. */
    private fun status(path: String): Int {
        val root = "projects/$PROJECT_ID/databases/(default)/documents"
        val connection = URI("http://127.0.0.1:8082/v1/$root/$path").toURL()
            .openConnection() as HttpURLConnection
        try {
            connection.setRequestProperty("Authorization", "Bearer owner")
            return connection.responseCode
        } finally {
            connection.disconnect()
        }
    }

    private fun request(method: String, path: String, body: JSONObject? = null) {
        val root = "projects/$PROJECT_ID/databases/(default)/documents"
        val connection = URI("http://127.0.0.1:8082/v1/$root/$path").toURL()
            .openConnection() as HttpURLConnection
        try {
            connection.requestMethod = method
            connection.setRequestProperty("Authorization", "Bearer owner")
            connection.setRequestProperty("Content-Type", "application/json")
            connection.connectTimeout = 5_000
            connection.readTimeout = 5_000
            if (body != null) {
                connection.doOutput = true
                connection.outputStream.use { it.write(body.toString().toByteArray()) }
            }
            assertEquals(200, connection.responseCode)
        } finally {
            connection.disconnect()
        }
    }

    /** Waits for a callback-style call to report a result or an error. */
    private fun <T> await(call: (onSuccess: (T) -> Unit, onError: (Exception) -> Unit) -> Unit): T {
        val source = TaskCompletionSource<T>()
        call({ source.trySetResult(it) }, { source.trySetException(it) })
        return await(source.task)
    }

    private fun <T> await(task: Task<T>): T = Tasks.await(task, 20, TimeUnit.SECONDS)
}
