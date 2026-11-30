// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Shared navigation pages and layouts for role-specific screens.
package com.example.zephyrcampsites

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor

@Composable
internal fun TripsScreen(
    onBack: () -> Unit,
    content: LazyListScope.() -> Unit
) {
    LotteryListScreen(title = "Trips", onBack = onBack, content = content)
}

@Composable
internal fun LotteryListScreen(
    title: String,
    onBack: () -> Unit,
    onCreateLottery: (() -> Unit)? = null,
    header: @Composable () -> Unit = {},
    canCreateLottery: Boolean = true,
    onCreateSharedLottery: (() -> Unit)? = null,
    footer: @Composable ColumnScope.() -> Unit = {},
    content: LazyListScope.() -> Unit
) {
    Column(modifier = Modifier.fillMaxSize().padding(16.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            LotteryListAction("Back", onBack)
            if (onCreateLottery != null) {
                if (onCreateSharedLottery == null) {
                    LotteryListAction("Create Lottery", onCreateLottery, enabled = canCreateLottery)
                } else {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        LotteryListAction(
                            label = "Create Lottery",
                            onClick = { expanded = true },
                            enabled = canCreateLottery
                        )
                        AppDropdownMenu(
                            expanded = expanded && canCreateLottery,
                            onDismissRequest = { expanded = false }
                        ) {
                            DropdownMenuItem(
                                text = { Text("Own Lottery") },
                                onClick = {
                                    expanded = false
                                    onCreateLottery()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Shared Lottery") },
                                onClick = {
                                    expanded = false
                                    onCreateSharedLottery()
                                }
                            )
                        }
                    }
                }
            }
        }

        Text(title, style = MaterialTheme.typography.headlineMedium)
        header()
        LazyColumn(modifier = Modifier.weight(1f), content = content)
        footer()
    }
}

/** Renders an action using the owner lottery list button style. */
@Composable
internal fun LotteryListAction(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    modifier: Modifier = Modifier.padding(8.dp),
) {
    TextButton(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier,
        shape = RoundedCornerShape(10.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = whiteLabelActionColor(Color(0xFF2E7D32)),
            contentColor = Color.White
        )
    ) {
        Text(label)
    }
}

@Composable
internal fun LotteryListItem(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(12.dp)
    )
}

@Composable
internal fun NotificationLogsScreen(onBack: () -> Unit) {
    FeaturePage("Notification Logs", onBack, useLotteryBackStyle = true)
}

@Composable
internal fun MakeAdminScreen(onBack: () -> Unit) {
    FeaturePage("Make Admin", onBack, useLotteryBackStyle = true)
}

@Composable
internal fun FeaturePage(
    title: String,
    onBack: () -> Unit,
    useLotteryBackStyle: Boolean = false,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (useLotteryBackStyle) {
            LotteryListAction("Back", onBack)
        } else {
            Button(onClick = onBack) { Text("Back") }
        }
        Text(title, style = MaterialTheme.typography.headlineMedium)
    }
}
