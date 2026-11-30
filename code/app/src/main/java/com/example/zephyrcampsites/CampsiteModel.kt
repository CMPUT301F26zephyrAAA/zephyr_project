// Persists campsite details and observes the Firestore campsite collection.
package com.example.zephyrcampsites

import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import java.util.Date
import com.google.firebase.firestore.GeoPoint
import com.google.firebase.Firebase
import com.google.firebase.firestore.firestore
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import com.google.firebase.functions.FirebaseFunctions
import com.google.firebase.storage.FirebaseStorage
import com.google.firebase.storage.storage
import com.google.firebase.firestore.FieldValue
import android.net.Uri
import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Model class for Campsites. Also creates snapshot listener for self of the corresponding Firebase collection.
 *
 * @param firestore Database used for campsites and related registrations.
 * @param storage Optional Storage instance for local emulator tests.
 * @property campsites Local list of campsites, will be updated by snapshot listener
 * @property connector Instance of Firebase connector for campsite collection
 * @property campsiteListener Used to hold listener of Firebase, so listening can be canceled when needed.
 * @property error Holds error from Firebase if needed.
 * @property isLoading Whether the first campsite snapshot is still loading.
 */
class CampsiteModel(
    private val firestore: FirebaseFirestore = Firebase.firestore,
    private val storage: FirebaseStorage? = null,
) {
    val campsites = mutableStateListOf<Campsite>()
    val connector = FirebaseConnector("campsite", firestore)
    private var campsiteListener: ListenerRegistration? = null
    var error: FirebaseFirestoreException? by mutableStateOf(null)
        private set

    var isLoading: Boolean by mutableStateOf(true)
        private set

    /**
     * Registers a new campsite for an owner
     *
     * @param ownerId ID of the owner registering the campsite
     * @param name Name of the campsite
     * @param location Location of the campsite
     * @param description Description of the campsite
     * @param maxOccupancy Maximum occupancy of the campsite
     * @param pricePerNight Price per night
     * @param tags Tags for the campsite
     * @param rules Rules & cancellation policy
     * @param onSuccess Called after the campsite is saved.
     * @param onFailure Called if the campsite cannot be saved.
     */
    fun registerCampsite(
        context: Context,
        ownerId: String,
        name: String,
        location: String,
        description: String,
        maxOccupancy: Int,
        pricePerNight: Double,
        tags: List<String>,
        rules: String,
        geolocation: GeoPoint,
        startDate: Date,
        endDate: Date,
        imageUris: List<Uri> = emptyList(),
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        CoroutineScope(Dispatchers.Main).launch {
            try {
                val compressedImages = withContext(Dispatchers.IO) {
                    imageUris.map { imageUri ->
                        ImageCompressionUtil.compressImage(
                            context = context,
                            imageUri = imageUri
                        )
                    }
                }

                val imageBytes = compressedImages.sumOf {
                    it.toByteArray(Charsets.UTF_8).size
                }

                require(imageBytes <= 700 * 1024) {
                    "Images are too large for this campsite document."
                }

                val campsiteData = mapOf(
                    "ownerID" to ownerId,
                    "name" to name,
                    "location" to location,
                    "description" to description,
                    "maxOccupancy" to maxOccupancy,
                    "pricePerNight" to pricePerNight,
                    "tags" to tags,
                    "rules" to rules,
                    "toggle" to true,
                    "geolocation" to geolocation,
                    "bookingPeriodStart" to startDate,
                    "bookingPeriodEnd" to endDate,
                    "imagePath" to "",
                    "promoImagePaths" to listOf(""),
                    "rulesPolicies" to listOf(""),
                    "rating" to emptyList<Int>(),
                    "averageRating" to null,
                    "compressedImages" to compressedImages,
                    "imageUploadDates" to compressedImages.associate {
                        imageDigest(it) to FieldValue.serverTimestamp()
                    }
                )

                // AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
                // Keep issued numbers reserved even after an administrator removes the campsite.
                firestore.runTransaction { transaction ->
                    repeat(5) {
                        val id = kotlin.random.Random.nextInt(1_000_000_000, Int.MAX_VALUE).toString()
                        val site = connector.db.document(id)
                        val issued = site.collection("identity").document("registration")
                        if (!transaction.get(site).exists() && !transaction.get(issued).exists()) {
                            transaction.set(site, campsiteData + ("id" to id))
                            transaction.set(issued, mapOf("issued" to true))
                            return@runTransaction
                        }
                    }
                    error("Unable to allocate a campsite number. Try again.")
                }
                    .addOnSuccessListener {
                        onSuccess()
                    }
                    .addOnFailureListener { error ->
                        onFailure(error.message ?: "Database operation failed.")
                    }

            } catch (e: Exception) {
                onFailure(
                    "Failed to process campsite images: ${e.message}"
                )
            }
        }
    }

    // AI Citation [AI-55] (Bhav Saluja). Saves edited current and legacy policies as one field.
    // See the team AI Documentation Google Doc.
    /**
     * The following function was generated by OpenAI, ChatGPT,
     * "Update campsite details using multiple Firestore fields",
     * 2026-11-06.
     */
    fun updateCampsiteDetails(
        context: Context,
        campsite: Campsite,
        input: CampsiteFormInput,
        geolocation: GeoPoint,
        startDate: Date,
        endDate: Date,
        imageUris: List<Uri> = emptyList(),
        onSuccess: () -> Unit,
        onFailure: (String) -> Unit
    ) {
        val updatedFields = mutableMapOf<String, Any>(
            "name" to input.name.trim(),
            "location" to input.location.trim(),
            "description" to input.description.trim(),
            "maxOccupancy" to input.maxOccupancy.trim().toInt(),
            "pricePerNight" to input.pricePerNight.trim().toDouble(),
            "tags" to input.tags.split(",")
                .map { it.trim() }
                .filter { it.isNotEmpty() },
            "rules" to input.rules.trim(),
            "rulesPolicies" to emptyList<String>(),
            "toggle" to true,
            "geolocation" to geolocation,
            "bookingPeriodStart" to startDate,
            "bookingPeriodEnd" to endDate
        )

        CoroutineScope(Dispatchers.Main).launch {
            try {
                // Declare outside the if block
                val newCompressedImages = withContext(Dispatchers.IO) {
                    imageUris.map { imageUri ->
                        ImageCompressionUtil.compressImage(
                            context = context,
                            imageUri = imageUri
                        )
                    }
                }

                if (input.maxOccupancy.trim().toInt() != campsite.maxOccupancy ||
                    startDate != campsite.bookingPeriodStart || endDate != campsite.bookingPeriodEnd
                ) {
                    // A trusted transaction checks existing stays when the owner changes availability.
                    val request = mapOf(
                        "id" to campsite.id, "name" to input.name.trim(), "location" to input.location.trim(),
                        "description" to input.description.trim(), "rules" to input.rules.trim(),
                        "tags" to updatedFields.getValue("tags"), "maxOccupancy" to updatedFields.getValue("maxOccupancy"),
                        "pricePerNight" to updatedFields.getValue("pricePerNight"),
                        "latitude" to geolocation.latitude, "longitude" to geolocation.longitude,
                        "start" to startDate.time, "end" to endDate.time, "images" to newCompressedImages
                    )
                    FirebaseFunctions.getInstance(firestore.app).getHttpsCallable("saveCampsiteDetails")
                        .call(request)
                        .addOnSuccessListener { onSuccess() }
                        .addOnFailureListener { onFailure(it.message ?: "Failed to update campsite.") }
                    return@launch
                }
                // A concurrent availability edit must survive an unrelated name or photo change.
                updatedFields.keys.removeAll(setOf("maxOccupancy", "bookingPeriodStart", "bookingPeriodEnd"))
                val reference = connector.db.document(campsite.id)

                firestore.runTransaction { transaction ->
                    val document = transaction.get(reference)

                    check(document.exists()) {
                        "Campsite no longer exists."
                    }

                    val currentImages =
                        (document.get("compressedImages") as? List<*>)
                            ?.filterIsInstance<String>()
                            ?: emptyList()

                    val additions = newCompressedImages.distinct().filterNot { it in currentImages }
                    val updatedImages = currentImages + additions

                    val totalImageBytes = updatedImages.sumOf {
                        it.toByteArray(Charsets.UTF_8).size
                    }

                    require(totalImageBytes <= 700 * 1024) {
                        "Too many images. Please select fewer photos."
                    }

                    val fieldsToUpdate = updatedFields.toMutableMap()

                    // [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
                    if (additions.isNotEmpty()) {
                        fieldsToUpdate["compressedImages"] = updatedImages
                        additions.forEach { image ->
                            fieldsToUpdate["imageUploadDates.${imageDigest(image)}"] = FieldValue.serverTimestamp()
                        }
                    }

                    transaction.update(reference, fieldsToUpdate)

                    true
                }
                    .addOnSuccessListener {
                        onSuccess()
                    }
                    .addOnFailureListener { exception ->
                        onFailure(
                            exception.message ?: "Failed to update campsite."
                        )
                    }

            } catch (e: Exception) {
                onFailure(
                    "Failed to update campsite: ${e.message}"
                )
            }
        }
    }


    /**
     * Removes the campsite through the admin callable and updates related lotteries.
     *
     * @param target Campsite to remove.
     * @param onSuccess Called after Firestore confirms deletion.
     * @param onFailure Called if the campsite or related records cannot be removed.
     */
    fun deleteCampsite(
        target: Campsite,
        onSuccess: () -> Unit = {},
        onFailure: (String) -> Unit = {},
    ) {
        FirebaseFunctions.getInstance(firestore.app)
            .getHttpsCallable("removeRegisteredCampsite")
            .call(mapOf("campsiteId" to target.id))
            .addOnSuccessListener {
                onSuccess()
            }
            .addOnFailureListener {
                onFailure(it.message ?: "Failed to remove campsite.")
            }
    }

    fun removeCompressedImage(
        campsite: Campsite,
        imageIndex: Int,
        expectedImage: String,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit
    ) {
        val reference = connector.db.document(campsite.id)

        firestore.runTransaction { transaction ->
            val document = transaction.get(reference)

            check(document.exists()) {
                "Campsite no longer exists."
            }

            val images = (document.get("compressedImages") as? List<*>)
                ?.filterIsInstance<String>()
                ?: emptyList()

            check(imageIndex in images.indices) {
                "The selected image no longer exists. Refresh the list."
            }

            check(images[imageIndex] == expectedImage) {
                "The selected image has changed. Refresh the list."
            }

            val updatedImages = images.toMutableList()
            updatedImages.removeAt(imageIndex)

            transaction.update(
                reference,
                "compressedImages",
                updatedImages
            )

            true
        }
            .addOnSuccessListener {
                onSuccess()
            }
            .addOnFailureListener(onError)
    }

    /**
     * Retrieves a campsite image URL asynchronously.
     *
     * @param path HTTPS URL or Firebase Storage path of the image.
     * @param onResult Called when the image URL is available.
     * @param onError Called if the image URL cannot be retrieved.
     */
    fun getCampsiteImage(
        path: String,
        onResult: (String) -> Unit,
        onError: (Exception) -> Unit
    ) {
        connector.resourceGetter(path = path, result = onResult, onError = onError)
    }

    /** Retrieves only occupied campsite IDs for the requested stay, without exposing reservation details. */
    internal suspend fun occupiedCampsites(start: Long, end: Long): Set<String> =
        suspendCancellableCoroutine { continuation ->
            FirebaseFunctions.getInstance(firestore.app).getHttpsCallable("listOccupiedCampsites")
                .call(mapOf("start" to start, "end" to end))
                .addOnSuccessListener { result ->
                    val ids = result.data as? List<*>
                    if (ids == null || ids.any { it !is String }) {
                        continuation.resumeWithException(IllegalStateException("Invalid campsite availability."))
                    } else {
                        continuation.resume(ids.filterIsInstance<String>().toSet())
                    }
                }
                .addOnFailureListener { continuation.resumeWithException(it) }
        }

    // AI Citation [AI-21-Bhav]
    // OpenAI, Codex, 2026-11-29. Checks scanned campsite IDs against the server.
    // See Bhav's entry in the team AI Documentation Google Doc.
    /** Reads the current owner for a scanned campsite. A missing document returns null. */
    internal suspend fun scannedCampsiteOwner(id: Int): String? =
        suspendCancellableCoroutine { continuation ->
            firestore.collection("campsite").document(id.toString()).get(Source.SERVER)
                .addOnSuccessListener { snapshot ->
                    continuation.resume(snapshot.get("ownerID") as? String)
                }
                .addOnFailureListener { exception -> continuation.resumeWithException(exception) }
        }

    /**
     * Stops the listener to the Firebase Firestore.
     */
    fun stopListening() {
        campsiteListener?.remove()
        campsiteListener = null
    }

    init {
        campsiteListener = connector.initializeListener(
            localList = campsites,
            decode = { doc -> doc.toObject(Campsite::class.java)?.also { it.id = doc.id } },
            onError = { thrownError ->
                error = thrownError
                isLoading = false
            },
            onSuccess = {
                error = null
                isLoading = false
            }
        )
    }

    /**
     * Removes one selected image and clears every matching reference on this campsite.
     *
     * @param campsite Campsite containing the selected image.
     * @param path Selected image path, kept separate from the mutable campsite fields.
     * @param onSuccess Called after Storage deletion and reference cleanup succeed.
     * @param onError Called if the image is stale, invalid, or cannot be removed.
     */
    fun removeImage(
        campsite: Campsite,
        path: String,
        onSuccess: () -> Unit,
        onError: (Exception) -> Unit,
    ) {
        if (path.isBlank()) {
            onError(IllegalArgumentException("No campsite image exists."))
            return
        }
        val reference = connector.db.document(campsite.id)
        reference
            .get(Source.SERVER)
            .addOnSuccessListener { document ->
                val promotional = document.get("promoImagePaths") as? List<*> ?: emptyList<Any>()
                if (
                    !document.exists() ||
                        (document.getString("imagePath") != path && path !in promotional)
                ) {
                    onError(
                        IllegalStateException(
                            "The selected campsite image has changed. Refresh the list."
                        )
                    )
                    return@addOnSuccessListener
                }
                connector.removeImage(
                    path,
                    storage ?: Firebase.storage,
                    onSuccess = {
                        firestore
                            .runTransaction { transaction ->
                                val current = transaction.get(reference)
                                check(current.exists()) { "Campsite no longer exists." }
                                val updates =
                                    mutableMapOf<String, Any>(
                                        "promoImagePaths" to FieldValue.arrayRemove(path)
                                    )
                                if (current.getString("imagePath") == path) {
                                    updates["imagePath"] = ""
                                }
                                transaction.update(reference, updates)
                                true
                            }
                            .addOnSuccessListener {
                                onSuccess()
                            }
                            .addOnFailureListener(onError)
                    },
                    onError = onError,
                )
            }
            .addOnFailureListener(onError)
    }
}
