package com.example.zephyrcampsites

import androidx.compose.ui.test.assert
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.test.ext.junit.runners.AndroidJUnit4

import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.android.gms.location.LocationServices
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

import org.junit.Rule

@RunWith(AndroidJUnit4::class)
class CampsiteSummaryViewTest {
    @get:Rule
    val composeTestRule = createComposeRule()

    private val opened = mutableListOf<Int>()

    @Before
    fun showBrowseScreen() {
        composeTestRule.setContent {
            val context = LocalContext.current
            val locationClient = remember { LocationServices.getFusedLocationProviderClient(context) }
            val summary = remember { CampsiteSummaryView() }
            ZephyrCampsitesTheme {
                summary.SummaryView(
                    onClick = null,
                    openDetail = { opened.add(it) },
                    searchHandler = { filter -> listOf(
                        Campsite("1").apply { name = "Pine Lake" },
                        Campsite("2").apply { name = "Willow Creek" }
                    ).filter { it.name.contains(filter.searchString, ignoreCase = true) } },
                    filterPage = {},
                    imageLoader = { _, loaded -> loaded(null) },
                    locationClient = locationClient,
                    onViewChanged = null
                )
            }
        }
    }

    @Test
    fun searchUpdatesCountAndExplainsEmptyResults() {
        composeTestRule.onNodeWithText("2 campsites found").assertExists()
        val search = composeTestRule.onNodeWithTag("CampsiteSearch")
        search.performTextInput("Pine")
        composeTestRule.onNodeWithText("1 campsite found").assertExists()
        composeTestRule.onNodeWithText("No ratings yet").assertExists()
        search.performTextInput(" missing")
        composeTestRule.onNodeWithText("0 campsites found.", substring = true).assertExists()
        search.performTextClearance()
        composeTestRule.onNodeWithText("2 campsites found").assertExists()
    }

    @Test
    fun openFilter() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithText("Choose maximum distance for campsite: ").assertExists()
        composeTestRule.onNodeWithText("Click to select dates you want to stay...").assertExists()
        composeTestRule.onNodeWithText("Enter amount of guests (max: 10)").assertExists()
        composeTestRule.onNodeWithText("Reset filters").assertExists()
    }

    @Test
    fun verifyFilterPersistence_guestsLimitTest() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("GuestsEntry").performTextInput("10")
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").assertExists()
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
    }

    @Test
    fun guestsLimitTestFail() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("GuestsEntry").performTextInput("11")
        composeTestRule.onNodeWithText("Max guests exceeded!").assertExists()
        composeTestRule.onNodeWithText("Dismiss").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
    }

    @Test
    fun verifyGuestsTextFieldFilter_mixLetter() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("GuestsEntry").performTextInput("ajdk10ajkd")
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").assertExists()
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
    }

    @Test
    fun verifyGuestsTextFieldFilter_mixSpace() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("GuestsEntry").performTextInput(" 1   0 ")
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("GuestsEntry").assertExists()
        composeTestRule.onNodeWithTag("GuestsEntry").assert(hasText("10"))
    }

    @Test
    fun calendarAcceptsSameDay() {
        openCalendar()
        selectDay(8)
        selectDay(8)
        composeTestRule.onNodeWithTag("DateSelectConfirm").performClick()
        composeTestRule.onNodeWithText("Current selected date:", substring = true).assertExists()
    }

    @Test
    fun calendarAcceptsForwardRange() {
        openCalendar()
        selectDay(8)
        selectDay(10)
        composeTestRule.onNodeWithTag("DateSelectConfirm").performClick()
        composeTestRule.onNodeWithText("Current selected date:", substring = true).assertExists()
    }

    @Test
    fun calendarRestartsRangeWhenEndIsBeforeStart() {
        openCalendar()
        selectDay(10)
        selectDay(8)
        selectDay(11)
        composeTestRule.onNodeWithTag("DateSelectConfirm").performClick()
        composeTestRule.onNodeWithText("Current selected date:", substring = true).assertExists()
    }

    @Test
    fun rowsOpenTheirMatchingCampsites() {
        composeTestRule.onNodeWithTag("CampsiteDetails1").performClick()
        composeTestRule.onNodeWithTag("CampsiteDetails2").performClick()
        composeTestRule.runOnIdle { assertEquals(listOf(1, 2), opened) }
    }

    private fun openCalendar() {
        composeTestRule.onNodeWithTag("FilterButton").performClick()
        composeTestRule.onNodeWithTag("DateSelectButton").performScrollTo().performClick()
    }

    private fun selectDay(day: Int) {
        val date = Calendar.getInstance().apply { set(Calendar.DAY_OF_MONTH, day) }.time
        val label = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.getDefault()).format(date)
        composeTestRule.onNode(
            hasClickAction() and
                (hasText(label, substring = true) or hasContentDescription(label, substring = true))
        ).performScrollTo().performClick()
    }
}
