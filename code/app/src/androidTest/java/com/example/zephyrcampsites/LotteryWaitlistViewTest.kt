// Exercises the owner waitlist UI with a controllable live-data source.
package com.example.zephyrcampsites

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import com.example.zephyrcampsites.ui.theme.ZephyrCampsitesTheme
import com.google.firebase.firestore.ListenerRegistration
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test

class LotteryWaitlistViewTest {
    @get:Rule
    val compose = createComposeRule()

    // AI Citation [AI-58] OpenAI, Codex, US WF.01.01, 2026-11-29.
    // Verifies that lottery result labels remain readable in Accessibility Mode.
    // See Bhav's entry in the team AI Documentation Google Doc.
    @Test
    fun rendersEntrantsTotalsDatesStatusesAndBackNavigation() {
        val source = FakeWaitlistSource()
        var backs = 0
        compose.setContent {
            ZephyrCampsitesTheme(accessibilityMode = true) {
                OwnerLotteryWaitlistScreen(
                    lottery = lottery(drawCompleted = true),
                    onBack = { backs++ },
                    model = source
                )
            }
        }

        source.succeed(
            listOf(
                entrant("Alex Winner", "WINNER", 0),
                entrant("Blair Backup", "BACKUP", 2),
                entrant("Casey Declined", "DECLINED", 0)
            )
        )

        compose.onNodeWithText("Total entrants").assertExists()
        compose.onNodeWithText("3").assertExists()
        compose.onNodeWithText("Winners: 1    Backup list: 1").assertExists()
        compose.onNodeWithText("Alex Winner").assertExists()
        compose.onNodeWithText("Blair Backup").assertExists()
        compose.onNodeWithText("Casey Declined").assertExists()
        compose.onAllNodesWithText("Joined:", substring = true).assertCountEquals(3)
        compose.onNodeWithText("Winner").assertExists()
        compose.onNodeWithText("Backup #2").assertExists()
        compose.onNodeWithText("Declined").assertExists()
        compose.onNodeWithText("Back").performClick()

        compose.runOnIdle { assertEquals(1, backs) }
    }

    @Test
    fun winnerBadgeUsesThePaletteAndRestoresItsOriginalColors() {
        val source = FakeWaitlistSource(listOf(entrant("Alex Winner", "WINNER", 0)))
        compose.assertRenderedAccessibilityColors(
            component = compose.onNodeWithText("Winner"),
            defaultColors = { listOf(Color(0xFFDDEEE0), Color.Black) },
            accessibleColors = { listOf(it.primaryContainer, it.onPrimaryContainer) }
        ) {
            OwnerLotteryWaitlistScreen(
                lottery = lottery(drawCompleted = true),
                onBack = {},
                model = source
            )
        }
    }

    @Test
    fun showsEmptyStateAndRetriesAfterCallableFailure() {
        val source = FakeWaitlistSource()
        compose.setContent {
            OwnerLotteryWaitlistScreen(
                lottery = lottery(),
                onBack = {},
                model = source
            )
        }

        source.fail("Offline")
        compose.onNodeWithText("Unable to load the waitlist. Offline").assertExists()
        compose.onNodeWithTag("lotteryWaitlist.retry").performClick()
        source.succeed(emptyList())

        compose.onNodeWithText("No entrants have joined this waitlist yet.").assertExists()
        compose.runOnIdle { assertEquals(2, source.observationCount) }
    }

    @Test
    fun reflectsLaterWaitlistSnapshots() {
        val source = FakeWaitlistSource()
        compose.setContent {
            OwnerLotteryWaitlistScreen(
                lottery = lottery(),
                onBack = {},
                model = source
            )
        }

        source.succeed(listOf(entrant("Before update", "WAITING", 0)))
        compose.onNodeWithText("Before update").assertExists()

        source.succeed(listOf(entrant("After update", "WINNER", 0)))
        compose.onNodeWithText("After update").assertExists()
        compose.onNodeWithText("Before update").assertDoesNotExist()
        compose.onNodeWithText("Winner").assertExists()
    }

    private fun lottery(drawCompleted: Boolean = false) = Lottery("lottery-1").apply {
        lotteryName = "Northern Lights Haven"
        this.drawCompleted = drawCompleted
    }

    private fun entrant(name: String, status: String, backupPosition: Int) = WaitingUser(name).apply {
        this.name = name
        lotteryId = "lottery-1"
        accountId = "auth-$name"
        joinedAt = 1_800_000_000_000L
        drawStatus = status
        this.backupPosition = backupPosition
    }

    private inner class FakeWaitlistSource(
        private val initialEntrants: List<WaitingUser>? = null
    ) : LotteryWaitlistSource {
        private var onSuccess: ((List<WaitingUser>) -> Unit)? = null
        private var onError: ((String) -> Unit)? = null
        var observationCount = 0
            private set

        override fun observeWaitlist(
            lotteryId: String,
            onSuccess: (List<WaitingUser>) -> Unit,
            onError: (String) -> Unit
        ): ListenerRegistration {
            observationCount++
            this.onSuccess = onSuccess
            this.onError = onError
            initialEntrants?.let(onSuccess)
            return object : ListenerRegistration {
                override fun remove() = Unit
            }
        }

        fun succeed(entrants: List<WaitingUser>) {
            compose.runOnIdle { onSuccess?.invoke(entrants) }
        }

        fun fail(message: String) {
            compose.runOnIdle { onError?.invoke(message) }
        }
    }
}
