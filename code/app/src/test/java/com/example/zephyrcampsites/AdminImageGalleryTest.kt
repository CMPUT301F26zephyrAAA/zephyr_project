// [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
// Checks image category filtering and the image identity sent to moderation.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AdminImageGalleryTest {
    private val profile = AdminImage("user", "Taylor", "image data", "profile", true)
    private val primary = AdminImage("site", "Pine Ridge", "/campsites/site/main", "campsite")
    private val promotion = primary.copy(path = "/campsites/site/promo")
    private val images = listOf(profile, primary, promotion)

    @Test
    fun categoriesIncludePromotionalImagesInCampsitesAndAll() {
        assertEquals(images, images.filter(AdminImageTab.ALL::includes))
        assertEquals(listOf(primary, promotion), images.filter(AdminImageTab.CAMPSITES::includes))
        assertEquals(listOf(profile), images.filter(AdminImageTab.PROFILES::includes))
    }

    @Test
    fun matchingUsesTheParentAndImageContentInsteadOfItsListPosition() {
        assertTrue(profile.matches(profile.copy(imageIndex = 2)))
        assertFalse(profile.matches(profile.copy(ownerId = "different")))
        assertFalse(profile.matches(profile.copy(path = "replacement")))
        assertFalse(profile.matches(profile.copy(isCompressed = false)))
        assertFalse(profile.matches(null))
    }

    @Test
    fun imageDigestMatchesTheServerSha256Format() {
        assertEquals(
            "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad",
            imageDigest("abc"),
        )
    }
}
