// Shares calendar status markers, labels, and accessibility semantics.
package com.example.zephyrcampsites

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.unit.dp

// AI Citation [AI-58]
// OpenAI, Codex, US WF.01.01, 2026-11-29. Gives both booking calendars visible status cues.
// See Bhav's entry in the team AI Documentation Google Doc.
/**
 * Identifies a date by a visible symbol and a readable label.
 *
 * @property label Resource for the legend and the date cell's state description.
 * @property symbol Visible mark shared by the date cell and its legend.
 */
internal enum class CalendarDateStatus(@get:StringRes val label: Int, val symbol: String) {
    AVAILABLE(R.string.status_available, "✓"),
    BOOKED(R.string.calendar_booked, "×"),
    UNAVAILABLE(R.string.status_unavailable, "–"),
    SELECTED(R.string.calendar_selected, "●")
}

/** Draws the date status symbol. The owning cell announces the corresponding label. */
@Composable
internal fun CalendarDateMarker(status: CalendarDateStatus, color: Color = Color.Unspecified) {
    Text(
        text = status.symbol,
        modifier = Modifier.clearAndSetSemantics {},
        color = color,
        style = MaterialTheme.typography.labelSmall
    )
}

/** Explains the symbols displayed directly on the booking dates. */
@Composable
internal fun CalendarDateLegend(vararg statuses: CalendarDateStatus) {
    FlowRow(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterHorizontally),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        for (status in statuses) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                CalendarDateMarker(status)
                Text(stringResource(status.label), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}
