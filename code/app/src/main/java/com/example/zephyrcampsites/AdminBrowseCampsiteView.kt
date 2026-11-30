// Displays the admin campsite browser and campsite image previews.
package com.example.zephyrcampsites

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowForward
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import androidx.compose.ui.platform.testTag

/** Displays the authorized admin campsite list and forwards selection and Back actions. */
@Composable
fun AdminCampsiteListView(
    account: Account?,
    campsites: List<Campsite>,
    isLoading: Boolean,
    errorMessage: String?,
    loadImage: (String, (String?) -> Unit) -> Unit,
    onCampsiteSelected: (Campsite) -> Unit,
    onBack: () -> Unit,
    ownerNames: Map<String, String> = emptyMap(),
) {
    if (account == null || "admin" !in account.userType || account.id.isBlank()) {
        Column {
            Text("Administrator access required.")
            OutlinedButton(onClick = onBack) { Text("BACK") }
        }
        return
    }
    Column(
        modifier = Modifier.fillMaxSize().padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            "BROWSE CAMPSITES",
            style = MaterialTheme.typography.headlineMedium,
        )

        LazyColumn(
            modifier = Modifier.weight(1f).fillMaxWidth().testTag("AdminCampsiteList"),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when {
                isLoading -> item { Text("Loading campsites...") }
                errorMessage != null -> item {
                    Text(
                        "Error: $errorMessage",
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                campsites.isEmpty() -> item { Text("No campsites registered.") }
                else -> items(
                    campsites,
                    key = { it.id },
                ) { campsite ->
                    AdminCampsiteItem(
                        campsite = campsite,
                        loadImage = loadImage,
                        ownerName = ownerNames[campsite.ownerID],
                        onClick = {
                            onCampsiteSelected(campsite)
                        },
                    )
                }
            }
        }

        OutlinedButton(
            onClick = onBack,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text("BACK")
        }
    }
}

// OpenAI ChatGPT, 2026-11-29. Assisted with the campsite card, photo preview, and owner labels.
@Composable
private fun AdminCampsiteItem(
    campsite: Campsite,
    loadImage: (String, (String?) -> Unit) -> Unit,
    ownerName: String?,
    onClick: () -> Unit,
) {
    OutlinedCard(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().testTag("AdminCampsite_${campsite.id}"),
        shape = RoundedCornerShape(4.dp),
        colors = CardDefaults.outlinedCardColors(
            containerColor = MaterialTheme.colorScheme.surfaceContainerLow,
        ),
    ) {
        Box(Modifier.fillMaxWidth().padding(16.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = 28.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                AdminCampsiteThumbnail(campsite, loadImage)
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        campsite.name.ifBlank { "Unnamed campsite" },
                        style = MaterialTheme.typography.titleMedium,
                    )
                    val detailStyle = MaterialTheme.typography.bodySmall
                    val displayName = ownerName?.ifBlank { "Unnamed User" } ?: "Not Provided"
                    val rating = campsite.averageRating
                        ?: campsite.rating.takeIf { it.isNotEmpty() }?.average()
                    val ratingText = rating?.let { String.format("%.1f", it) } ?: "Not rated"

                    Text("Location: ${campsite.location}", style = detailStyle)
                    Text("Owner: $displayName", style = detailStyle)
                    Text("Maximum occupancy: ${campsite.maxOccupancy}", style = detailStyle)
                    Text("Rating: $ratingText", style = detailStyle)
                }
            }

            Icon(
                Icons.AutoMirrored.Filled.ArrowForward,
                contentDescription = null,
                modifier = Modifier.align(Alignment.BottomEnd),
            )
        }
    }
}

/** Uses the first promotional photo, with support for older Storage-backed listings. */
@Composable
private fun AdminCampsiteThumbnail(
    campsite: Campsite,
    loadImage: (String, (String?) -> Unit) -> Unit,
) {
    val compressedImage = campsite.compressedImages.firstOrNull { it.isNotBlank() }
    Box(Modifier.size(56.dp).clip(RoundedCornerShape(4.dp)), contentAlignment = Alignment.Center) {
        when {
            compressedImage != null -> AdminCompressedImage(
                compressedImage, Modifier.fillMaxSize(), ContentScale.Crop,
            )
            campsite.imagePath.isNotBlank() -> StorageImage(
                campsite.imagePath, loadImage, Modifier.fillMaxSize(), ContentScale.Crop,
            )
            else -> Text("No photo", style = MaterialTheme.typography.labelSmall)
        }
    }
}

@Composable
fun CampsiteAdminImage(
    path: String,
    loadImage: (String, (String?) -> Unit) -> Unit,
) {
    var imageUrl by
        remember(path) {
            mutableStateOf<String?>(null)
        }

    LaunchedEffect(path) {
        imageUrl = null

        if (path.isNotBlank()) {
            loadImage(path) { imageUrl = it }
        }
    }

    if (imageUrl != null) {
        AsyncImage(
            model = imageUrl,
            contentDescription = "Campsite image",
            modifier = Modifier.fillMaxWidth().height(150.dp),
        )
    } else {
        Text("No campsite image")
    }
}
