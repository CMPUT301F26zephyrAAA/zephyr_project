// Displays the entrant campsite list and its filters.
package com.example.zephyrcampsites

import android.Manifest
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.input.InputTransformation
import androidx.compose.foundation.text.input.TextFieldBuffer
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.input.clearText
import androidx.compose.foundation.text.input.delete
import androidx.compose.foundation.text.input.rememberTextFieldState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonDefaults.buttonColors
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ElevatedCard
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TextField
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.text.isDigitsOnly
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import com.google.android.gms.location.FusedLocationProviderClient
import java.util.Date

/**
 * View class for only summary/list view of campsites.
 *
 * @property currentUserFilters Holds user filtering, if they choose to filter list of campsites.
 */
class CampsiteSummaryView {
    var currentUserFilters = UserFilter("", null, Int.MAX_VALUE, null, null, 1) // Holds user filters that they have set, in (Search string, device location, distance limit, start date, end date, # of guests)
    // AI Citation [AI-22-Bhav]. Browse results and availability. See the team AI Documentation Google Doc.
    private val userFilterManager = UserFilterManager()

    /**
     * Displaying the summary of a list of campsites.
     *
     * @param onClick (Temporary, for testing) Function to call when button is pressed.
     * @param openDetail Method that responds when a details page needs to be opened.
     * @param searchHandler Method that handles the search and returns the result list of campsites
     * @param filterPage Method that responds when a filter page needs to be opened.
     * @param imageLoader Existing list-image URL getter.
     * @param locationClient Location provider used by the filter controls.
     */

    @Composable
    fun SummaryView(
        onClick: (() -> Unit)?,
        openDetail: (Int) -> Unit,
        searchHandler: (UserFilter) -> List<Campsite>,
        filterPage: () -> Unit,
        imageLoader: (String, (String?) -> Unit) -> Unit,
        locationClient: FusedLocationProviderClient,
        showOwnerView: Boolean = false,
        onViewChanged: ((Boolean) -> Unit)?,
        onViewAllLotteries: (() -> Unit)? = null,
        loadOccupied: (suspend (Long, Long) -> Set<String>)? = null


    ) {
        // AI Citation [AI-27-Bhav]. Keep the result handler alive when the filter panel closes.
        // See Bhav's entry in the team AI Documentation.
        var locationMessage by remember {
            mutableStateOf("Select a distance again to get your location.")
        }
        val permissionLauncher = PermissionHandlers().locationHandler(
            locationClient, currentUserFilters,
            onDenied = {
                locationMessage = "Location permission is needed. Allow it in Settings and select a distance again."
            },
            locationSet = { location ->
                currentUserFilters.deviceLocation = location
                if (location == null) {
                    locationMessage = "Location unavailable. Turn on device location and select a distance again."
                }
            }
        )
        val searchString : TextFieldState = rememberTextFieldState(initialText = currentUserFilters.searchString) // Creates text field state based on existing search query

        var filterOpen by remember {mutableStateOf(false)} // For tracking if the filter dialog is open

        currentUserFilters.searchString = searchString.text.toString() // Keeps the current search when returning from details.

        val focusManager = LocalFocusManager.current




        Column(modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .pointerInput(Unit) { detectTapGestures(onTap = { focusManager.clearFocus() }) }
        ) {
            Spacer(modifier = Modifier.size(50.dp))
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                TextField(
                    state = searchString,
                    label = { Text("Campsite Search (Name/Location) ") },
                    modifier = Modifier.fillMaxWidth().weight(1f).testTag("CampsiteSearch"),
                    lineLimits = TextFieldLineLimits.SingleLine,
                    keyboardOptions = KeyboardOptions(
                        imeAction = ImeAction.Done
                    ),
                    onKeyboardAction = { performDefaultAction ->
                        focusManager.clearFocus()
                        performDefaultAction()
                    }
                )
                TextButton(
                    onClick = {
                        println("filter clicked")
                        filterOpen = !filterOpen
                    },
                    modifier = Modifier.testTag("FilterButton")
                ) {
                    Icon(Icons.Filled.FilterList, contentDescription = "Filters")
                }
            }
            if (filterOpen) {
                userFilterManager.FilterSetter(
                    onDistanceSelected = { radiusKm ->
                        currentUserFilters.distanceLimit = radiusKm
                        currentUserFilters.deviceLocation = null
                        locationMessage = "Getting your location…"
                        permissionLauncher.launch(arrayOf(
                            Manifest.permission.ACCESS_COARSE_LOCATION,
                            Manifest.permission.ACCESS_FINE_LOCATION
                        ))
                    },
                    modifier = Modifier.weight(1f, fill = false),
                    clearFilter = {
                        searchString.clearText()
                        currentUserFilters.searchString = ""
                    },
                    currentUserFilters = currentUserFilters,
                    onError = { title, text, dismiss ->
                        ErrorDialog(title = title, text = text, dismiss = dismiss)
                        filterOpen = true
                    })
            }
            Spacer(modifier = Modifier.size(30.dp))
            val results = try {
                searchHandler(currentUserFilters)
            } catch (_: IllegalStateException) {
                null
            }
            val start = currentUserFilters.startDate?.time
            val end = currentUserFilters.endDate?.time
            val checkBookings = loadOccupied != null && start != null && end != null
            var occupied by remember(start, end) { mutableStateOf<Set<String>?>(null) }
            var lookupFailed by remember(start, end) { mutableStateOf(false) }
            LaunchedEffect(start, end) {
                if (loadOccupied != null && start != null && end != null) {
                    val checkout = if (end > start) end else java.util.Calendar.getInstance().apply {
                        timeInMillis = start
                        add(java.util.Calendar.DAY_OF_MONTH, 1)
                    }.timeInMillis
                    while (true) {
                        try {
                            occupied = loadOccupied(start, checkout)
                            lookupFailed = false
                        } catch (exception: kotlinx.coroutines.CancellationException) {
                            throw exception
                        } catch (_: Exception) {
                            occupied = null
                            lookupFailed = true
                        }
                        kotlinx.coroutines.delay(30_000)
                    }
                }
            }
            val displayList = if (checkBookings && occupied == null) emptyList() else
                results.orEmpty().filter { it.id !in occupied.orEmpty() }
            Text(
                text = when {
                    results == null -> "Unable to load campsites."
                    currentUserFilters.hasDistanceLimit && currentUserFilters.deviceLocation == null -> locationMessage
                    lookupFailed -> "Unable to check availability."
                    checkBookings && occupied == null -> "Checking availability…"
                    displayList.isEmpty() -> "0 campsites found. Try adjusting your search or filters."
                    displayList.size == 1 -> "1 campsite found"
                    else -> "${displayList.size} campsites found"
                },
                modifier = Modifier.padding(horizontal = 20.dp)
            )
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            ) {
                itemsIndexed(displayList) { _, campsite ->
                    Column(modifier = Modifier.fillMaxWidth()) {
                        CampsiteRow(
                            item = campsite,
                            onClick = { id ->
                                focusManager.clearFocus()
                                openDetail(id)
                            },
                            imageGrabber = imageLoader
                        )
                    }
                }
            }
            onClick?.let { register ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 30.dp)
                ) {
                    Button(onClick = register) {
                        Text("testing button")
                    }
                }
            }

            if (showOwnerView && onViewAllLotteries != null) {
                Button(
                    onClick = onViewAllLotteries,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp)
                ) {
                    Text("View All Lotteries")
                }
            }


            onViewChanged?.let { changeView ->
                Button(
                    onClick = { changeView(!showOwnerView) },
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 20.dp, vertical = 8.dp),
                    colors = buttonColors(
                        containerColor = whiteLabelActionColor(Color(0xFF1B5E20))
                    )
                ) {
                    Text(
                        if (showOwnerView) "Click to Test Entrant View"
                        else "Click to Test Owner View",
                        color = Color.White
                    )
                }
            }
        }

    }

    /**
     * Private helper function to display each campsite in its own row.
     * Used in SummaryView
     *
     * @param item Campsite to display
     * @param onClick Function passed in to trigger when row is clicked
     */
    @Composable
    private fun CampsiteRow(item: Campsite, onClick: (Int) -> Unit, imageGrabber: (String, (String?) -> Unit) -> Unit) {
        val id = item.id.toIntOrNull()?.takeIf { it > 0 && it.toString() == item.id }
        ElevatedCard(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 40.dp, vertical = 16.dp)
                .testTag("CampsiteRow${item.id}")
                .clickable(enabled = id != null) { id?.let(onClick) },
            elevation = CardDefaults.cardElevation(
                defaultElevation = 5.dp
            )
        ) {
            val compressed = item.compressedImages.firstOrNull { it.isNotBlank() }
            val path = item.imagePath.ifBlank { item.promoImagePaths.firstOrNull { it.isNotBlank() }.orEmpty() }
            val thumbnail = Modifier.fillMaxWidth().height(112.dp)
            if (compressed != null) {
                AdminCompressedImage(compressed, thumbnail, ContentScale.Crop)
            } else if (path.isNotBlank()) {
                StorageImage(path, imageGrabber, thumbnail, ContentScale.Crop)
            }
            Row() {
                Column(modifier = Modifier.fillMaxSize().padding(vertical = 20.dp, horizontal = 15.dp)) {
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = item.name,
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.size(5.dp))
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "\uD83D\uDCCD ${item.location}",
                            maxLines = 2, overflow = TextOverflow.Ellipsis,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.size(20.dp))
                    val average = item.averageRating ?: item.rating.takeIf { it.isNotEmpty() }?.average()
                    val ratingText = average?.let { "⭐ Rating: ${"%.2f".format(it)}" } ?: "No ratings yet"
                    Row(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "\uD83D\uDC65 Max Occupancy: ${item.maxOccupancy}",
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                        Spacer(modifier = Modifier.weight(1f))
                        Text(
                            text = ratingText,
                            fontSize = 15.sp,
                            color = MaterialTheme.colorScheme.onBackground
                        )
                    }
                    Spacer(modifier = Modifier.size(30.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
                        Button(onClick = { id?.let(onClick) }, enabled = id != null,
                            modifier = Modifier.testTag("CampsiteDetails${item.id}")) {
                            Text(if (id == null) "Details unavailable" else "View Details")
                        }
                    }
                }
            }
        }
    }

    /**
     * Private helper function to generate error dialogs.
     *
     * @param title Title of the dialog
     * @param text Main body text of the dialog
     * @param dismiss Method that responds when dialog is dismissed
     */
    @Composable
    private fun ErrorDialog(title : String, text: String, dismiss: () -> Unit) {
        AppAlertDialog(
            icon = { Icon(Icons.Default.Error, contentDescription = "Error Icon") },
            title = { Text(text = title) },
            text = { Text(text = text) },
            onDismissRequest = { dismiss() },
            confirmButton = { },
            dismissButton = { TextButton(
                onClick = { dismiss() }
            ) {
                Text("Dismiss")
            } }
        )
    }
}

/**
 * Helper class for transforming inputs to digits only.
 * Use in TextField composables by setting parameter "inputtransformation" to an instance of this class.
 */
class DigitOnlyInputTransformation : InputTransformation {
    override fun TextFieldBuffer.transformInput() {
        if (!asCharSequence().isDigitsOnly()) {
            for (i in length - 1 downTo 0) {
                if (!charAt(i).isDigit()) {
                    delete(i, i+1)
                }
            }
        }
    }
}

//Left if needed but unused:
//@Preview
//@Composable
//fun TestPreview() {
//    val camp1 = Campsite("1")
//    camp1.name = "Test Site 1"
//    camp1.maxOccupancy = 10
//    val camp2 = Campsite("2")
//    camp2.name = "Test Site 2"
//    camp2.maxOccupancy = 20
//    val campsites = listOf(camp1, camp2)
//    val campsiteView = CampsiteView()
//    campsiteView.SummaryView(campsiteList = campsites, onClick = {}, openDetail = {})
//}
