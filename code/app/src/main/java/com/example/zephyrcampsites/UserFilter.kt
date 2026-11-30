package com.example.zephyrcampsites

import android.location.Location
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import java.util.Date

/**
 * Stores the filters retained by the campsite browser.
 * Everything besides searchString is nullable.
 *
 * @param searchString String to search campsites by, case-insensitive. Should be set to empty string if not searching for anything.
 * @param deviceLocation Queried user device location. Defaults to null.
 * @param distanceLimit Radius in kilometres. Null and Int.MAX_VALUE mean unlimited.
 * @param startDate User set start date for booking date filter, defaults to current date.
 * @param endDate User set end date for booking date filter, defaults to current date.
 * @param guests Amount of guests that user set to filter for, defaults to 1 but can be set to null (unsure if ever needed, or should just reset to 1 always).
 */
class UserFilter(
    var searchString: String = "",
    deviceLocation: Location? = null,
    distanceLimit: Int? = Int.MAX_VALUE,
    var startDate: Date? = null,
    var endDate: Date? = null,
    var guests: Int? = 1
) {
    // AI Citation [AI-27-Bhav]. Refresh browse results when the radius or location changes.
    // See Bhav's entry in the team AI Documentation.
    var deviceLocation by mutableStateOf(deviceLocation)
    var distanceLimit by mutableStateOf(distanceLimit)
    val hasDistanceLimit: Boolean
        get() = distanceLimit != null && distanceLimit != Int.MAX_VALUE

    /**
     * Resets user filter back to default state.
     */
    fun reset() {
        searchString = ""
        deviceLocation = null
        distanceLimit = Int.MAX_VALUE
        startDate = null
        endDate = null
        guests = 1
    }
}
