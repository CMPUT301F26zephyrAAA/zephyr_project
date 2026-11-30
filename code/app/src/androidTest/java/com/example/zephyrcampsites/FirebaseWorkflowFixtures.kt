// Shares two Firebase Auth sessions across local callable integration tests.
// AI Citation [AI-39] (Bhav Saluja). See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.test.platform.app.InstrumentationRegistry
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import java.net.HttpURLConnection
import java.net.URI
import java.time.Instant
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import com.google.firebase.auth.FirebaseUser
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.functions.FirebaseFunctions

/** Keeps the local Firebase SDK instances alive for the instrumentation run. */
internal object FirebaseWorkflowFixtures {
    val primary by lazy { createSession("workflow-primary") }
    val secondary by lazy { createSession("workflow-secondary") }
    val firestore by lazy {
        val fixtureApp = createApp("workflow-firestore")
        FirebaseFirestore.getInstance(fixtureApp).apply { useEmulator("127.0.0.1", 8082) }
    }

    private fun createApp(name: String): FirebaseApp {
        val options = FirebaseOptions.Builder()
            .setProjectId("demo-zephyr")
            .setApplicationId("1:123456789:android:0123456789abcdef")
            .setApiKey("AIza" + "x".repeat(35))
            .build()
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        return FirebaseApp.initializeApp(context, options, name)
    }

    private fun createSession(name: String): FirebaseApp =
        createApp(name).apply {
            FirebaseAuth.getInstance(this).useEmulator("127.0.0.1", 9099)
            FirebaseFunctions.getInstance(this).useEmulator("127.0.0.1", 5001)
        }
}

/** Grants the selected Auth emulator user the administrator claim for a role-flow test. */
internal fun grantLocalAdminClaim(user: FirebaseUser, projectId: String) {
    require(projectId.startsWith("demo-"))
    val connection = URI(
        "http://127.0.0.1:9099/identitytoolkit.googleapis.com/v1/projects/$projectId/" +
            "accounts:update"
    ).toURL().openConnection() as HttpURLConnection
    try {
        connection.requestMethod = "POST"
        connection.setRequestProperty("Authorization", "Bearer owner")
        connection.setRequestProperty("Content-Type", "application/json")
        connection.doOutput = true
        val body = JSONObject()
            .put("localId", user.uid)
            .put("customAttributes", JSONObject().put("admin", true).toString())
        connection.outputStream.use { it.write(body.toString().toByteArray()) }
        assertEquals(200, connection.responseCode)
    } finally {
        connection.disconnect()
    }
}

/** Encodes typed values used to seed local Firestore documents. */
internal fun firestoreFixtureValue(value: Any): JSONObject = when (value) {
    is String -> JSONObject().put("stringValue", value)
    is Boolean -> JSONObject().put("booleanValue", value)
    is Int, is Long -> JSONObject().put("integerValue", value.toString())
    is Double -> JSONObject().put("doubleValue", value)
    is Instant -> JSONObject().put("timestampValue", value.toString())
    is List<*> -> JSONObject().put(
        "arrayValue",
        JSONObject().put("values", JSONArray(value.map { firestoreFixtureValue(checkNotNull(it)) }))
    )
    else -> error("Unsupported fixture value $value")
}

/** Writes test setup and cleanup to a named demo Firestore emulator. */
internal fun localFixtureRequest(projectId: String, portOffset: Int, method: String, path: String, body: JSONObject? = null): String {
    require(projectId.startsWith("demo-"))
    val root = "projects/$projectId/databases/(default)/documents"
    val connection = URI("http://127.0.0.1:${8082 + portOffset}/v1/$root/$path").toURL()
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
        return connection.inputStream.bufferedReader().use { it.readText() }
    } finally {
        connection.disconnect()
    }
}
