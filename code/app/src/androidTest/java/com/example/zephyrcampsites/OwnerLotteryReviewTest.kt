// Exercises the owner lottery list and edit form through their Compose controls.
package com.example.zephyrcampsites

import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.isToggleable
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class OwnerLotteryReviewTest {
    @get:Rule
    val compose = createComposeRule()

    @Test
    fun switchingTabsShowsOnlyTheMatchingLotteries() {
        val now = System.currentTimeMillis()
        val active = lottery("active", now - 60_000, now + 60_000)
        val past = lottery("past", now - 120_000, now - 60_000)
        compose.setContent {
            OwnerLotteriesView("owner", listOf(past, active), true,
                onBack = {}, onCreateLottery = {}, onOpenLottery = {})
        }

        compose.onNodeWithText("active").assertExists()
        compose.onNodeWithText("past").assertDoesNotExist()
        compose.onNodeWithText("Past", ignoreCase = false).performClick()
        compose.onNodeWithText("past").assertExists()
        compose.onNodeWithText("active").assertDoesNotExist()
    }

    @Test
    fun editingAnUpcomingLotterySubmitsTheChangedName() {
        val now = System.currentTimeMillis()
        val upcoming = lottery("upcoming", now + 60_000, now + 120_000)
        var submitted: Lottery? = null
        var confirmed = false
        compose.setContent {
            LotteryEditForm(upcoming, emptyList(), { confirmed = true }, {}) { draft, success, _ ->
                submitted = draft
                success()
            }
        }

        compose.onNodeWithTag("lotteryEdit.lotteryName").performTextReplacement("Renamed lottery")
        compose.onNodeWithText("SAVE").performScrollTo().performClick()
        compose.runOnIdle {
            assertEquals("Renamed lottery", submitted?.lotteryName)
            assertEquals(upcoming.registrationStart, submitted?.registrationStart)
            assertEquals(listOf("1"), submitted?.campsiteIds)
            assertEquals(true, confirmed)
        }
    }

    @Test
    fun registrationLocksRulesWhileNameAndSaveStayEnabled() {
        val now = System.currentTimeMillis()
        val open = lottery("open", now - 60_000, now + 60_000)
        compose.setContent {
            LotteryEditForm(open, emptyList(), {}, {}) { _, _, _ -> }
        }
        compose.onNodeWithTag("lotteryEdit.lotteryName").assertIsEnabled()
        for (field in listOf("registrationStart", "bookingStart", "numberOfWinners", "waitlistCapacity")) {
            compose.onNodeWithTag("lotteryEdit.$field").assertIsNotEnabled()
        }
        compose.onNodeWithText("SAVE").assertIsEnabled()
    }

    // AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun openLotteryWithALimitSubmitsTheIncreaseAndPreservesLockedSettings() {
        val now = System.currentTimeMillis()
        val open = lottery("open", now - 60_000, now + 600_000).apply { waitlistCapacity = 8 }
        var submitted: Lottery? = null
        compose.setContent {
            LotteryEditForm(open, listOf(Campsite("1")), {}, {}) { draft, success, _ ->
                submitted = draft
                success()
            }
        }
        compose.onNodeWithText("Registration is open.", substring = true).performScrollTo()
        for (field in listOf("registrationStart", "bookingStart", "numberOfWinners")) {
            compose.onNodeWithTag("lotteryEdit.$field").assertIsNotEnabled()
        }
        compose.onNode(isToggleable()).assertIsNotEnabled()
        compose.onNodeWithTag("lotteryEdit.waitlistCapacity").assertIsEnabled()
            .performScrollTo().performTextReplacement("12")
        compose.onNodeWithText("SAVE").performScrollTo().performClick()
        compose.runOnIdle {
            val draft = checkNotNull(submitted)
            assertEquals(12, draft.waitlistCapacity)
            assertEquals(open.registrationStart, draft.registrationStart)
            assertEquals(open.registrationEnd, draft.registrationEnd)
            assertEquals(open.bookingStart, draft.bookingStart)
            assertEquals(open.bookingEnd, draft.bookingEnd)
            assertEquals(open.numberOfWinners, draft.numberOfWinners)
            assertEquals(listOf("1"), draft.campsiteIds)
        }
    }

    @Test
    fun closedLotteryDisablesNameAndSave() {
        val now = System.currentTimeMillis()
        val closed = lottery("closed", now - 120_000, now - 60_000)
        compose.setContent {
            LotteryEditForm(closed, emptyList(), {}, {}) { _, _, _ -> }
        }
        compose.onNodeWithTag("lotteryEdit.lotteryName").assertIsNotEnabled()
        compose.onNodeWithText("SAVE").assertIsNotEnabled()
        compose.onNodeWithText("Lottery has already finished. Cannot edit details.").assertExists()
    }

    private fun lottery(name: String, start: Long, end: Long) = Lottery(name).apply {
        lotteryName = name
        campsiteId = "1"
        registrationStart = start
        registrationEnd = end
        bookingStart = end + 60_000
        bookingEnd = end + 120_000
    }
}
