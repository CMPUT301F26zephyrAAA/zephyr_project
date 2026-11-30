// Exercises entrant search against the production controller and a local campsite list.
// AI Citation [AI-22-Bhav]. See the team AI Documentation Google Doc.
package com.example.zephyrcampsites

import androidx.compose.runtime.mutableStateListOf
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
