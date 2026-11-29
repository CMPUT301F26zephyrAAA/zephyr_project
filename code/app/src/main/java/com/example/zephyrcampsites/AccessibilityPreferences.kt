// Persists the device-wide display preference used by every app role.
package com.example.zephyrcampsites

import android.content.SharedPreferences
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Persists the app palette preference.
// See Bhav's entry in the team AI Documentation Google Doc.
/**
 * Stores Accessibility Mode locally and exposes the current value to Compose.
 *
 * @param preferences Device preferences used to restore the chosen palette.
 */
internal class AccessibilityPreferences(private val preferences: SharedPreferences) {
    /** Whether the accessibility palette is enabled on this device. */
    var enabled by mutableStateOf(preferences.getBoolean(ACCESSIBILITY_MODE_KEY, false))
        private set

    /**
     * Applies the palette immediately and remembers the choice for the next launch.
     *
     * @param enabled Whether to use the accessibility palette.
     */
    fun setAccessibilityMode(enabled: Boolean) {
        this.enabled = enabled
        preferences.edit().putBoolean(ACCESSIBILITY_MODE_KEY, enabled).apply()
    }

    private companion object {
        const val ACCESSIBILITY_MODE_KEY = "accessibilityMode"
    }
}
