// Renders the administrator's reservation message list, filters, and full message details.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.text.DateFormat
import java.util.Date
import java.util.TimeZone

// AI Citation [AI-52] (Bhav Saluja)
// OpenAI, Codex, November 28, 2026. Implemented the admin log UI and combined filter controls.
// See Bhav's entry in the team's AI Documentation Google Doc.
@Composable
internal fun MessageLogsScreen(accountId: String, onBack: () -> Unit) {
    val controller = remember(accountId) { AdminMessageLogsController(AdminMessageLogsModel()) }
    var filters by remember(controller) { mutableStateOf(AdminMessageLogFilters()) }
    var showFilters by remember(controller) { mutableStateOf(false) }
    var selectedPath by remember(controller) { mutableStateOf<String?>(null) }

    LaunchedEffect(controller) { controller.loadPage() }

    Column(
        modifier = Modifier.fillMaxSize().padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        OutlinedButton(onClick = onBack) { Text("Back") }
        Text("Message Logs", style = MaterialTheme.typography.headlineMedium)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { showFilters = true }) { Text("Filters") }
            if (filters != AdminMessageLogFilters()) {
                TextButton(onClick = {
                    filters = AdminMessageLogFilters()
                    controller.search(filters)
                }) { Text("Clear filters") }
            }
        }

        val error = controller.error
        LazyColumn(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            items(controller.logs, key = { it.path }) { log ->
                OutlinedCard(
                    onClick = { selectedPath = log.path },
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        Text(log.campsiteName.ifBlank { log.campsiteId }, style = MaterialTheme.typography.titleMedium)
                        Text(
                            "${log.senderName.ifBlank { log.senderId }} to " +
                                log.recipientName.ifBlank { log.recipientId },
                            style = MaterialTheme.typography.bodyMedium
                        )
                        Text("Reservation ${log.reservationId}", style = MaterialTheme.typography.bodySmall)
                        Text(messageLogTimestamp(log), style = MaterialTheme.typography.bodySmall)
                        Text(log.text, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
            }

            item {
                when {
                    controller.loading -> CircularProgressIndicator()
                    error != null -> {
                        Text(error, color = MaterialTheme.colorScheme.error)
                        TextButton(onClick = controller::loadPage) { Text("Retry") }
                    }
                    controller.canLoadOlder -> {
                        if (controller.logs.isEmpty()) {
                            Text("No matches in the messages checked so far.")
                        }
                        OutlinedButton(onClick = controller::loadPage) {
                            Text("Search older messages")
                        }
                    }
                    controller.logs.isEmpty() -> Text("No matching message logs.")
                }
            }
        }
    }

    if (showFilters) {
        MessageLogFiltersDialog(filters, onDismiss = { showFilters = false }) {
            showFilters = false
            filters = it
            controller.search(it)
        }
    }
    controller.logs.firstOrNull { it.path == selectedPath }?.let { log ->
        MessageLogDetails(log) { selectedPath = null }
    }
}

@Composable
private fun MessageLogDetails(log: AdminMessageLog, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Message details") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text("Sender: ${nameAndId(log.senderName, log.senderId)}")
                Text("Recipient: ${nameAndId(log.recipientName, log.recipientId)}")
                Text("Campsite: ${nameAndId(log.campsiteName, log.campsiteId)}")
                Text("Reservation: ${log.reservationId}")
                Text("Sent: ${messageLogTimestamp(log)}")
                Text(log.text)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } }
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MessageLogFiltersDialog(
    filters: AdminMessageLogFilters,
    onDismiss: () -> Unit,
    onApply: (AdminMessageLogFilters) -> Unit
) {
    var draft by remember { mutableStateOf(filters) }
    var editingDate by remember { mutableStateOf<String?>(null) }
    val fromLabel = "From date"
    val throughLabel = "Through date"
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Filter messages") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                MessageLogFilterField("Sender name or ID", draft.sender) { draft = draft.copy(sender = it) }
                MessageLogFilterField("Recipient name or ID", draft.recipient) { draft = draft.copy(recipient = it) }
                MessageLogFilterField("Campsite name or ID", draft.campsite) { draft = draft.copy(campsite = it) }
                MessageLogFilterField("Reservation ID", draft.reservation) { draft = draft.copy(reservation = it) }
                OutlinedButton(onClick = { editingDate = fromLabel }) {
                    Text(dateFilterLabel(fromLabel, draft.fromDay))
                }
                OutlinedButton(onClick = { editingDate = throughLabel }) {
                    Text(dateFilterLabel(throughLabel, draft.throughDay))
                }
                if (!draft.hasValidDateRange) {
                    Text("The end date must be on or after the start date.", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = {
            Button(enabled = draft.hasValidDateRange, onClick = { onApply(draft) }) { Text("Apply") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } }
    )

    editingDate?.let { label ->
        val isStart = label == fromLabel
        val day = if (isStart) draft.fromDay else draft.throughDay
        val picker = rememberDatePickerState(initialSelectedDateMillis = day)
        fun saveDate(value: Long?) {
            draft = if (isStart) draft.copy(fromDay = value) else draft.copy(throughDay = value)
            editingDate = null
        }

        DatePickerDialog(
            onDismissRequest = { editingDate = null },
            confirmButton = {
                TextButton(
                    enabled = picker.selectedDateMillis != null,
                    onClick = { saveDate(picker.selectedDateMillis) }
                ) { Text("Set date") }
            },
            dismissButton = {
                TextButton(
                    onClick = { if (day == null) editingDate = null else saveDate(null) }
                ) { Text(if (day == null) "Cancel" else "Clear date") }
            }
        ) {
            DatePicker(state = picker)
        }
    }
}

@Composable
private fun MessageLogFilterField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = { if (it.length <= 128) { onChange(it) } },
        label = { Text(label) },
        singleLine = true,
        modifier = Modifier.fillMaxWidth()
    )
}

private fun dateFilterLabel(label: String, utcDay: Long?): String {
    if (utcDay == null) {
        return label
    }
    val format = DateFormat.getDateInstance(DateFormat.MEDIUM).apply {
        timeZone = TimeZone.getTimeZone("UTC")
    }
    return "$label: ${format.format(Date(utcDay))}"
}

private fun messageLogTimestamp(log: AdminMessageLog): String =
    DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.MEDIUM).format(Date(log.sentAtMillis))

private fun nameAndId(name: String, id: String): String = if (name.isBlank()) id else "$name ($id)"
