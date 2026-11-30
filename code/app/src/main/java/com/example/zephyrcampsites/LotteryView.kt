// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Displays lottery details and the forms for creating or editing a lottery.
package com.example.zephyrcampsites

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.graphics.Color
import com.example.zephyrcampsites.ui.theme.whiteLabelActionColor
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import java.util.Date
import kotlinx.coroutines.delay

private val LOTTERY_ACTION_GREEN = Color(0xFF19483D)

private val lotteryAccentColor: Color
    @Composable get() = accessibilityColor(Color(0xFF2E8B75), MaterialTheme.colorScheme.primary)


/**
 * Displays the lottery settings for a campsite.
 */
class LotteryView (
    private val lotteryController: LotteryController,
    private val reservationOfferController: ReservationOfferController
) {
    /**
     * Displays the lottery settings for the selected campsite.
     *
     * @param campsiteId Initially selected campsite, if opened from its details.
     */

    @Composable
    fun LotterySettingsView(
        campsiteId: String?,
        ownedCampsites: List<Campsite>,
        onLotteryCreated: (String) -> Unit,
        onBackClick: () -> Unit,
        otherCampsites: List<Campsite>? = null
    ) {
        var invitedIds by remember { mutableStateOf(emptyList<String>()) }
        var selectedIds by remember(campsiteId) { mutableStateOf(listOfNotNull(campsiteId)) }
        var publishing by remember { mutableStateOf(false) }

        var lotteryName by remember { mutableStateOf("") }

        var registrationStart by remember { mutableStateOf("") }
        var registrationEnd by remember { mutableStateOf("") }

        // Store the number of winners entered by the owner.
        var numberOfWinners by remember { mutableStateOf("1") }
        // Empty means the waitlist has no capacity limit.
        var waitlistCapacity by remember { mutableStateOf("") }

        //  Store the booking period entered by the campsite owner.
        var bookingStart by remember { mutableStateOf("") }
        var bookingEnd by remember { mutableStateOf("") }


        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
        ) {
            Spacer(modifier = Modifier.height(24.dp))
            Text(
                text = if (otherCampsites == null) "CREATE LOTTERY" else "CREATE SHARED LOTTERY",
                style = MaterialTheme.typography.titleSmall,
                color = accessibilityColor(Color.DarkGray, MaterialTheme.colorScheme.onSurfaceVariant)
            )

            Spacer(modifier = Modifier.height(24.dp))
            // Hiral - [AI-08] OpenAI ChatGPT Implement US-02.04.02
            Text("Participating campsites")
            if (ownedCampsites.isEmpty()) {
                Text("Register a campsite before creating a lottery.")
            }
            ownedCampsites.forEach { campsite ->
                val id = campsite.id
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = id in selectedIds,
                        enabled = !publishing,
                        onCheckedChange = { checked ->
                            selectedIds = if (checked) selectedIds + id else selectedIds - id
                        }
                    )
                    Text(campsite.name)
                }
            }

            if (otherCampsites != null) {
                Text("Invite other owners by campsite")
                if (otherCampsites.isEmpty()) {
                    Text("No campsites from other owners are available to invite.")
                }
                otherCampsites.forEach { campsite ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(
                            checked = campsite.id in invitedIds,
                            enabled = !publishing,
                            onCheckedChange = { checked ->
                                invitedIds = if (checked) {
                                    invitedIds + campsite.id
                                } else {
                                    invitedIds - campsite.id
                                }
                            }
                        )
                        Text(campsite.name)
                    }
                }
                Spacer(modifier = Modifier.height(16.dp))
            }

            Text(
                text = "Lottery Name:",
                color = lotteryAccentColor
            )

            OutlinedTextField(
                value = lotteryName,
                onValueChange = { lotteryName = it },
                label = { Text("Lottery Name") },
                placeholder = { Text("Enter lottery name") },
                modifier = Modifier.fillMaxWidth(),
                singleLine = true
            )
            Spacer(modifier = Modifier.height(16.dp))

            Text(
                text = "Registration Period (YYYY-MM-DD HH:mm):",
                color = lotteryAccentColor
            )

            Spacer(modifier = Modifier.height(8.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            )// owner can enter the registration start and end here
            {
                OutlinedTextField(
                    value = registrationStart,
                    onValueChange = { registrationStart = it },
                    placeholder = { Text("Start date") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )

                Text("to")

                OutlinedTextField(
                    value = registrationEnd,
                    onValueChange = { registrationEnd = it },
                    placeholder = { Text("End date") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = "Booking Period (YYYY-MM-DD HH:mm):",
                color = lotteryAccentColor
            )

            Spacer(modifier = Modifier.height(8.dp))
            // owner can enter the booking start and end here
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                OutlinedTextField(
                    value = bookingStart,
                    onValueChange = { bookingStart = it },
                    placeholder = { Text("Start date") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )

                Text("to")

                OutlinedTextField(
                    value = bookingEnd,
                    onValueChange = { bookingEnd = it },
                    placeholder = { Text("End date") },
                    modifier = Modifier.weight(1f),
                    singleLine = true
                )
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Let the owner enter the number of winners.
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Number of Winners:",
                        color = lotteryAccentColor
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = numberOfWinners,
                        onValueChange = { numberOfWinners = it },
                        placeholder = { Text("0") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number
                        )
                    )
                }

                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Waitlist Limit:",
                        color = lotteryAccentColor
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedTextField(
                        value = waitlistCapacity,
                        onValueChange = { waitlistCapacity = it },
                        placeholder = { Text("Optional") },
                        modifier = Modifier.fillMaxWidth(),
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(
                            keyboardType = KeyboardType.Number
                        )
                    )
                }
            }
            Spacer(modifier = Modifier.height(24.dp))


            var message by remember { mutableStateOf("") }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                Button(
                    enabled = selectedIds.isNotEmpty() && !publishing &&
                        (otherCampsites == null || invitedIds.isNotEmpty()),
                    onClick = {
                    try {
                        // Parse registration dates and times using a fixed format.
                        val formatter = SimpleDateFormat(
                            "yyyy-MM-dd HH:mm", Locale.US
                        ).apply {
                            isLenient = false
                            timeZone = TimeZone.getTimeZone("America/Edmonton")
                        }

                        val start = formatter.parse(registrationStart)?.time
                            ?: throw IllegalArgumentException("Invalid start date")

                        val end = formatter.parse(registrationEnd)?.time
                            ?: throw IllegalArgumentException("Invalid end date")

                        require(start < end) {
                            "Registration end must be after start."
                        }

                        // Convert the booking dates to timestamps.
                        val bookingStartTime = formatter.parse(bookingStart)?.time
                            ?: throw IllegalArgumentException("Invalid booking start date")

                        val bookingEndTime = formatter.parse(bookingEnd)?.time
                            ?: throw IllegalArgumentException("Invalid booking end date")

                        // Check that the booking period is valid.
                        require(bookingStartTime > end) {
                            "Booking must start after registration ends."
                        }

                        require(bookingStartTime < bookingEndTime) {
                            "Booking end must be after booking start."
                        }

                        // Check that the owner entered a positive whole number.
                        val winnerCount = numberOfWinners.toIntOrNull()
                            ?: throw IllegalArgumentException("Enter a valid whole number of winners.")

                        require(winnerCount > 0) {
                            "Number of winners must be positive."
                        }

                        val capacity = if (waitlistCapacity.isBlank()) {
                            null
                        } else {
                            waitlistCapacity.toIntOrNull()
                        }

                        if (waitlistCapacity.isNotBlank() && (capacity == null || capacity <= 0)) {
                            message = "Waitlist capacity must be a positive whole number."
                        } else {
                            publishing = true
                            lotteryController.createLottery(
                                // Use the selected campsite ID instead of a fixed test ID.
                                lotteryName = lotteryName,
                                campsiteIds = selectedIds,
                                invitedCampsiteIds = invitedIds,
                                registrationStart = start,
                                registrationEnd = end,
                                bookingStart = bookingStartTime,
                                bookingEnd = bookingEndTime,
                                numberOfWinners = winnerCount,
                                waitlistCapacity = capacity,
                                // Navigate only after Firebase confirms the save.
                                onSuccess = { lotteryId ->
                                    publishing = false
                                    onLotteryCreated(lotteryId)
                                },

                                // Display an error if Firebase cannot save the lottery.
                                onFailure = { exception ->
                                    publishing = false
                                    message = "Failed to publish lottery: ${exception.message}"
                                }
                            )
                        }



                    } catch (e: IllegalArgumentException) {
                        publishing = false
                        message = e.message ?: "Invalid input."
                    } catch (e: java.text.ParseException) {
                        message = "Enter dates and times as YYYY-MM-DD HH:mm."
                    }
                },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = whiteLabelActionColor(LOTTERY_ACTION_GREEN),
                        contentColor = Color.White
                )
                ) {
                    Text("PUBLISH")
                }

                Button(
                    onClick = {
                        onBackClick()
                    },
                    modifier = Modifier.weight(1f),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.LightGray,
                        contentColor = Color.Black
                    )
                ) {
                    Text("BACK")
                }
            }

            if (message.isNotEmpty()) {
                Text(message)
            }


        }
    }

    @Composable
    fun LotteryDetailsView(
        lotteryId: String,
        onEditClick: (() -> Unit)?,
        onBackClick: () -> Unit,
        onWaitlistClick: (() -> Unit)? = null,
        onNotifyClick: (() -> Unit)? = null,
        campsiteNames: List<String> = emptyList(),
        canManage: Boolean = true
    ) {
        val lottery = lotteryController.getLotteryById(lotteryId)
        var declinedEntrants by remember(lotteryId) {
            mutableStateOf<List<String>>(emptyList())
        }

        var loadingDeclines by remember(lotteryId) {
            mutableStateOf(true)
        }

        var declineError by remember(lotteryId) {
            mutableStateOf("")
        }

        LaunchedEffect(lotteryId, canManage) {
            if (!canManage) {
                return@LaunchedEffect
            }
            loadingDeclines = true
            declineError = ""
            // AI Citation [AI-28]
            // OpenAI, ChatGPT assisted with owner-facing
            // declined entrant retrieval and progress display.
            // AI usage and citation documented in the GitHub Wiki.
            reservationOfferController.getDeclinedEntrants(
                lotteryId = lotteryId,
                onSuccess = { entrants ->
                    declinedEntrants = entrants
                    loadingDeclines = false
                },
                onError = { error ->
                    declineError = error
                    loadingDeclines = false
                }
            )
        }

        if (lottery == null) {
            Text("Lottery not found.")
            return
        }

        val registrationEnd = lottery.registrationEnd
        var lotteryFinished by remember(lotteryId, registrationEnd) {
            mutableStateOf(System.currentTimeMillis() >= registrationEnd)
        }
        LaunchedEffect(lotteryId, registrationEnd) {
            delay((registrationEnd - System.currentTimeMillis()).coerceAtLeast(0))
            lotteryFinished = true
        }

        val formatter = SimpleDateFormat(
            "yyyy-MM-dd HH:mm",
            Locale.US
        ).apply {
            timeZone = TimeZone.getTimeZone("America/Edmonton")
        }

        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Text(
                text = "LOTTERY DETAILS",
                style = MaterialTheme.typography.titleSmall,
                color = accessibilityColor(Color.DarkGray, MaterialTheme.colorScheme.onSurfaceVariant)
            )

            Spacer(modifier = Modifier.height(24.dp))

            Text(
                text = lottery.lotteryName,
                style = MaterialTheme.typography.headlineSmall
            )

            Spacer(modifier = Modifier.height(16.dp))

            Text("Participating campsites: ${(campsiteNames.ifEmpty { lottery.participatingCampsiteIds() }).joinToString()}")

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                "Registration Period: " +
                        formatter.format(Date(lottery.registrationStart)) +
                        " to " +
                        formatter.format(Date(lottery.registrationEnd))
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                "Booking Period: " +
                        formatter.format(Date(lottery.bookingStart)) +
                        " to " +
                        formatter.format(Date(lottery.bookingEnd))
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text("Number of Winners: ${lottery.numberOfWinners}")

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                "Waitlist Entrants: ${lottery.entrantCount}"
            )

            Spacer(modifier = Modifier.height(12.dp))

            Text(
                "Waitlist Limit: ${lottery.waitlistCapacity ?: "Unlimited"}"
            )

            Spacer(modifier = Modifier.height(24.dp))


            Text(
                text = when {
                    lottery.drawCompleted -> "Status: Winners drawn"
                    lotteryFinished -> "Status: Closed"
                    System.currentTimeMillis() < lottery.registrationStart ->
                        "Status: Registration upcoming"
                    else -> "Status: Registration open"
                },
                style = MaterialTheme.typography.bodyMedium
            )

            if (canManage) {
                Spacer(modifier = Modifier.height(24.dp))

                Text(
                    text = "Progress:",
                    color = lotteryAccentColor,
                    style = MaterialTheme.typography.titleMedium
                )

                Spacer(modifier = Modifier.height(12.dp))

                Text("Joined Waitlist: N/A")
                Spacer(modifier = Modifier.height(8.dp))

                Text("Selected: N/A")
                Spacer(modifier = Modifier.height(8.dp))

                Text("Reserved: N/A")
                Spacer(modifier = Modifier.height(8.dp))

                when {
                    loadingDeclines -> {
                        Text("Declined: Loading...")
                    }

                    declineError.isNotEmpty() -> {
                        Text(
                            text = "Declined: Unable to load",
                            color = MaterialTheme.colorScheme.error
                        )
                    }

                    else -> {
                        Text("Declined: ${declinedEntrants.size}")

                        declinedEntrants.forEach { entrantId ->
                            Text(
                                text = "Declined entrant: $entrantId",
                                style = MaterialTheme.typography.bodySmall
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(32.dp))



                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Button(
                        onClick = { onWaitlistClick?.invoke() },
                        enabled = onWaitlistClick != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("VIEW WAITLIST")
                    }

                    // AI Citation [AI-39]
                    // OpenAI, Codex, US 02.10.01 notify action, 2026-11-27. See the team AI Documentation Google Doc.
                    Button(
                        onClick = { onNotifyClick?.invoke() },
                        enabled = onNotifyClick != null,
                        modifier = Modifier.weight(1f)
                    ) {
                        Text("NOTIFY ENTRANTS")
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
            }

            onEditClick?.let { edit ->
                Spacer(modifier = Modifier.height(12.dp))

                if (lotteryFinished) {
                    Text(
                        text = "Lottery has already finished. Cannot edit details.",
                        style = MaterialTheme.typography.bodySmall
                    )
                } else {
                    Button(
                        onClick = edit,
                        modifier = Modifier.fillMaxWidth(0.5f),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = whiteLabelActionColor(LOTTERY_ACTION_GREEN),
                            contentColor = Color.White
                        )
                    ) {
                        Text("EDIT LOTTERY")
                    }
                }
            }

            Spacer(modifier = Modifier.height(24.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                Button(
                    onClick = onBackClick,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = Color.LightGray,
                        contentColor = Color.Black
                    )
                ) {
                    Text("BACK")
                }
            }
            Spacer(modifier = Modifier.height(24.dp))

        }
    }

    @Composable
    fun EditLotteryView(
        lotteryId: String,
        ownedCampsites: List<Campsite>,
        onSaveClick: () -> Unit,
        onBackClick: () -> Unit
    ) {
        val lottery = lotteryController.getLotteryById(lotteryId)
        if (lottery == null) {
            Text("Lottery not found.")
            return
        }

        LotteryEditForm(lottery, ownedCampsites, onSaveClick, onBackClick) { draft, success, failure ->
            lotteryController.updateLottery(
                lotteryId = draft.id,
                campsiteIds = draft.campsiteIds,
                lotteryName = draft.lotteryName,
                registrationStart = draft.registrationStart,
                registrationEnd = draft.registrationEnd,
                bookingStart = draft.bookingStart,
                bookingEnd = draft.bookingEnd,
                numberOfWinners = draft.numberOfWinners,
                waitlistCapacity = draft.waitlistCapacity,
                onSuccess = success,
                onFailure = failure
            )
        }
    }
}

/** Displays the edit form and submits a draft through the supplied save action. */
@Composable
internal fun LotteryEditForm(
    lottery: Lottery,
    ownedCampsites: List<Campsite>,
    onSaveClick: () -> Unit,
    onBackClick: () -> Unit,
    onSave: (Lottery, () -> Unit, (Exception) -> Unit) -> Unit
) {
    val lotteryId = lottery.id
    val formatter = SimpleDateFormat(
        "yyyy-MM-dd HH:mm",
        Locale.US
    ).apply {
        isLenient = false
        timeZone = TimeZone.getTimeZone("America/Edmonton")
    }

    var lotteryName by remember(lotteryId) {
        mutableStateOf(lottery.lotteryName)
    }

    var registrationStart by remember(lotteryId) {
        mutableStateOf(formatter.format(Date(lottery.registrationStart)))
    }

    var registrationEnd by remember(lotteryId) {
        mutableStateOf(formatter.format(Date(lottery.registrationEnd)))
    }

    var bookingStart by remember(lotteryId) {
        mutableStateOf(formatter.format(Date(lottery.bookingStart)))
    }

    var bookingEnd by remember(lotteryId) {
        mutableStateOf(formatter.format(Date(lottery.bookingEnd)))
    }

    var numberOfWinners by remember(lotteryId) {
        mutableStateOf(lottery.numberOfWinners.toString())
    }

    var waitlistCapacity by remember(lotteryId) {
        mutableStateOf(lottery.waitlistCapacity?.toString() ?: "")
    }

    // Message to show validation errors or update status.
    var message by remember(lotteryId) {
        mutableStateOf("")
    }

    val original = remember(lotteryId) { lottery }
    var selectedCampsiteIds by remember(lotteryId) {
        mutableStateOf(lottery.participatingCampsiteIds())
    }
    var saving by remember(lotteryId) { mutableStateOf(false) }
    var registrationStarted by remember(lottery.registrationStart) {
        mutableStateOf(System.currentTimeMillis() >= lottery.registrationStart)
    }
    LaunchedEffect(lottery.registrationStart) {
        delay(
            (lottery.registrationStart - System.currentTimeMillis()).coerceAtLeast(0)
        )
        registrationStarted = true
    }
    var lotteryFinished by remember(lottery.registrationEnd) {
        mutableStateOf(System.currentTimeMillis() >= lottery.registrationEnd)
    }
    LaunchedEffect(lottery.registrationEnd) {
        delay((lottery.registrationEnd - System.currentTimeMillis()).coerceAtLeast(0))
        lotteryFinished = true
    }
    val canEditSettings = !lotteryFinished && !registrationStarted && !lottery.drawCompleted &&
        lottery.drawStatus == "PENDING"

    // AI Citation [AI-21-Bhav]
    // OpenAI, Codex, 2026-11-29. Keeps capacity increases available during registration.
    // See Bhav's entry in the team AI Documentation Google Doc.
    val canEditCapacity = canEditSettings || (
        registrationStarted && !lotteryFinished && !lottery.drawCompleted &&
            lottery.drawStatus == "PENDING" && lottery.waitlistCapacity != null
        )

    BackHandler(enabled = saving) {}

    fun parseDate(text: String, saved: Long, field: String): Long {
        if (text == formatter.format(Date(saved))) {
            return saved
        }
        val position = java.text.ParsePosition(0)
        val date = formatter.parse(text, position)
        require(date != null && text.length == 16 && position.index == text.length) {
            "Enter a valid ${field.lowercase()} using YYYY-MM-DD HH:mm."
        }
        return date.time
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
    ) {
        Text(
            text = "EDIT LOTTERY",
            style = MaterialTheme.typography.titleSmall,
            color = accessibilityColor(Color.DarkGray, MaterialTheme.colorScheme.onSurfaceVariant)
        )

        Spacer(modifier = Modifier.height(24.dp))

        Text(
            text = "Lottery Name:",
            color = lotteryAccentColor
        )

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedTextField(
            value = lotteryName,
            onValueChange = { lotteryName = it },
            enabled = !saving && !lotteryFinished,
            modifier = Modifier.fillMaxWidth().testTag("lotteryEdit.lotteryName"),
            singleLine = true
        )

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Registration Period:",
            color = lotteryAccentColor
        )

        Text(
            text = "Format: YYYY-MM-DD HH:mm",
            style = MaterialTheme.typography.bodySmall,
            color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = if (canEditSettings) registrationStart else formatter.format(Date(lottery.registrationStart)),
                onValueChange = { registrationStart = it },
                placeholder = { Text("Start date") },
                modifier = Modifier.weight(1f).testTag("lotteryEdit.registrationStart"),
                singleLine = true,
                enabled = canEditSettings && !saving
            )

            Text("to")

            OutlinedTextField(
                value = if (canEditSettings) registrationEnd else formatter.format(Date(lottery.registrationEnd)),
                onValueChange = { registrationEnd = it },
                placeholder = { Text("End date") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = canEditSettings && !saving
            )
        }

        Spacer(modifier = Modifier.height(16.dp))

        Text(
            text = "Booking Period:",
            color = lotteryAccentColor
        )

        Text(
            text = "Format: YYYY-MM-DD HH:mm",
            style = MaterialTheme.typography.bodySmall,
            color = accessibilityColor(Color.Gray, MaterialTheme.colorScheme.onSurfaceVariant)
        )

        Spacer(modifier = Modifier.height(8.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            OutlinedTextField(
                value = if (canEditSettings) bookingStart else formatter.format(Date(lottery.bookingStart)),
                onValueChange = { bookingStart = it },
                placeholder = { Text("Start date") },
                modifier = Modifier.weight(1f).testTag("lotteryEdit.bookingStart"),
                singleLine = true,
                enabled = canEditSettings && !saving
            )

            Text("to")

            OutlinedTextField(
                value = if (canEditSettings) bookingEnd else formatter.format(Date(lottery.bookingEnd)),
                onValueChange = { bookingEnd = it },
                placeholder = { Text("End date") },
                modifier = Modifier.weight(1f),
                singleLine = true,
                enabled = canEditSettings && !saving
            )
        }
        Spacer(modifier = Modifier.height(16.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Number of Winners:",
                    color = lotteryAccentColor
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = if (canEditSettings) numberOfWinners else lottery.numberOfWinners.toString(),
                    onValueChange = { numberOfWinners = it },
                    modifier = Modifier.fillMaxWidth().testTag("lotteryEdit.numberOfWinners"),
                    singleLine = true,
                    enabled = canEditSettings && !saving,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    )
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Waitlist Limit:",
                    color = lotteryAccentColor
                )

                Spacer(modifier = Modifier.height(8.dp))

                OutlinedTextField(
                    value = if (canEditCapacity) waitlistCapacity else lottery.waitlistCapacity?.toString().orEmpty(),
                    onValueChange = { waitlistCapacity = it },
                    modifier = Modifier.fillMaxWidth().testTag("lotteryEdit.waitlistCapacity"),
                    singleLine = true,
                    placeholder = { Text("Unlimited") },
                    supportingText = if (registrationStarted && canEditCapacity) {
                        { Text("You can only increase the limit after registration opens.") }
                    } else {
                        null
                    },
                    enabled = canEditCapacity && !saving,
                    keyboardOptions = KeyboardOptions(
                        keyboardType = KeyboardType.Number
                    )
                )
            }
        }
        Spacer(modifier = Modifier.height(16.dp))
        // Hiral - [AI-09] OpenAI ChatGPT Implement lottery listing edits
        Text("Participating campsites", color = lotteryAccentColor)
        val currentCampsiteIds = if (canEditSettings) {
            selectedCampsiteIds
        } else {
            lottery.participatingCampsiteIds()
        }
        ownedCampsites.forEach { campsite ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                Checkbox(
                    checked = campsite.id in currentCampsiteIds,
                    enabled = canEditSettings && !saving,
                    onCheckedChange = { checked ->
                        selectedCampsiteIds = if (checked) {
                            selectedCampsiteIds + campsite.id
                        } else {
                            selectedCampsiteIds - campsite.id
                        }
                    }
                )
                Text(campsite.name.ifBlank { campsite.id })
            }
        }
        // AI Citation [AI-22-Bhav]. See Bhav's entry in the team AI Documentation Google Doc.
        if (lotteryFinished) {
            Text("Lottery has already finished. Cannot edit details.")
        } else if (!canEditSettings && canEditCapacity) {
            Text("Registration is open. Dates, winner count, and participating campsites are locked.")
        } else if (!canEditSettings) {
            Text("Lottery settings are locked. You can still edit the name.")
        }

        Spacer(modifier = Modifier.height(24.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                enabled = !saving && !lotteryFinished,
                onClick = {
                    try {
                        val settings = if (canEditSettings) original else lottery
                        val start = if (canEditSettings) {
                            parseDate(registrationStart, settings.registrationStart, "registration start")
                        } else {
                            settings.registrationStart
                        }
                        val end = if (canEditSettings) {
                            parseDate(registrationEnd, settings.registrationEnd, "registration end")
                        } else {
                            settings.registrationEnd
                        }
                        val bookingStartTime = if (canEditSettings) {
                            parseDate(bookingStart, settings.bookingStart, "booking start")
                        } else {
                            settings.bookingStart
                        }
                        val bookingEndTime = if (canEditSettings) {
                            parseDate(bookingEnd, settings.bookingEnd, "booking end")
                        } else {
                            settings.bookingEnd
                        }
                        val winners = if (canEditSettings) {
                            numberOfWinners.toIntOrNull()
                                ?: throw IllegalArgumentException("Invalid number of winners.")
                        } else {
                            settings.numberOfWinners
                        }
                        val capacity = when {
                            !canEditCapacity -> settings.waitlistCapacity
                            waitlistCapacity.isBlank() -> null
                            else -> waitlistCapacity.toIntOrNull()
                                ?: throw IllegalArgumentException("Invalid waitlist limit.")
                        }

                        message = ""
                        saving = true
                        val editedName = lotteryName
                        val draft = Lottery(lotteryId).apply {
                            campsiteIds = currentCampsiteIds
                            this.lotteryName = editedName
                            this.registrationStart = start
                            this.registrationEnd = end
                            this.bookingStart = bookingStartTime
                            this.bookingEnd = bookingEndTime
                            this.numberOfWinners = winners
                            this.waitlistCapacity = capacity
                        }
                        onSave(
                            draft,
                            {
                                saving = false
                                onSaveClick()
                            },
                            { exception ->
                                saving = false
                                message = exception.message ?: "Unable to save lottery changes."
                            }
                        )
                    } catch (exception: IllegalArgumentException) {
                        saving = false
                        message = exception.message ?: "Invalid lottery information."
                    }
                },
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = whiteLabelActionColor(LOTTERY_ACTION_GREEN),
                    contentColor = Color.White
                )
            ) {
                Text(if (saving) "SAVING…" else "SAVE")
            }

            Button(
                enabled = !saving,
                onClick = onBackClick,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.buttonColors(
                    containerColor = Color.LightGray,
                    contentColor = Color.Black
                )
            ) {
                Text("BACK")
            }
        }
        if (message.isNotEmpty()) {
            Spacer(modifier = Modifier.height(12.dp))

            Text(
                text = message,
                color = accessibilityColor(LOTTERY_ACTION_GREEN, MaterialTheme.colorScheme.primary)
            )
        }
    }
}
