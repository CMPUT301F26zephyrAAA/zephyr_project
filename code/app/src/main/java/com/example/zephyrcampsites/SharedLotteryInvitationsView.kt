// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Shows the signed-in campsite owner's invitations and sends their decisions.
// OpenAI Codex, US 02.04.08 invitation screen, 2026-11-29.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay

@Composable
internal fun SharedLotteryInvitationsView(
    accountId: String,
    campsites: List<Campsite>,
    model: LotteryModel,
    onBack: () -> Unit
) {
    var invitations by remember(accountId) {
        mutableStateOf<List<SharedLotteryInvitation>>(emptyList())
    }
    var loading by remember(accountId) { mutableStateOf(true) }
    var responding by remember(accountId) { mutableStateOf(false) }
    var error by remember(accountId) { mutableStateOf<String?>(null) }
    val formatter = remember {
        SimpleDateFormat("MMM d, yyyy HH:mm z", Locale.CANADA).apply {
            timeZone = TimeZone.getTimeZone("America/Edmonton")
        }
    }

    fun refresh() {
        loading = true
        error = null
        model.listSharedLotteryInvitations(
            onSuccess = {
                invitations = it
                loading = false
            },
            onFailure = {
                error = it.message ?: "Unable to load invitations."
                loading = false
            }
        )
    }

    fun respond(invitation: SharedLotteryInvitation, accept: Boolean) {
        responding = true
        error = null
        model.respondToSharedLotteryInvitation(
            invitationId = invitation.id,
            accept = accept,
            onSuccess = {
                invitations = invitations.map {
                    if (it.id == invitation.id) {
                        it.copy(status = if (accept) "ACCEPTED" else "DECLINED")
                    } else {
                        it
                    }
                }
                responding = false
            },
            onFailure = {
                error = it.message ?: "Unable to respond to the invitation."
                responding = false
            }
        )
    }

    LaunchedEffect(accountId) { refresh() }

    LotteryListScreen(
        title = "Shared Lottery Invitations",
        onBack = onBack,
        header = {
            LotteryListAction(
                label = "Refresh",
                onClick = ::refresh,
                enabled = !loading && !responding
            )
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
    ) {
        if (loading || (invitations.isEmpty() && error == null)) {
            item {
                Text(if (loading) "Loading invitations…" else "No shared lottery invitations.")
            }
        }
        items(invitations, key = { it.id }) { invitation ->
            val expired by produceState(false, invitation.registrationStart) {
                delay((invitation.registrationStart - System.currentTimeMillis()).coerceAtLeast(0))
                value = true
            }
            val status = if (expired && invitation.status == "PENDING") {
                "EXPIRED"
            } else {
                invitation.status
            }
            val siteName = campsites.firstOrNull { it.id == invitation.campsiteId }?.name
            Column(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text(invitation.lotteryName, style = MaterialTheme.typography.titleMedium)
                Text(siteName ?: "Campsite unavailable")
                Text(
                    "Booking: ${formatter.format(Date(invitation.bookingStart))} – " +
                        formatter.format(Date(invitation.bookingEnd))
                )
                Text(
                    when (status) {
                        "ACCEPTED" -> "Accepted"
                        "DECLINED" -> "Declined"
                        "EXPIRED" -> "Expired"
                        else -> "Awaiting your response"
                    }
                )
                if (status == "PENDING") {
                    Text("Respond before ${formatter.format(Date(invitation.registrationStart))}")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { respond(invitation, true) }, enabled = !loading && !responding) {
                            Text("Accept")
                        }
                        OutlinedButton(
                            onClick = { respond(invitation, false) },
                            enabled = !loading && !responding
                        ) {
                            Text("Decline")
                        }
                    }
                }
            }
        }
    }
}
