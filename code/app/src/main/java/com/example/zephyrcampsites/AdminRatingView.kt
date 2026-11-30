package com.example.zephyrcampsites

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay

// Hiral - [AI-03] OpenAI, ChatGPT, US-03.09.01.
// Shows campsite feedback and confirms admin moderation actions.
// Hiral - [AI-11] OpenAI, ChatGPT, Add admin review removal.
/**
 * Displays a list of ratings and reviews for a campsite.
 *
 * @param campsiteName Name of the campsite.
 * @param ratings List of ratings.
 * @param loadError Error message, if any.
 * @param removeRating Called when a rating is removed.
 * @param removeReview Called after the admin confirms removal of a written review.
 * @param onBack Called when BACK is selected.
 * @param ratingRemovalEnabled Whether the current admin check permits confirmation.
 */
@Composable
internal fun AdminRatingsScreen(
    campsiteName: String,
    ratings: List<CampsiteRating>,
    loadError: String?,
    removeRating: (CampsiteRating, (Boolean) -> Unit, (String) -> Unit) -> Unit,
    removeReview: (CampsiteRating, (Boolean) -> Unit, (String) -> Unit) -> Unit,
    onBack: () -> Unit,
    ratingRemovalEnabled: Boolean = true,
) {
    var selected by remember { mutableStateOf<CampsiteRating?>(null) }
    var removingReview by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf(false) }
    var deleteError by remember { mutableStateOf<String?>(null) }
    var successCount by remember { mutableIntStateOf(0) }
    var successMessage by remember { mutableStateOf("") }

    LaunchedEffect(successCount) {
        if (successCount > 0) {
            delay(10_000)
            successCount = 0
        }
    }

    BackHandler {
        if (!deleting) onBack()
    }

    Scaffold(
        bottomBar = {
            Column(
                modifier = Modifier.fillMaxWidth().navigationBarsPadding()
                    .padding(horizontal = 20.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (successCount > 0) {
                    Text(successMessage, style = MaterialTheme.typography.bodySmall)
                }

                OutlinedButton(
                    onClick = onBack,
                    enabled = !deleting,
                    modifier = Modifier.fillMaxWidth().testTag("AdminRatingsBack"),
                ) {
                    Text("BACK")
                }
            }
        },
    ) { padding ->
        Column(
            modifier = Modifier.fillMaxSize().padding(padding).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text("Campsite ratings and reviews", style = MaterialTheme.typography.headlineMedium)
            Text(campsiteName)

            (loadError ?: deleteError)?.let { message ->
                Text(message, color = MaterialTheme.colorScheme.error)
            }
            if (deleting) {
                Text(if (removingReview) "Removing review…" else "Deleting rating…")
            }
            if (ratings.isEmpty() && loadError == null) {
                Text(
                    "No ratings available for this campsite.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }

            LazyColumn(
                modifier = Modifier.weight(1f).fillMaxWidth().testTag("AdminRatingsList"),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                items(ratings, key = { requireNotNull(it.accountId) }) { rating ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(if (rating.score in 1..5) "${rating.score} / 5" else "N/A")
                            if (rating.review.isNotBlank()) Text(rating.review)
                        }

                        // Hiral - [AI-07] OpenAI, ChatGPT, Making changes for Admin Rating deletion and granting auth admin access to a specific user.
                        if (rating.score in 1..5) {
                            IconButton(
                                onClick = {
                                    removingReview = false
                                    selected = rating
                                },
                                enabled = !deleting && loadError == null,
                                modifier = Modifier.testTag("RemoveRating_${rating.accountId}"),
                            ) {
                                Icon(Icons.Filled.Delete, contentDescription = "Remove Rating")
                            }
                        }
                    }
                    // OpenAI, Codex, US 03.10.01 review moderation, 2026-11-28.
                    if (rating.review.isNotBlank()) {
                        TextButton(
                            onClick = {
                                removingReview = true
                                selected = rating
                            },
                            enabled = ratingRemovalEnabled && !deleting && loadError == null,
                            modifier = Modifier.testTag("RemoveReview_${rating.accountId}"),
                        ) {
                            Text("Remove Review")
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
    }

    selected?.let { rating ->
        AppAlertDialog(
            onDismissRequest = { selected = null },
            title = { Text(if (removingReview) "Remove Review?" else "Remove Rating?") },
            text = {
                Text(
                    if (removingReview) {
                        "Remove this written review from the campsite?"
                    } else if (rating.review.isNotBlank()) {
                        "Remove the star rating? The written review will stay visible."
                    } else {
                        "Are you sure you want to delete this rating?"
                    },
                )
            },
            dismissButton = {
                TextButton(onClick = { selected = null }) {
                    Text("No, Cancel")
                }
            },
            confirmButton = {
                TextButton(
                    enabled = ratingRemovalEnabled && !deleting && loadError == null,
                    onClick = {
                        selected = null
                        deleting = true
                        deleteError = null
                        val remove = if (removingReview) removeReview else removeRating
                        val item = if (removingReview) "review" else "rating"
                        remove(
                            rating,
                            { removed ->
                                deleting = false
                                if (removed) {
                                    successMessage = if (item == "review") "Review Removed" else "Rating Deleted"
                                    successCount++
                                } else {
                                    deleteError = "This $item has already been removed."
                                }
                            },
                            { message ->
                                deleting = false
                                deleteError = message
                            },
                        )
                    },
                ) {
                    Text(if (removingReview) "Yes, remove" else "Yes, delete")
                }
            },
        )
    }
}
