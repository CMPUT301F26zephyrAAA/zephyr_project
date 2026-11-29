// [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
// Defines image gallery categories and sends removal requests to Firebase.
package com.example.zephyrcampsites

import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import java.util.Date

private fun imageStorageReference(path: String) = FirebaseStorage.getInstance().let { storage ->
    if (path.startsWith("gs://") || path.startsWith("https://")) {
        storage.getReferenceFromUrl(path)
    } else {
        storage.reference.child(path)
    }
}

/** Delegates image removal and audit logging to the authenticated Firebase callable. */
internal object AdminImageModerationModel {
    /** Retrieves the generation for an image opened in the admin gallery. */
    fun loadStorageGeneration(path: String, onResult: (String?) -> Unit) {
        val reference = runCatching { imageStorageReference(path) }.getOrNull()
        if (reference == null) {
            onResult(null)
            return
        }
        reference.metadata
            .addOnSuccessListener { onResult(it.generation) }
            .addOnFailureListener { onResult(null) }
    }

    /**
     * Loads the creation date recorded by Firebase Storage for a legacy image.
     *
     * @param path Storage path or download URL.
     * @param onResult Receives the creation date when it is available.
     */
    fun loadStorageDate(path: String, onResult: (Date?) -> Unit) {
        val reference = runCatching { imageStorageReference(path) }.getOrNull()
        if (reference == null) {
            onResult(null)
            return
        }
        reference.metadata
            .addOnSuccessListener { metadata ->
                onResult(metadata.creationTimeMillis.takeIf { it > 0 }?.let(::Date))
            }
            .addOnFailureListener { onResult(null) }
    }
    /**
     * Requests removal of the exact image the administrator selected.
     *
     * @param image Image reference and its parent record.
     * @param onSuccess Called after references and stored bytes have been removed.
     * @param onError Called when the server rejects or cannot finish removal.
     */
    fun remove(image: AdminImage, onSuccess: () -> Unit, onError: (Exception) -> Unit) {
        FirebaseFunctions.getInstance().getHttpsCallable("moderateUploadedImage")
            .call(
                mapOf(
                    "type" to image.type,
                    "ownerId" to image.ownerId,
                    "digest" to imageDigest(image.path),
                    "compressed" to image.isCompressed,
                    "generation" to image.storageGeneration,
                )
            )
            .addOnSuccessListener { onSuccess() }
            .addOnFailureListener { onError(it) }
    }
}
