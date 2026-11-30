// Hiral - [AI-16] OpenAI ChatGPT Implement admin assigning roles functionality
// Displays account profiles and actions for managing the administrator role.
// OpenAI Codex, administrator role management, 2026-11-29.
package com.example.zephyrcampsites

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.compose.ui.text.font.FontWeight
import com.example.zephyrcampsites.ui.theme.accessibilityColor

@Composable
internal fun MakeAdminScreen(
    currentAccountId: String,
    accountsModel: AccountsModel,
    onBack: () -> Unit,
    loadImage: (String, (String?) -> Unit) -> Unit,
) {
    var profiles by remember { mutableStateOf<List<Account>?>(null) }
    var adminIds by remember { mutableStateOf<Set<String>?>(null) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var loadAttempt by remember { mutableStateOf(0) }
    var adminTab by rememberSaveable { mutableStateOf(false) }
    var selectedId by rememberSaveable { mutableStateOf<String?>(null) }
    var saving by remember { mutableStateOf(false) }
    var actionError by remember { mutableStateOf<String?>(null) }
    var confirmChange by remember { mutableStateOf(false) }

    DisposableEffect(accountsModel, loadAttempt) {
        var active = true
        val listener = accountsModel.observeAccounts(
            onSuccess = { profiles = it },
            onError = { loadError = it.message ?: "Unable to load profiles." },
        )
        accountsModel.loadAdminAccountIds(
            onSuccess = { if (active) { adminIds = it } },
            onError = { if (active) { loadError = it.message ?: "Unable to load admin roles." } },
        )
        onDispose {
            active = false
            listener.remove()
        }
    }

    BackHandler(selectedId != null || saving) {
        if (!saving) {
            selectedId = null
        }
    }

    val accounts = profiles?.filterNot { it.id == currentAccountId }
    val admins = adminIds
    val selected = accounts?.find { it.id == selectedId }
    if (loadError == null && selected != null && admins != null) {
        val grantAdmin = selected.id !in admins
        val action = if (grantAdmin) "Assign Admin Role" else "Remove Admin Role"
        val name = selected.name.ifBlank { "Unnamed User" }
        Column(
            Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(name, style = MaterialTheme.typography.headlineMedium)
            AdminProfileImage(selected.imagePath, loadImage, selected.compressedImage)
            Text("Email: ${selected.email.ifBlank { "N/A" }}")
            Text("Phone Number: ${selected.phoneNumber.ifBlank { "N/A" }}")
            val roles = selected.userType.filterNot { it == "admin" } +
                if (grantAdmin) emptyList() else listOf("admin")
            Text("Roles: ${roles.joinToString()}")
            actionError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            LotteryListAction(
                label = if (saving) "Saving…" else action,
                onClick = { confirmChange = true },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            )
            OutlinedButton(
                onClick = { selectedId = null },
                enabled = !saving,
                modifier = Modifier.fillMaxWidth(),
            ) { Text("Back") }
        }
        if (confirmChange) {
            AppAlertDialog(
                onDismissRequest = { confirmChange = false },
                title = { Text(action) },
                text = { Text("Change administrator access for $name?") },
                confirmButton = {
                    LotteryListAction(action, modifier = Modifier, onClick = {
                        confirmChange = false
                        saving = true
                        actionError = null
                        accountsModel.setAdminRole(
                            selected.id, grantAdmin,
                            onSuccess = {
                                adminIds = if (grantAdmin) admins + selected.id else admins - selected.id
                                selectedId = null
                                saving = false
                            },
                            onError = {
                                actionError = it.message ?: "Unable to change the administrator role."
                                saving = false
                            },
                        )
                    })
                },
                dismissButton = {
                    LotteryListAction(
                        "Cancel",
                        onClick = { confirmChange = false },
                        modifier = Modifier,
                    )
                },
            )
        }
        return
    }

    Column(
        Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Make Admin", style = MaterialTheme.typography.headlineMedium)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(1.dp),
        ) {
            for ((label, showAdmins) in listOf("Non-admin" to false, "Admin" to true)) {
                val selectedTab = adminTab == showAdmins
                Box(
                    Modifier.weight(1f).height(48.dp)
                        .background(
                            if (selectedTab) {
                                accessibilityColor(Color.White, MaterialTheme.colorScheme.primaryContainer)
                            } else {
                                accessibilityColor(Color(0xFFF1EFE9), MaterialTheme.colorScheme.surfaceVariant)
                            }
                        )
                        .selectable(selectedTab, role = Role.Tab) { adminTab = showAdmins },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        color = accessibilityColor(
                            Color.Black,
                            if (selectedTab) {
                                MaterialTheme.colorScheme.onPrimaryContainer
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            }
                        ),
                        fontWeight = if (selectedTab) {
                            FontWeight.Bold
                        } else {
                            FontWeight.Normal
                        }
                    )
                }
            }
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            when {
                loadError != null -> item {
                    Text(loadError.orEmpty(), color = MaterialTheme.colorScheme.error)
                    TextButton(onClick = {
                        profiles = null
                        adminIds = null
                        loadError = null
                        loadAttempt++
                    }) { Text("Retry") }
                }
                accounts == null || admins == null -> item { Text("Loading profiles…") }
                else -> {
                    val visible = accounts.filter { (it.id in admins) == adminTab }
                    if (visible.isEmpty()) {
                        item { Text("No profiles found.") }
                    }
                    items(visible, key = { it.id }) { profile ->
                        OutlinedCard(
                            onClick = {
                                actionError = null
                                selectedId = profile.id
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(16.dp)) {
                                Text(
                                    profile.name.ifBlank { "Unnamed User" },
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                if (profile.email.isNotBlank()) {
                                    Text(profile.email)
                                }
                            }
                        }
                    }
                }
            }
        }
        OutlinedButton(onClick = onBack, modifier = Modifier.fillMaxWidth()) { Text("Back") }
    }
}
