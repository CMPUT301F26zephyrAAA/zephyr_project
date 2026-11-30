// Sizes the admin gallery and profile filters to the current type scale.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor

// AI Citation [AI-23-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
/** Keeps each filter label intact at large font scales and scrolls when their combined widths overflow. */
@Composable
internal fun AdminFilterTabs(
    labels: List<String>, selected: String, onSelect: (String) -> Unit,
    height: Dp, radius: Dp, border: Color, style: TextStyle,
) {
    val measurer = rememberTextMeasurer()
    val density = LocalDensity.current
    val shape = RoundedCornerShape(radius)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val available = maxWidth - (labels.size - 1).dp
        val minimums = labels.map { label ->
            val pixels = measurer.measure(label, style.copy(fontWeight = FontWeight.Bold)).size.width
            with(density) { pixels.toDp() + 12.dp }.coerceAtLeast(48.dp)
        }
        val total = minimums.fold(0.dp) { sum, item -> sum + item }
        val equalWidth = available / labels.size
        val equalWidthsFit = minimums.all { it <= equalWidth }
        val extra = (available - total).coerceAtLeast(0.dp) / labels.size
        Row(
            Modifier.fillMaxWidth().clip(shape).border(1.dp, border, shape)
                .then(if (total > available) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                .height(IntrinsicSize.Min).selectableGroup(),
        ) {
            labels.forEachIndexed { index, label ->
                if (index > 0) {
                    VerticalDivider(color = border)
                }
                val active = label == selected
                val width = if (equalWidthsFit) equalWidth else minimums[index] + extra
                Box(
                    Modifier.width(width).heightIn(min = height).fillMaxHeight()
                        .background(
                            if (active) {
                                accessibilityColor(Color.White, MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                accessibilityColor(Color(0xFFDEDEDE), MaterialTheme.colorScheme.surfaceVariant)
                            }
                        )
                        .selectable(selected = active, role = Role.Tab) { onSelect(label) },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(label, style = style, softWrap = false,
                        fontWeight = if (active) FontWeight.Bold else FontWeight.Normal,
                        color = accessibilityColor(Color.Black, if (active) MaterialTheme.colorScheme.onPrimaryContainer
                            else MaterialTheme.colorScheme.onSurfaceVariant))
                }
            }
        }
    }
}
