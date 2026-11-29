// [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
// Defines uploaded image references and gallery categories.
package com.example.zephyrcampsites

import java.security.MessageDigest
import java.util.Date

/** Holds the selected parent record and image path used by administrative image removal. */
data class AdminImage(
    val ownerId: String,
    val ownerName: String,
    val path: String,
    val type: String,
    val isCompressed: Boolean = false,
    val imageIndex: Int = -1,
    val uploadedAt: Date? = null,
    val storageGeneration: String? = null,
)

internal enum class AdminImageTab(val label: String, private val type: String?) {
    ALL("All", null),
    CAMPSITES("Campsites", "campsite"),
    PROFILES("Profiles", "profile");

    fun includes(image: AdminImage): Boolean = type == null || image.type == type
}

internal fun AdminImage.matches(other: AdminImage?): Boolean =
    other != null && type == other.type && ownerId == other.ownerId &&
        path == other.path && isCompressed == other.isCompressed

internal fun imageDigest(value: String): String =
    MessageDigest.getInstance("SHA-256")
        .digest(value.toByteArray(Charsets.UTF_8))
        .joinToString("") { "%02x".format(it) }

