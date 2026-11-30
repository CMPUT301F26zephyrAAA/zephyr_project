// Hiral - [AI-09] OpenAI ChatGPT Implement lottery list edits
// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Shows an owner's lottery listings by registration status.
package com.example.zephyrcampsites

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import kotlinx.coroutines.delay

@Composable
internal fun OwnerLotteriesView(
    accountId: String,
    lotteries: List<Lottery>,
    canCreateLottery: Boolean,
    isLoading: Boolean = false,
    loadFailed: Boolean = false,
    onBack: () -> Unit,
    onCreateLottery: () -> Unit,
    onOpenLottery: (String) -> Unit,
    onCreateSharedLottery: (() -> Unit)? = null,
    onOpenInvitations: (() -> Unit)? = null
) {
    var showPast by rememberSaveable(accountId) { mutableStateOf(false) }
    val registrationTimes = lotteries.flatMap { listOf(it.registrationStart, it.registrationEnd) }
    val now by produceState(System.currentTimeMillis(), registrationTimes) {
        value = System.currentTimeMillis()
        for (time in registrationTimes.distinct().sorted()) {
            if (time > value) {
                delay((time - System.currentTimeMillis()).coerceAtLeast(0))
                value = System.currentTimeMillis()
            }
        }
    }
    val matchingLotteries = lotteries.filter { (it.registrationEnd <= now) == showPast }
    val visibleLotteries = if (showPast) {
        matchingLotteries.sortedByDescending { it.registrationEnd }
    } else {
        matchingLotteries.sortedBy { it.registrationEnd }
    }

    LotteryListScreen(
        title = "My Lotteries",
        onBack = onBack,
        onCreateLottery = onCreateLottery,
        canCreateLottery = canCreateLottery,
        onCreateSharedLottery = onCreateSharedLottery,
        footer = {
            onOpenInvitations?.let { open ->
                LotteryListAction(
                    label = "Shared Lottery Invitations",
                    onClick = open,
                    modifier = Modifier.align(Alignment.End)
                )
            }
        },
        header = {
            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp)
            ) {
                listOf("Active", "Past").forEachIndexed { index, label ->
                    val pastTab = index == 1
                    SegmentedButton(
                        selected = showPast == pastTab,
                        onClick = { showPast = pastTab },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = 2,
                            baseShape = RoundedCornerShape(8.dp)
                        ),
                        colors = SegmentedButtonDefaults.colors(
                            activeContainerColor = accessibilityColor(Color.White, MaterialTheme.colorScheme.primaryContainer),
                            activeContentColor = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onPrimaryContainer),
                            inactiveContainerColor = accessibilityColor(Color(0xFFDEDEDE), MaterialTheme.colorScheme.surfaceVariant),
                            inactiveContentColor = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurfaceVariant)
                        )
                    ) {
                        Text(label)
                    }
                }
            }
        }
    ) {
        if (isLoading || loadFailed || visibleLotteries.isEmpty()) {
            item {
                Text(
                    text = when {
                        loadFailed -> "Unable to load lotteries."
                        isLoading -> "Loading lotteries…"
                        showPast -> "No past lotteries."
                        else -> "No active lotteries."
                    },
                    modifier = Modifier.padding(12.dp)
                )
            }
        }
        items(if (isLoading || loadFailed) emptyList() else visibleLotteries, key = { it.id }) { lottery ->
            val status = when {
                lottery.drawCompleted -> "Winners drawn"
                now >= lottery.registrationEnd -> "Closed"
                now < lottery.registrationStart -> "Registration upcoming"
                else -> "Registration open"
            }
            LotteryStatusCard(lottery.lotteryName, status) { onOpenLottery(lottery.id) }
        }
    }
}

@Composable
internal fun LotteryStatusCard(
    name: String,
    status: String,
    containerColor: Color = MaterialTheme.colorScheme.surface,
    contentColor: Color = MaterialTheme.colorScheme.onSurface,
    onClick: (() -> Unit)? = null
) {
    Surface(
        modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp),
        shape = RoundedCornerShape(4.dp),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline)
    ) {
        Box(
            modifier = Modifier.fillMaxWidth().heightIn(min = 68.dp)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(
                start = 14.dp,
                top = 9.dp,
                end = 10.dp,
                bottom = 6.dp
            )
        ) {
            Column(modifier = Modifier.padding(end = 32.dp)) {
                Text(name, style = MaterialTheme.typography.titleSmall)
                Text(status, style = MaterialTheme.typography.labelSmall)
            }
            if (onClick != null) {
                Icon(
                    imageVector = Icons.AutoMirrored.Filled.ArrowForward,
                    contentDescription = null,
                    modifier = Modifier.align(Alignment.BottomEnd)
                )
            }
        }
    }
}
