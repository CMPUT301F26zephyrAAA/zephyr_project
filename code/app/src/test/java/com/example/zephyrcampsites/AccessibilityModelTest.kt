// AI Citation [AI-47]
// Anthropic, Claude Code assisted with the WF.01.04 Accessibility Mode model tests.
// AI usage and citation documented in the team AI Documentation.
package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Checks the Accessibility Mode default and how the choice is saved. */
class AccessibilityModelTest {
    /** Keeps the choice in memory and records each save. */
    private class FakeStore(private var saved: Boolean?) : AccessibilityPreferenceStore {
        val saves = mutableListOf<Boolean>()

        override fun load(): Boolean = saved ?: false

        override fun save(enabled: Boolean) {
            saved = enabled
            saves.add(enabled)
        }
    }

    @Test
    fun accessibilityModeIsOffForAFirstTimeUser() {
        val model = AccessibilityModel(FakeStore(saved = null))

        assertFalse(model.enabled)
    }

    @Test
    fun turningItOnAndOffSavesEachChoice() {
        val store = FakeStore(saved = null)
        val model = AccessibilityModel(store)

        model.updateEnabled(true)
        assertTrue(model.enabled)
        model.updateEnabled(false)
        assertFalse(model.enabled)

        assertEquals(listOf(true, false), store.saves)
    }

    @Test
    fun aSavedChoiceIsLoadedWhenTheAppStarts() {
        assertTrue(AccessibilityModel(FakeStore(saved = true)).enabled)
        assertFalse(AccessibilityModel(FakeStore(saved = false)).enabled)
    }
}
