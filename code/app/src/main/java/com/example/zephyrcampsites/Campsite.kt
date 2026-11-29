package com.example.zephyrcampsites

import com.google.firebase.firestore.GeoPoint
import java.util.Date

/**
 * Data class for an individual campsite.
 *
 * No methods, only data holder. ID is given to create, and everything is var so owners can modify.
 *
 * @param id the campsite id to assign to this instance.
 * @property pricePerNight Nightly price in Canadian dollars, or null if not supplied.
 * @property averageRating Stored average updated when an entrant submits or replaces a rating.
 */
data class Campsite (override val id: String = "0") : DataHolder(id) {
    override var name: String = ""
    var location: String = ""
    var description: String = ""
    var maxOccupancy: Int = 0
    var geolocation: GeoPoint = GeoPoint(0.0, 0.0) // type is placeholder with (latitude, longitude), could look at https://developers.google.com/codelabs/maps-platform/maps-platform-101-android
    var imagePath: String = ""
    var tags: List<String> = listOf("")
    var ownerID: String = ""
    var bookingPeriodStart: Date = Date(1) // The date range set by the campsite owner during which entrants can reserve the campsite for their stay.
    var bookingPeriodEnd: Date = Date(1793723395) // The date range set by the campsite owner during which entrants can reserve the campsite for their stay.
    var rating: MutableList<Int> = mutableListOf()
    var averageRating: Double? = null
    var rulesPolicies: List<String> = listOf("")
    var promoImagePaths: List<String> = listOf("")
    var compressedImages: List<String> = emptyList()
    var imageUploadDates: Map<String, Date> = emptyMap()
    var pricePerNight: Double? = null
    var rules: String = "" //holds up the Rules & Cancellation policy for registering a campsite
    var toggle: Boolean = false // holds the switch for "Entrants must accept rules before reserving"
}
