// Checks profile replacement and rollback using signed-in Firebase emulator clients.
package com.example.zephyrcampsites

import android.graphics.Bitmap
import android.net.Uri
import android.util.Base64
import androidx.test.platform.app.InstrumentationRegistry
import com.google.android.gms.tasks.Task
import com.google.android.gms.tasks.TaskCompletionSource
import com.google.android.gms.tasks.Tasks
import com.google.firebase.FirebaseOptions
import com.google.firebase.storage.StorageException
import com.google.firebase.FirebaseApp
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.Source
import com.google.firebase.storage.FirebaseStorage
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

// AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
class ProfileImageStorageTest {
    private fun <T> await(task: Task<T>): T = Tasks.await(task, 20, TimeUnit.SECONDS)

    private fun isolatedOptions(): FirebaseOptions = FirebaseOptions.Builder(FirebaseApp.getInstance().options)
        .setApiKey("AIza" + UUID.randomUUID().toString().replace("-", "") + "000")
        .build()

    // AI Citation [AI-23-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun failedStorageDeletionSurvivesReloadForReplacementAndRemoval() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationEmulator") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val options = isolatedOptions()
        assertEquals("demo-zephyr-notifications", options.projectId)
        val app = FirebaseApp.initializeApp(context, options, "owner-${UUID.randomUUID()}")
        val other = FirebaseApp.initializeApp(context, isolatedOptions(), "other-${UUID.randomUUID()}")
        val firestore = FirebaseFirestore.getInstance(app).apply { useEmulator("127.0.0.1", 8082) }
        val storage = FirebaseStorage.getInstance(app).apply { useEmulator("127.0.0.1", 9199) }
        val denied = FirebaseStorage.getInstance(other).apply { useEmulator("127.0.0.1", 9199) }
        val auth = FirebaseAuth.getInstance(app).apply { useEmulator("127.0.0.1", 9099) }
        val model = AccountsModel(firestore, storage, auth)
        val failedDelete = object : AccountsModel(firestore, storage, auth) {
            override fun deleteProfileObject(path: String): Task<Void?> =
                denied.reference.child(path).delete()
        }
        val photo = File.createTempFile("retry", ".png", context.cacheDir)
        try {
            val otherAuth = FirebaseAuth.getInstance(other).apply { useEmulator("127.0.0.1", 9099) }
            await(otherAuth.signInAnonymously())
            val ready = TaskCompletionSource<Account>()
            model.getOrCreateAccount(ready::setResult, ready::setException)
            val account = await(ready.task)
            val profile = firestore.document("accounts/${account.id}")
            fun reload(): Account {
                val loaded = TaskCompletionSource<Account?>()
                AccountsModel(firestore, storage, auth).getAccount(account.id, loaded::setResult, loaded::setException)
                return checkNotNull(await(loaded.task))
            }
            fun save(source: AccountsModel, success: () -> Unit, error: (Exception) -> Unit) {
                source.updateOwnProfileImage(context, account, Uri.fromFile(photo), success, error)
            }
            val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
            photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val added = TaskCompletionSource<Unit>()
            save(model, { added.setResult(Unit) }, added::setException)
            await(added.task)
            for (replace in listOf(true, false)) {
                val oldPath = account.imagePath
                val old = storage.reference.child(oldPath)
                val failed = TaskCompletionSource<Exception?>()
                if (replace) {
                    save(failedDelete, { failed.setResult(null) }, failed::setResult)
                } else {
                    failedDelete.removeOwnProfileImage(account, { failed.setResult(null) }, failed::setResult)
                }
                assertEquals(StorageException.ERROR_NOT_AUTHORIZED, (await(failed.task) as StorageException).errorCode)
                val current = checkNotNull(await(profile.get(Source.SERVER)).getString("imagePath"))
                assertTrue(if (replace) current.isNotBlank() && current != oldPath else current.isEmpty())
                assertTrue(await(old.getBytes(150L * 1024)).isNotEmpty())
                val reopened = reload()
                assertEquals(oldPath, reopened.pendingImageDeletion)
                val cleaned = TaskCompletionSource<Unit>()
                model.retryProfileImageCleanup(reopened, { cleaned.setResult(Unit) }, cleaned::setException)
                await(cleaned.task)
                val missing = runCatching { await(old.metadata) }.exceptionOrNull()?.cause as StorageException
                assertEquals(StorageException.ERROR_OBJECT_NOT_FOUND, missing.errorCode)
                val persisted = await(profile.get(Source.SERVER))
                assertTrue(!persisted.contains("pendingImageDeletion"))
                assertEquals(current, persisted.getString("imagePath"))
                if (replace) {
                    val bytes = await(storage.reference.child(current).getBytes(150L * 1024))
                    assertTrue(bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte())
                }
            }
        } finally {
            photo.delete()
            await(firestore.terminate())
            app.delete()
            other.delete()
        }
    }

    @Test
    fun legacyImageSurvivesFailedReplacementAndRetrySavesOnlyOneObject() {
        assumeTrue(InstrumentationRegistry.getArguments().getString("notificationEmulator") == "true")
        val context = InstrumentationRegistry.getInstrumentation().targetContext
        val options = isolatedOptions()
        assertEquals("demo-zephyr-notifications", options.projectId)
        val app = FirebaseApp.initializeApp(context, options, "profile-${UUID.randomUUID()}")
        val firestore = FirebaseFirestore.getInstance(app)
        val storage = FirebaseStorage.getInstance(app)
        val auth = FirebaseAuth.getInstance(app)
        firestore.useEmulator("127.0.0.1", 8082)
        storage.useEmulator("127.0.0.1", 9199)
        auth.useEmulator("127.0.0.1", 9099)
        val accountId = "auth_" + checkNotNull(await(auth.signInAnonymously()).user).uid
        val profile = firestore.document("accounts/$accountId")
        val model = AccountsModel(firestore, storage, auth)
        val photo = File.createTempFile("photo", ".png", context.cacheDir)
        try {
            val bitmap = Bitmap.createBitmap(12, 12, Bitmap.Config.ARGB_8888)
            photo.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, it)) }
            bitmap.recycle()
            val legacy = Base64.encodeToString(photo.readBytes(), Base64.NO_WRAP)
            // A malformed legacy id allows reads but causes the production rules to reject the swap.
            val documentUrl = "http://127.0.0.1:8082/v1/projects/${options.projectId}" +
                "/databases/(default)/documents/accounts/$accountId"
            fun seed(id: String) {
                val fields = JSONObject().put("id", JSONObject().put("stringValue", id))
                    .put("compressedImage", JSONObject().put("stringValue", legacy))
                val connection = URL(documentUrl).openConnection() as HttpURLConnection
                try {
                    connection.requestMethod = "PATCH"
                    connection.setRequestProperty("Authorization", "Bearer owner")
                    connection.setRequestProperty("Content-Type", "application/json")
                    connection.doOutput = true
                    connection.outputStream.use { it.write(JSONObject().put("fields", fields).toString().toByteArray()) }
                    assertEquals(200, connection.responseCode)
                } finally {
                    connection.disconnect()
                }
            }
            fun storedObjects(): Int {
                val url = "http://127.0.0.1:9199/v0/b/${storage.reference.bucket}/o" +
                    "?prefix=profile_images%2F$accountId%2F"
                val connection = URL(url).openConnection() as HttpURLConnection
                try {
                    connection.setRequestProperty("Authorization", "Bearer owner")
                    val json = connection.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                    return json.optJSONArray("items")?.length() ?: 0
                } finally {
                    connection.disconnect()
                }
            }
            seed("invalid-legacy-id")
            val loaded = TaskCompletionSource<Account?>()
            model.getAccount(accountId, loaded::setResult, loaded::setException)
            val account = checkNotNull(await(loaded.task))
            assertEquals(legacy, account.compressedImage)
            val failed = TaskCompletionSource<Exception?>()
            model.updateOwnProfileImage(context, account, Uri.fromFile(photo),
                { failed.setResult(null) }, failed::setResult)
            assertEquals(FirebaseFirestoreException.Code.PERMISSION_DENIED,
                (await(failed.task) as FirebaseFirestoreException).code)
            assertEquals(legacy, await(profile.get(Source.SERVER)).getString("compressedImage"))
            assertEquals("", account.imagePath)
            assertEquals(0, storedObjects())

            seed(accountId)
            val updated = TaskCompletionSource<Unit>()
            model.updateOwnProfileImage(context, account, Uri.fromFile(photo),
                { updated.setResult(Unit) }, updated::setException)
            await(updated.task)
            assertEquals(1, storedObjects())
            val saved = await(profile.get(Source.SERVER))
            assertEquals("", saved.getString("compressedImage"))
            assertEquals(account.imagePath, saved.getString("imagePath"))
            val bytes = await(storage.reference.child(account.imagePath).getBytes(150L * 1024))
            assertTrue(bytes.size >= 2 && bytes[0] == 0xff.toByte() && bytes[1] == 0xd8.toByte())
            val removed = TaskCompletionSource<Unit>()
            model.removeOwnProfileImage(account, { removed.setResult(Unit) }, removed::setException)
            await(removed.task)
            assertEquals(0, storedObjects())
        } finally {
            photo.delete()
            await(firestore.terminate())
            app.delete()
        }
    }
}
