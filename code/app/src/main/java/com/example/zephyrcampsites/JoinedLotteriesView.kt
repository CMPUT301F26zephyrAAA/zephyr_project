// Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
// Lists an entrant's joined lotteries in My Trips.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.material3.MaterialTheme
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import kotlinx.coroutines.delay

@Composable
internal fun JoinedLotteriesView(
    accountId: String,
    waitingListModel: WaitingListModel,
    lotteryModel: LotteryModel,
    campsiteForId: (String) -> Campsite?,
    onOpenCampsite: (Int) -> Unit
) {
    var joinedIds by remember(accountId) { mutableStateOf<Set<String>?>(null) }
    var failed by remember(accountId) { mutableStateOf(false) }
    var selectedLotteryId by rememberSaveable(accountId) { mutableStateOf<String?>(null) }
    var retry by remember(accountId) { mutableIntStateOf(0) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }

    DisposableEffect(accountId, waitingListModel, retry) {
        val listener = waitingListModel.observeJoinedLotteryIds(
            accountId,
            onResult = {
                joinedIds = it
                failed = false
            },
            onError = { failed = true }
        )
        onDispose { listener.remove() }
    }

    val lotteries = joinedLotteriesInDisplayOrder(lotteryModel.lotteries, joinedIds.orEmpty(), now)
    LaunchedEffect(lotteries, now) {
        val nextBoundary = lotteries.flatMap { listOf(it.registrationStart, it.registrationEnd) }
            .filter { it > now }.minOrNull()
        if (nextBoundary != null) {
            delay((nextBoundary - System.currentTimeMillis()).coerceAtLeast(1L))
            now = System.currentTimeMillis()
        }
    }

    when {
        failed -> CenteredLotteriesContent {
            Button(onClick = {
                failed = false
                retry++
            }) {
                Text("Could not load joined lotteries. Retry")
            }
        }
        lotteryModel.loadFailed -> CenteredLotteriesContent {
            Text("Could not load lottery details.")
        }
        joinedIds == null || lotteryModel.isLoading -> CenteredLotteriesContent {
            CircularProgressIndicator()
        }
        lotteries.isEmpty() -> CenteredLotteriesContent {
            Text("No joined lotteries.")
        }
        else -> LazyColumn(contentPadding = PaddingValues(horizontal = 18.dp, vertical = 16.dp)) {
            items(lotteries, key = { it.id }) { lottery ->
                val status = when {
                    lottery.isRegistrationOpen(now) -> "Open"
                    now < lottery.registrationStart && !lottery.drawCompleted &&
                        lottery.drawStatus == "PENDING" -> "Upcoming"
                    else -> "Closed"
                }
                LotteryStatusCard(
                    name = lottery.lotteryName,
                    status = status,
                    containerColor = accessibilityColor(Color(0xFFF4F4F4), MaterialTheme.colorScheme.surfaceContainerLow),
                    contentColor = accessibilityColor(Color.Black, MaterialTheme.colorScheme.onSurface),
                    onClick = { selectedLotteryId = lottery.id }
                )
            }
        }
    }

    lotteries.firstOrNull { it.id == selectedLotteryId }?.let { lottery ->
        val campsites = lottery.participatingCampsiteIds().distinct().mapNotNull(campsiteForId)
            .filter { it.id.toIntOrNull() != null }

        AlertDialog(
            onDismissRequest = { selectedLotteryId = null },
            title = { Text("Select a campsite") },
            text = {
                if (campsites.isEmpty()) {
                    Text("No campsites are available for this lottery.")
                } else {
                    LazyColumn(modifier = Modifier.fillMaxWidth().heightIn(max = 320.dp)) {
                        items(campsites, key = { it.id }) { campsite ->
                            TextButton(
                                modifier = Modifier.fillMaxWidth(),
                                onClick = {
                                    selectedLotteryId = null
                                    onOpenCampsite(campsite.id.toInt())
                                }
                            ) {
                                Text(campsite.name.ifBlank { "Campsite ${campsite.id}" })
                            }
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { selectedLotteryId = null }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun CenteredLotteriesContent(content: @Composable () -> Unit) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { content() }
}

private fun Lottery.isRegistrationOpen(now: Long): Boolean =
    now >= registrationStart && now < registrationEnd && !drawCompleted &&
        drawStatus != "PROCESSING" && drawStatus != "COMPLETED"

/** Sorts joined lotteries by registration state, then latest registration start. */
internal fun joinedLotteriesInDisplayOrder(
    lotteries: List<Lottery>,
    joinedIds: Set<String>,
    now: Long
): List<Lottery> = lotteries.filter { it.id in joinedIds }.sortedWith(
    compareByDescending<Lottery> { it.isRegistrationOpen(now) }
        .thenByDescending { it.registrationStart }
        .thenBy { it.id }
)

