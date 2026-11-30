package com.example.zephyrcampsites

import com.google.firebase.Firebase
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.MetadataChanges
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.firestore
import com.google.firebase.storage.storage
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.StorageException

/**
 * Shares collection listeners and Storage reference handling across the app's data models.
 * Models own document writes, transactions and validation for their feature.
 *
 * @param target Firestore collection to observe.
 * @param firestore Database used for collection access, including emulator tests.
 */
class FirebaseConnector(target: String, firestore: FirebaseFirestore = Firebase.firestore) {
    val db = firestore.collection(target)

    /**
     * Initializes the snapshot listener required to update a local copy of the list/collection.
     *
     * @param localList List stored locally, ex. _campsites
     * @param decode Reads the document using its canonical Firestore ID.
     * @param waitForServerWhenEmpty Whether an empty cache must be confirmed by the server.
     * @param onError Method to respond when listener fails
     * @param onSuccess Method to respond when listener succeeds
     */
    fun <T> initializeListener(
        localList: MutableList<T>,
        decode: (DocumentSnapshot) -> T?,
        onError: (FirebaseFirestoreException?) -> Unit,
        onSuccess: () -> Unit,
        waitForServerWhenEmpty: Boolean = false
    ) : ListenerRegistration {
        val metadataChanges = if (waitForServerWhenEmpty) {
            MetadataChanges.INCLUDE
        } else {
            MetadataChanges.EXCLUDE
        }
        return db.addSnapshotListener(metadataChanges) { snapshot, error ->
            if (error != null) {
                onError(error)
                return@addSnapshotListener
            }
            if (waitForServerWhenEmpty && snapshot?.isEmpty == true && snapshot.metadata.isFromCache) {
                return@addSnapshotListener
            }
            localList.clear()

            snapshot?.documents?.forEach { document ->
                val item = try {
                    decode(document)
                } catch (exception: RuntimeException) {
                    android.util.Log.w("FirebaseConnector", "Skipping an unreadable record in ${db.id}.")
                    null
                }
                if (item != null) {
                    localList.add(item)
                }
            }
            onSuccess()
        }
    }

    /**
     * Resolves an HTTPS image URL or an existing Firebase Storage path.
     *
     * @param path HTTPS URL or Firebase Storage path of the image.
     * @param result Called when the image URL is available.
     * @param onError Called if the path is invalid or the URL cannot be retrieved.
     */
    fun resourceGetter(
        path: String,
        result: (String) -> Unit,
        onError: (Exception) -> Unit = {}
    ) {
        val cleanPath = path.trim()

        if (cleanPath.isBlank()) {
            onError(IllegalArgumentException("Image path is empty."))
            return
        }

        if (cleanPath.startsWith("https://")) {
            result(cleanPath)
            return
        }

        if (cleanPath.startsWith("http://")) {
            onError(IllegalArgumentException("Image URLs must use HTTPS."))
            return
        }

        val resource = try {
            if (cleanPath.startsWith("gs://")) {
                Firebase.storage.getReferenceFromUrl(cleanPath)
            } else {
                Firebase.storage.reference.child(cleanPath)
            }
        } catch (exception: IllegalArgumentException) {
            onError(exception)
            return
        }

        resource.downloadUrl
            .addOnSuccessListener { uri -> result(uri.toString()) }
            .addOnFailureListener { exception -> onError(exception) }
    }


    /**
     * Removes a Storage image, treating an already missing object as a successful retry.
     *
     * @param path Storage path or Firebase Storage URL.
     * @param storage Storage instance used for deletion.
     * @param onSuccess Called after removal or when the file is already absent.
     * @param onError Called for invalid paths or failed deletion.
     */
    fun removeImage(
        path: String,
        storage: FirebaseStorage,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit,
    ) {
        if (path.isBlank()) {
            onError(IllegalArgumentException("Image path is empty."))
            return
        }
        val reference =
            try {
                if (path.startsWith("gs://") || path.startsWith("https://")) {
                    storage.getReferenceFromUrl(path)
                } else storage.reference.child(path)
            } catch (error: IllegalArgumentException) {
                onError(error)
                return
            }
        reference
            .delete()
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { error ->
                if (
                    error is StorageException &&
                        error.errorCode == StorageException.ERROR_OBJECT_NOT_FOUND
                ) {
                    onSuccess()
                } else onError(error)
            }
    }
}
