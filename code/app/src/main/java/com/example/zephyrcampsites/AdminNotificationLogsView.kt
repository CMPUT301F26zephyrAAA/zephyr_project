// Hiral - [AI-14] OpenAI ChatGPT Implementing Notification Logs
// Shows notification history, combined filters, and notification details in admin mode.
// OpenAI Codex, 2026-11-28, US 03.08.01. Generated the Compose notification log screen.
package com.example.zephyrcampsites

import android.util.Log
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.GreenDark
import com.google.firebase.functions.FirebaseFunctionsException
import java.text.DateFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

@Composable
internal fun NotificationLogsScreen(accountId: String, onBack: () -> Unit) {
    val model = remember(accountId) { AdminNotificationLogsModel() }
    var logs by remember(model) { mutableStateOf<List<AdminNotificationLog>>(emptyList()) }
    var filters by remember(model) { mutableStateOf(AdminNotificationLogFilters.recent()) }
    var loading by remember(model) { mutableStateOf(true) }
    var error by remember(model) { mutableStateOf<String?>(null) }
    var showFilters by remember(model) { mutableStateOf(false) }
    var selected by remember(model) { mutableStateOf<AdminNotificationLog?>(null) }
    var request by remember(model) { mutableStateOf(0) }
    var nextPage by remember(model) { mutableStateOf<Map<*, *>?>(null) }

    fun search(newFilters: AdminNotificationLogFilters) {
        filters = newFilters
        logs = emptyList()
        nextPage = null
        loading = true
        error = null
        request++
    }

    LaunchedEffect(model, request) {
        val currentRequest = request
        loading = true
        error = null
        model.load(filters, nextPage).addOnCompleteListener { task ->
            if (request != currentRequest) {
                return@addOnCompleteListener
            }
            if (task.isSuccessful) {
                logs = logs + task.result.logs
                nextPage = task.result.next
            } else {
                val code = generateSequence(task.exception as Throwable?) { it.cause }
                    .filterIsInstance<FirebaseFunctionsException>().firstOrNull()?.code
                Log.w("NotificationLogs", "listAdminNotificationLogs failed: $code", task.exception)
                error = when (code) {
                    FirebaseFunctionsException.Code.PERMISSION_DENIED,
                    FirebaseFunctionsException.Code.UNAUTHENTICATED ->
                        "Administrator access is required to view notification logs."
                    FirebaseFunctionsException.Code.NOT_FOUND ->
                        "The notification logs service could not be found."
                    FirebaseFunctionsException.Code.UNAVAILABLE ->
                        "The notification logs service is temporarily unavailable. Try again."
                    FirebaseFunctionsException.Code.FAILED_PRECONDITION ->
                        "The notification search index is being prepared. Try again later."
                    else -> "Unable to load notification logs."
                }
            }
            loading = false
        }
    }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(onClick = onBack) { Text("Back") }
        Text("Notification Logs", style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showFilters = true }) { Text("Filters") }
            if (filters != AdminNotificationLogFilters()) {
                TextButton(onClick = { search(AdminNotificationLogFilters()) }) {
                    Text("Clear filters", color = GreenDark)
                }
            }
        }
        val loadError = error
        when {
            loading -> CircularProgressIndicator()
            loadError != null -> {
                Text(loadError, color = MaterialTheme.colorScheme.error)
                TextButton(onClick = { request++ }) { Text("Retry") }
            }
            logs.isEmpty() -> Text("No matching notification logs.")
            else -> LazyColumn(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(logs, key = { it.key }) { log ->
                    OutlinedCard(
                        onClick = { selected = log },
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(log.message, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text("From ${log.sender} to ${log.recipientLabel}")
                            Text("${log.displayTimestamp()} · ${log.delivery.label}")
                        }
                    }
                }
            }
        }
        if (!loading && loadError == null && nextPage != null) {
            TextButton(onClick = { request++ }) { Text("Load older logs") }
        }
    }
    if (showFilters) {
        NotificationLogFiltersDialog(filters, onDismiss = { showFilters = false }) {
            search(it)
            showFilters = false
        }
    }
    selected?.let { NotificationLogDetails(it) { selected = null } }
}

@Composable
private fun NotificationLogFiltersDialog(
    filters: AdminNotificationLogFilters,
    onDismiss: () -> Unit,
    onApply: (AdminNotificationLogFilters) -> Unit
) {
    var draft by remember { mutableStateOf(filters) }
    var chooseStatus by remember { mutableStateOf(false) }
    var chooseDates by remember { mutableStateOf(false) }
    var chooseSender by remember { mutableStateOf<Boolean?>(null) }
    chooseSender?.let { sender ->
        NotificationLogAccountPicker(sender, onBack = { chooseSender = null }) { account ->
            draft = if (sender) draft.copy(sender = account) else draft.copy(recipient = account)
            chooseSender = null
        }
        return
    }
    // The calendar returns UTC midnight. Preserve the selected day for local-time filtering.
    val dateFormat = remember {
        SimpleDateFormat("yyyy-MM-dd", Locale.ROOT).apply {
            timeZone = TimeZone.getTimeZone("UTC")
        }
    }
    if (chooseDates) {
        CampsiteAvailabilityView(
            onSave = { start, end ->
                draft = draft.copy(from = dateFormat.format(start), through = dateFormat.format(end))
                chooseDates = false
            },
            onBack = { chooseDates = false },
            initialStartDate = draft.from.takeIf { it.isNotBlank() }?.let { dateFormat.parse(it) },
            initialEndDate = draft.through.takeIf { it.isNotBlank() }?.let { dateFormat.parse(it) },
            allowSameDay = true
        )
        return
    }
    val error = draft.dateError
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter notifications") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedButton(onClick = { chooseSender = true }) {
                    Text(draft.sender?.let { "Sender: ${it.name}" } ?: "Any sender")
                }
                OutlinedButton(onClick = { chooseSender = false }) {
                    Text(draft.recipient?.let { "Recipient: ${it.name}" } ?: "Any recipient")
                }
                OutlinedButton(onClick = { chooseDates = true }) {
                    Text(
                        if (draft.from.isBlank() && draft.through.isBlank()) {
                            "Select date range"
                        } else {
                            if (draft.through.isBlank()) "From ${draft.from}"
                            else "${draft.from} - ${draft.through}"
                        }
                    )
                }
                if (draft.from.isNotBlank() || draft.through.isNotBlank()) {
                    TextButton(onClick = { draft = draft.copy(from = "", through = "") }) {
                        Text("Clear dates")
                    }
                }
                Box {
                    OutlinedButton(onClick = { chooseStatus = true }) {
                        Text(draft.delivery?.label ?: "Any delivery status")
                    }
                    DropdownMenu(expanded = chooseStatus, onDismissRequest = { chooseStatus = false }) {
                        (listOf(null) + NotificationDelivery.entries).forEach { status ->
                            DropdownMenuItem(
                                text = { Text(status?.label ?: "Any delivery status") },
                                onClick = {
                                    draft = draft.copy(delivery = status)
                                    chooseStatus = false
                                }
                            )
                        }
                    }
                }
                if (error != null) {
                    Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(enabled = error == null, onClick = { onApply(draft) }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )
}

@Composable
private fun NotificationLogAccountPicker(
    sender: Boolean,
    onBack: () -> Unit,
    onSelect: (NotificationLogAccount?) -> Unit
) {
    val model = remember { AccountsModel() }
    var accounts by remember { mutableStateOf<List<Account>>(emptyList()) }
    var loading by remember { mutableStateOf(true) }
    var failed by remember { mutableStateOf(false) }
    var query by remember { mutableStateOf("") }
    DisposableEffect(model) {
        val listener = model.observeAccounts(
            onSuccess = {
                accounts = it
                loading = false
                failed = false
            },
            onError = {
                loading = false
                failed = true
            }
        )
        onDispose { listener.remove() }
    }
    val choices = remember(accounts, query, sender) {
        val profiles = accounts.filter { it.id.isNotBlank() }.map {
            NotificationLogAccount(it.id, it.name.ifBlank { "Unnamed User" })
        }.sortedBy { it.name.lowercase(Locale.ROOT) }
        val candidates = if (sender) listOf(NotificationLogAccount("system", "System")) + profiles
        else profiles
        candidates.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    AlertDialog(
        onDismissRequest = onBack,
        title = { Text(if (sender) "Choose sender" else "Choose recipient") },
        text = {
            Column {
                OutlinedTextField(
                    value = query,
                    onValueChange = { query = it },
                    label = { Text("Search by name") },
                    singleLine = true
                )
                if (loading) Text("Loading profiles…")
                if (failed) Text("Unable to load profiles.")
                LazyColumn(Modifier.heightIn(max = 240.dp)) {
                    items(choices, key = { it.id }) { account ->
                        TextButton(onClick = { onSelect(account) }) { Text(account.name) }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onSelect(null) }) { Text("Any account") } },
        dismissButton = { TextButton(onClick = onBack) { Text("Back") } }
    )
}

@Composable
private fun NotificationLogDetails(log: AdminNotificationLog, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Notification details") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(log.message)
                Text("Sender: ${log.sender}")
                Text("Recipient: ${log.recipientLabel}")
                Text("Timestamp: ${log.displayTimestamp()}")
                Text("Delivery status: ${log.delivery.label}")
                Text("Channel: ${log.channel}")
                log.lotteryName?.let { Text("Lottery: $it") }
                log.lotteryId?.let { Text("Lottery ID: $it") }
                log.campsiteId?.let { Text("Campsite ID: $it") }
                log.reservationId?.let { Text("Reservation ID: $it") }
                log.failure?.let { Text("Reason: $it") }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

private fun AdminNotificationLog.displayTimestamp(): String =
    sentAtMillis?.let { DateFormat.getDateTimeInstance().format(Date(it)) } ?: "Unknown time"
