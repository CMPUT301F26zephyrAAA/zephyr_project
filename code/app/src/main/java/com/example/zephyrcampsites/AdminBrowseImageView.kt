// [AI-12] OpenAI, ChatGPT, Implement Uploaded Images Gallery
// Renders the uploaded image gallery and removal confirmation.
package com.example.zephyrcampsites

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import java.text.DateFormat
import java.util.Date
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import android.graphics.BitmapFactory
import android.util.Base64
import androidx.compose.foundation.Image
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.font.FontWeight
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Observes profile and campsite image references for the authorized administrator. */
@Composable
fun AdminBrowseImageView(
    account: Account?,
    accountsModel: AccountsModel,
    campsiteModel: CampsiteModel,
    onRemove: (AdminImage, () -> Unit, (Exception) -> Unit) -> Unit,
    onBack: () -> Unit,
    loadImage: (String, (String?) -> Unit) -> Unit,
) {
    if (account == null || "admin" !in account.userType || account.id.isBlank()) {
        Text("Administrator access required.")
        return
    }
    var profiles by remember(accountsModel) { mutableStateOf<List<Account>>(emptyList()) }
    var profilesLoading by remember(accountsModel) { mutableStateOf(true) }
    var profileError by remember(accountsModel) { mutableStateOf<String?>(null) }
    DisposableEffect(accountsModel) {
        val listener =
            accountsModel.observeAccounts(
                {
                    profiles = it
                    profilesLoading = false
                    profileError = null
                },
                {
                    profilesLoading = false
                    profileError = it.message ?: "Unable to load profile images."
                },
            )
        onDispose { listener.remove() }
    }
    val profileImages = profiles.flatMap { profile ->
        listOf(profile.compressedImage to true, profile.imagePath to false)
            .filter { (path, _) -> path.isNotBlank() }
            .map { (path, compressed) ->
                AdminImage(
                    ownerId = profile.id,
                    ownerName = profile.name.ifBlank { "Unnamed Profile" },
                    path = path,
                    type = "profile",
                    isCompressed = compressed,
                    uploadedAt = profile.imageUploadedAt?.takeIf {
                        compressed || profile.compressedImage.isBlank()
                    },
                )
            }
    }
    val campsiteImages =
        campsiteModel.campsites.flatMap { campsite ->

            val legacyImages =
                (listOf(campsite.imagePath) + campsite.promoImagePaths)
                    .filter { it.isNotBlank() }
                    .distinct()
                    .map { path ->
                        AdminImage(
                            ownerId = campsite.id,
                            ownerName = campsite.name.ifBlank { "Unnamed Campsite" },
                            path = path,
                            type = "campsite",
                            isCompressed = false
                        )
                    }

            val compressedImages =
                campsite.compressedImages
                    .mapIndexedNotNull { index, encodedImage ->
                        if (encodedImage.isBlank()) {
                            null
                        } else {
                            AdminImage(
                                ownerId = campsite.id,
                                ownerName = campsite.name.ifBlank { "Unnamed Campsite" },
                                path = encodedImage,
                                type = "campsite",
                                isCompressed = true,
                                imageIndex = index,
                                uploadedAt = campsite.imageUploadDates[imageDigest(encodedImage)]
                            )
                        }
                    }

            legacyImages + compressedImages
        }

    AdminImageBrowser(
        account,
        profileImages + campsiteImages,
        profilesLoading || campsiteModel.isLoading,
        profileError ?: campsiteModel.error?.message,
        onRemove,
        onBack,
        loadImage,
        loadStorageDate = AdminImageModerationModel::loadStorageDate,
        loadStorageGeneration = AdminImageModerationModel::loadStorageGeneration,
    )
}

/**
 * Displays the image list, selected image, confirmation, and removal feedback without accessing
 * Firebase.
 */
@Composable
fun AdminImageBrowser(
    account: Account?,
    images: List<AdminImage>,
    loading: Boolean,
    error: String?,
    onRemove: (AdminImage, () -> Unit, (Exception) -> Unit) -> Unit,
    onBack: () -> Unit,
    loadImage: (String, (String?) -> Unit) -> Unit,
    loadStorageDate: (String, (Date?) -> Unit) -> Unit = { _, result -> result(null) },
    loadStorageGeneration: ((String, (String?) -> Unit) -> Unit)? = null,
) {
    if (account == null || "admin" !in account.userType || account.id.isBlank()) {
        Text("Administrator access required.")
        return
    }
    var selected by remember(account.id) { mutableStateOf<AdminImage?>(null) }
    var tab by rememberSaveable(account.id) { mutableStateOf(AdminImageTab.ALL) }
    var removedImages by remember(account.id) { mutableStateOf(emptyList<AdminImage>()) }
    val filtered = images.filter { tab.includes(it) && removedImages.none(it::matches) }
    var confirm by remember(selected) { mutableStateOf(false) }
    var deleting by remember(selected) { mutableStateOf(false) }
    var removalError by remember(selected) { mutableStateOf<String?>(null) }
    BackHandler(enabled = selected != null) {
        if (!deleting) {
            selected = null
        }
    }
    val image = selected
    var generation by remember(image) { mutableStateOf<String?>(null) }
    var generationUnavailable by remember(image) { mutableStateOf(false) }
    if (image != null && !image.isCompressed && loadStorageGeneration != null) {
        DisposableEffect(image) {
            var active = true
            loadStorageGeneration(image.path) { result ->
                if (active) {
                    generation = result
                    generationUnavailable = result == null
                }
            }
            onDispose { active = false }
        }
    }
    Column(
        Modifier.fillMaxSize().navigationBarsPadding().padding(8.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            if (image == null) {
                "Uploaded Images"
            } else {
                "IMAGE DETAILS"
            },
            style = MaterialTheme.typography.headlineMedium,
        )
        if (image == null) {
            AdminImageTabs(tab) { tab = it }
            if (removedImages.isNotEmpty()) {
                Text("Image removed.")
            }
            error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            when {
                loading -> CircularProgressIndicator()
                error != null -> Unit
                filtered.isEmpty() -> Text("No images found.")
                else -> LazyVerticalGrid(
                    columns = GridCells.Fixed(3),
                    modifier = Modifier.weight(1f),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(filtered) { item ->
                        Column {
                            Box(
                                Modifier.fillMaxWidth()
                                    .aspectRatio(1f)
                                    .clip(RoundedCornerShape(4.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable(role = Role.Button) { selected = item }
                                    .testTag("AdminImage_${item.ownerId}_${if (item.isCompressed) item.imageIndex else item.path}"),
                                contentAlignment = Alignment.Center,
                            ) {
                                ImagePreview(item, loadImage, Modifier.fillMaxSize(), ContentScale.Crop)
                            }
                            Text(
                                item.ownerName,
                                style = MaterialTheme.typography.labelMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            ImageUploadDate(item, loadStorageDate)
                        }
                    }
                }
            }
            OutlinedButton(onClick = onBack) { Text("BACK") }
        } else {
            ImagePreview(image, loadImage, Modifier.fillMaxWidth().weight(1f), ContentScale.Fit)
            Text("Owner: ${image.ownerName}")
            ImageUploadDate(image, loadStorageDate)
            if (generationUnavailable) {
                Text("Could not load the image version. Reopen the image to try again.")
            }
            removalError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            Button(
                onClick = { confirm = true },
                enabled = !deleting &&
                    (image.isCompressed || loadStorageGeneration == null || generation != null),
                modifier = Modifier.fillMaxWidth().testTag("RemoveImage"),
                colors = ButtonDefaults.buttonColors(
                    containerColor = lerp(
                        MaterialTheme.colorScheme.error,
                        MaterialTheme.colorScheme.errorContainer,
                        0.5f,
                    ),
                    contentColor = MaterialTheme.colorScheme.onErrorContainer,
                ),
            ) {
                Text(
                    if (deleting) {
                        "Removing..."
                    } else {
                        "Remove Image"
                    }
                )
            }
            OutlinedButton(
                onClick = { selected = null },
                enabled = !deleting,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text("BACK TO BROWSE")
            }
        }
    }
    if (confirm && image != null) {
        AppAlertDialog(
            onDismissRequest = { confirm = false },
            title = { Text("Delete image?") },
            text = {
                Text("Remove this image from the application?")
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirm = false
                        deleting = true
                        removalError = null
                        onRemove(
                            image.copy(storageGeneration = generation),
                            {
                                deleting = false
                                removedImages = removedImages + image
                                selected = null
                            },
                            {
                                deleting = false
                                removalError = it.message ?: "Unable to remove image."
                            },
                        )
                    },
                    modifier = Modifier.testTag("ConfirmRemoveImage"),
                ) {
                    Text("DELETE")
                }
            },
            dismissButton = { TextButton(onClick = { confirm = false }) { Text("CANCEL") } },
        )
    }
}

@Composable
private fun AdminImageTabs(selected: AdminImageTab, onSelect: (AdminImageTab) -> Unit) {
    val shape = RoundedCornerShape(6.dp)
    val border = Color(0xFF777777)
    Row(Modifier.fillMaxWidth().heightIn(min = 44.dp).height(IntrinsicSize.Min).clip(shape).border(1.dp, border, shape).selectableGroup()) {
        AdminImageTab.entries.forEachIndexed { index, tab ->
            if (index > 0) {
                VerticalDivider(color = border)
            }
            Box(
                Modifier.weight(1f).fillMaxHeight()
                    .background(
                        if (tab == selected) {
                            accessibilityColor(Color.White, MaterialTheme.colorScheme.primaryContainer)
                        } else {
                            accessibilityColor(Color(0xFFDEDEDE), MaterialTheme.colorScheme.surfaceVariant)
                        }
                    )
                    .selectable(selected = tab == selected, role = Role.Tab, onClick = { onSelect(tab) }),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = tab.label,
                    color = accessibilityColor(
                        Color.Black,
                        if (tab == selected) {
                            MaterialTheme.colorScheme.onPrimaryContainer
                        } else {
                            MaterialTheme.colorScheme.onSurfaceVariant
                        }
                    ),
                    fontWeight = if (tab == selected) {
                        FontWeight.Bold
                    } else {
                        FontWeight.Normal
                    },
                    style = MaterialTheme.typography.labelLarge
                )
            }
        }
    }
}

@Composable
private fun ImageUploadDate(
    image: AdminImage,
    loadStorageDate: (String, (Date?) -> Unit) -> Unit,
) {
    var storageDate by remember(image.path) { mutableStateOf<Date?>(null) }
    if (!image.isCompressed && image.uploadedAt == null) {
        DisposableEffect(image.path) {
            var active = true
            loadStorageDate(image.path) { uploadedAt ->
                if (active) {
                    storageDate = uploadedAt
                }
            }
            onDispose { active = false }
        }
    }
    val date = image.uploadedAt ?: storageDate
    Text(
        date?.let { DateFormat.getDateInstance(DateFormat.MEDIUM).format(it) } ?: "Date unavailable",
        style = MaterialTheme.typography.labelSmall,
    )
}

@Composable
private fun ImagePreview(
    image: AdminImage,
    loadImage: (String, (String?) -> Unit) -> Unit,
    modifier: Modifier,
    scale: ContentScale,
) {
    if (image.isCompressed) {
        AdminCompressedImage(image.path, modifier, scale)
    } else {
        StorageImage(image.path, loadImage, modifier, scale)
    }
}

/** Displays a resolved image, loading indicator, or missing-image fallback. */
@Composable
fun StorageImage(
    path: String,
    loadImage: (String, (String?) -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    var url by remember(path) { mutableStateOf<String?>(null) }
    var loading by remember(path) { mutableStateOf(path.isNotBlank()) }
    DisposableEffect(path) {
        var active = true
        if (path.isNotBlank()) {
            loadImage(path) {
                if (active) {
                    url = it
                    loading = false
                }
            }
        }
        onDispose { active = false }
    }
    when {
        url != null ->
            AsyncImage(
                model = url,
                contentDescription = "Stored image",
                modifier = modifier,
                contentScale = contentScale,
                onError = {
                    url = null
                    loading = false
                },
            )
        loading -> CircularProgressIndicator()
        else -> Text("Image unavailable")
    }
}

@Composable
fun AdminCompressedImage(
    encodedImage: String,
    modifier: Modifier = Modifier,
    contentScale: ContentScale = ContentScale.Fit,
) {
    val result by produceState<Pair<Boolean, android.graphics.Bitmap?>>(
        initialValue = false to null,
        key1 = encodedImage
    ) {
        val decoded = withContext(Dispatchers.Default) {
            try {
                val bytes = Base64.decode(encodedImage, Base64.DEFAULT)
                BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
            } catch (e: Exception) {
                null
            }
        }
        value = true to decoded
    }

    val finished = result.first
    val bitmap = result.second

    when {
        bitmap != null -> Image(
            bitmap = bitmap.asImageBitmap(),
            contentDescription = "Compressed image",
            modifier = modifier,
            contentScale = contentScale
        )
        !finished -> CircularProgressIndicator()
        else -> Text("Image unavailable")
    }
}
