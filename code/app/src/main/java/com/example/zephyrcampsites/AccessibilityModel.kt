// AI Citation [AI-47]
// Anthropic, Claude Code assisted with the WF.01.04 Accessibility Mode preference.
// AI usage and citation documented in the team AI Documentation.
// Saves the Accessibility Mode choice for this installation and exposes it as Compose state.
package com.example.zephyrcampsites

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.core.content.edit

/** The app's Accessibility Mode, or null where none is provided, such as in isolated tests. */
val LocalAccessibilityModel = staticCompositionLocalOf<AccessibilityModel?> { null }

/** Reads and writes the saved Accessibility Mode choice. */
interface AccessibilityPreferenceStore {
    /**
     * Loads the saved choice.
     *
     * @return Whether Accessibility Mode is on. False for a first-time user.
     */
    fun load(): Boolean

    /**
     * Saves the choice.
     *
     * @param enabled Whether Accessibility Mode is on.
     */
    fun save(enabled: Boolean)
}

/**
 * Keeps the choice in this installation's shared preferences.
 *
 * It is stored on the device rather than in Firestore, so it applies on the first screen,
 * before sign-in finishes, and needs no network.
 *
 * @param context Any context. The application context is used.
 */
class SharedPreferencesAccessibilityStore(context: Context) : AccessibilityPreferenceStore {
    private val preferences = context.applicationContext
        .getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    override fun load(): Boolean = preferences.getBoolean(KEY_ENABLED, false)

    override fun save(enabled: Boolean) {
        // Written synchronously, so the choice survives the app being closed right away.
        preferences.edit(commit = true) { putBoolean(KEY_ENABLED, enabled) }
    }

    private companion object {
        const val PREFERENCES_NAME = "accessibility"
        const val KEY_ENABLED = "accessibility_mode"
    }
}

/**
 * Holds Accessibility Mode for the whole app.
 *
 * The app reads [enabled] once at the top of the screen tree, so a change applies to every
 * screen immediately and stays the same while navigating.
 *
 * @param store Where the choice is saved.
 * @property enabled Whether Accessibility Mode is on.
 */
class AccessibilityModel(private val store: AccessibilityPreferenceStore) {
    var enabled by mutableStateOf(store.load())
        private set

    /**
     * Turns Accessibility Mode on or off and saves the choice.
     *
     * @param enabled Whether Accessibility Mode should be on.
     */
    fun updateEnabled(enabled: Boolean) {
        store.save(enabled)
        this.enabled = enabled
    }
}
