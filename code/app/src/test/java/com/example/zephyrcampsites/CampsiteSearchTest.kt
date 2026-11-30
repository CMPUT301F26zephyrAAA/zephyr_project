// Exercises entrant search against the production controller and a local campsite list.
// AI Citation [AI-22-Bhav]. See the team AI Documentation.
package com.example.zephyrcampsites

import androidx.compose.runtime.mutableStateListOf
import android.location.Location
import com.google.firebase.firestore.GeoPoint
import java.util.Date
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class CampsiteSearchTest {
    // AI Citation [AI-27-Bhav]. Exercise kilometre boundaries and missing locations.
    // See Bhav's entry in the team AI Documentation.
    @Test
    fun distanceFilterIncludesTheBoundaryAndRequiresBothLocations() {
        val site = Campsite("1").apply {
            maxOccupancy = 1
            geolocation = GeoPoint(53.55, -113.49)
            bookingPeriodEnd = Date(Long.MAX_VALUE)
        }
        val unlocated = Campsite("2").apply {
            maxOccupancy = 1
            bookingPeriodEnd = site.bookingPeriodEnd
        }
        val model = Mockito.mock(CampsiteModel::class.java)
        Mockito.`when`(model.campsites).thenReturn(mutableStateListOf(site, unlocated))
        val controller = CampsiteController(model)
        val filters = UserFilter(distanceLimit = 15)
        assertEquals(emptyList<Campsite>(), controller.search(filters))

        val user = Mockito.mock(Location::class.java)
        filters.deviceLocation = user
        Mockito.`when`(user.distanceTo(Mockito.any(Location::class.java))).thenReturn(15_000f)
        assertEquals(listOf(site), controller.search(filters))
        Mockito.`when`(user.distanceTo(Mockito.any(Location::class.java))).thenReturn(15_001f)
        assertEquals(emptyList<Campsite>(), controller.search(filters))
        filters.distanceLimit = 30
        assertEquals(listOf(site), controller.search(filters))
        filters.reset()
        assertEquals(listOf(site, unlocated), controller.search(filters))
        filters.distanceLimit = null
        assertEquals(listOf(site, unlocated), controller.search(filters))
    }

    @Test
    fun literalLocationOrNameSearchCombinesWithGuestsAndDatesAndResets() {
        val day = 86_400_000L
        val now = System.currentTimeMillis()
        val lake = Campsite("1").apply {
            name = "Lake [North]"
            location = "Foothills"
            maxOccupancy = 4
            bookingPeriodStart = Date(now)
            bookingPeriodEnd = Date(now + 6 * day)
        }
        val expired = Campsite("2").apply {
            name = "Foothills"
            maxOccupancy = 4
            bookingPeriodEnd = Date(now - 2 * day)
        }
        val model = Mockito.mock(CampsiteModel::class.java)
        Mockito.`when`(model.campsites).thenReturn(mutableStateListOf(lake, expired))
        val controller = CampsiteController(model)
        val filter = UserFilter(searchString = "[")
        assertEquals(listOf(lake), controller.search(filter))
        filter.searchString = "FOOTHILL"
        filter.guests = 4
        filter.startDate = Date(now + day)
        filter.endDate = Date(now + 6 * day)
        assertEquals(listOf(lake), controller.search(filter))
        filter.guests = 5
        assertEquals(emptyList<Campsite>(), controller.search(filter))
        filter.guests = 1
        filter.endDate = Date(now + 7 * day)
        assertEquals(emptyList<Campsite>(), controller.search(filter))
        filter.reset()
        assertEquals(listOf(lake), controller.search(filter))
    }
}
