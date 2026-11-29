// Lets a winning entrant view live date availability and confirm a campsite reservation.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private const val AVAILABILITY_REFRESH_INTERVAL_MS = 10_000L
private const val MILLIS_PER_DAY = 86_400_000L
private val BOOKED_DATE_COLOR = Color(0xFFEA4040)
private val SELECTED_DATE_COLOR = Color(0xFFF18A00)

/** Identifies the month currently shown in the winning entrant's calendar. */
internal data class ReservationBookingMonth(val year: Int, val monthIndex: Int) {
    init {
        require(monthIndex in Calendar.JANUARY..Calendar.DECEMBER)
    }
}

/**
 * Builds the monthly calendar and verifies the selected stay before confirmation.
 *
 * A calendar day represents one night. The checkout day is exclusive, matching
 * the reservation transaction and the existing owner booking calendar.
 */
internal object LotteryBookingPickerController {
    fun monthFor(timeMillis: Long, timeZone: TimeZone): ReservationBookingMonth {
        val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = timeMillis }
        return ReservationBookingMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH))
    }

    fun shiftMonth(month: ReservationBookingMonth, amount: Int): ReservationBookingMonth {
        val calendar = Calendar.getInstance().apply {
            clear()
            set(month.year, month.monthIndex, 1)
            add(Calendar.MONTH, amount)
        }
        return ReservationBookingMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH))
    }

    fun daysInMonth(month: ReservationBookingMonth, timeZone: TimeZone): Int {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, 1)
        }.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    fun firstDayOffset(month: ReservationBookingMonth, timeZone: TimeZone): Int {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, 1)
        }.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
    }

    // AI Citation [AI-54]. Uses the same local day boundary as Firebase.
    // See Bhav's entry in the team AI Documentation Google Doc.
    fun dayStartMillis(month: ReservationBookingMonth, dayOfMonth: Int, timeZone: TimeZone): Long {
        val wallMidnight = Calendar.getInstance(TimeZone.getTimeZone("UTC")).apply {
            clear()
            set(month.year, month.monthIndex, dayOfMonth, 0, 0, 0)
        }.timeInMillis

        // Offsets on either side of the date bracket a midnight transition.
        val before = wallMidnight - timeZone.getOffset(wallMidnight - MILLIS_PER_DAY)
        val after = wallMidnight - timeZone.getOffset(wallMidnight + MILLIS_PER_DAY)
        var first = minOf(before, after)
        var last = maxOf(before, after)
        if (first + timeZone.getOffset(first) >= wallMidnight) {
            return first // Prefer the earlier instant when midnight repeats.
        }
        // When midnight is skipped, find the instant the local date begins.
        while (first < last) {
            val middle = first + (last - first) / 2
            if (middle + timeZone.getOffset(middle) >= wallMidnight) {
                last = middle
            } else {
                first = middle + 1
            }
        }
        return first
    }

    fun dayStartMillis(timeMillis: Long, timeZone: TimeZone): Long =
        dayStartWithOffset(timeMillis, timeZone, 0)

    /** Returns the days that can start a one-night stay in the displayed month. */
    fun availableDayStarts(
        month: ReservationBookingMonth,
        availability: LotteryBookingAvailability,
        timeZone: TimeZone,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<Long> {
        val firstFutureDay = nextDayStart(nowMillis, timeZone)
        return buildSet {
            for (day in 1..daysInMonth(month, timeZone)) {
                val start = dayStartMillis(month, day, timeZone)
                val end = nextDayStart(start, timeZone)
                if (start >= firstFutureDay &&
                    start >= availability.bookingStartMillis &&
                    end <= availability.bookingEndMillis &&
                    availability.bookedPeriods.none { period ->
                        start < period.endMillis && period.startMillis < end
                    }
                ) {
                    add(start)
                }
            }
        }
    }

    /**
     * Returns valid exclusive checkout dates after the selected check-in date.
     *
     * A checkout boundary can be booked or outside the check-in range because no
     * stay occupies that date. It only needs every preceding night to be free.
     */
    fun availableCheckoutDayStarts(
        month: ReservationBookingMonth,
        checkInMillis: Long,
        availability: LotteryBookingAvailability,
        timeZone: TimeZone,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<Long> {
        if (checkInMillis <= 0L) {
            return emptySet()
        }
        return buildSet {
            for (day in 1..daysInMonth(month, timeZone)) {
                val checkout = dayStartMillis(month, day, timeZone)
                if (checkout > checkInMillis && isAvailableStay(
                        checkInMillis,
                        checkout,
                        availability,
                        timeZone,
                        nowMillis
                    )
                ) {
                    add(checkout)
                }
            }
        }
    }

    /** Returns whether there is at least one future night that the entrant can book. */
    fun hasAnyAvailableCheckIn(
        availability: LotteryBookingAvailability,
        timeZone: TimeZone,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        if (availability.bookingStartMillis >= availability.bookingEndMillis) {
            return false
        }
        var month = monthFor(availability.bookingStartMillis, timeZone)
        val finalMonth = monthFor(availability.bookingEndMillis, timeZone)
        while (true) {
            if (availableDayStarts(month, availability, timeZone, nowMillis).isNotEmpty()) {
                return true
            }
            if (month == finalMonth) {
                return false
            }
            month = shiftMonth(month, 1)
        }
    }

    /** Returns whether every night from check-in up to checkout is currently available. */
    fun isAvailableStay(
        checkInMillis: Long,
        checkoutMillis: Long,
        availability: LotteryBookingAvailability,
        timeZone: TimeZone,
        nowMillis: Long = System.currentTimeMillis()
    ): Boolean {
        val firstFutureDay = nextDayStart(nowMillis, timeZone)
        if (checkInMillis < firstFutureDay || checkInMillis >= checkoutMillis ||
            checkInMillis != dayStartMillis(checkInMillis, timeZone) ||
            checkoutMillis != dayStartMillis(checkoutMillis, timeZone)
        ) {
            return false
        }
        var night = checkInMillis
        while (night < checkoutMillis) {
            val nextNight = nextDayStart(night, timeZone)
            if (night < availability.bookingStartMillis ||
                nextNight > availability.bookingEndMillis ||
                availability.bookedPeriods.any { period ->
                    night < period.endMillis && period.startMillis < nextNight
                }
            ) {
                return false
            }
            night = nextNight
        }
        return true
    }

    private fun nextDayStart(timeMillis: Long, timeZone: TimeZone): Long =
        dayStartWithOffset(timeMillis, timeZone, 1)

    private fun dayStartWithOffset(timeMillis: Long, timeZone: TimeZone, dayOffset: Int): Long {
        val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = timeMillis }
        return dayStartMillis(
            ReservationBookingMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH)),
            calendar.get(Calendar.DAY_OF_MONTH) + dayOffset,
            timeZone
        )
    }
}

// AI Citation [AI-54]
// OpenAI, Codex, US 01.05.01, 2026-11-28. Passes the saved confirmation from the picker.
// See Bhav's entry in the team AI Documentation Google Doc.
/** Opens the full-screen reservation-date flow from a winning entrant's campsite. */
@Composable
internal fun LotteryBookingPicker(
    lottery: Lottery,
    campsite: Campsite,
    controller: ReservationOfferController,
    lotteryCampsites: List<Campsite> = emptyList(),
    onConfirmed: (ReservationConfirmation, Campsite) -> Unit,
    onDecline: () -> Unit
) {
    // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
    var open by rememberSaveable(lottery.id, campsite.id) { mutableStateOf(false) }
    var selectedId by rememberSaveable(lottery.id, campsite.id) { mutableStateOf(campsite.id) }
    val campsiteIds = lottery.participatingCampsiteIds()
    val options = (listOf(campsite) + lotteryCampsites)
        .filter { it.id == campsite.id || it.id in campsiteIds }
        .distinctBy { it.id }
    val selected = options.firstOrNull { it.id == selectedId } ?: campsite

    Button(
        onClick = { open = true },
        modifier = Modifier.fillMaxWidth(),
        enabled = lottery.bookingStart < lottery.bookingEnd
    ) {
        Text("View Available Dates")
    }

    // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
    if (open) {
        key(selected.id) {
            ReservationDateSelectionDialog(
                lottery = lottery,
                campsite = selected,
                campsiteOptions = options,
                otherCampsiteNames = options.filter { it.id != selected.id }.map { it.name },
                onSelectCampsite = { selectedId = it },
                controller = controller,
                onDismiss = { open = false },
                onConfirmed = {
                    open = false
                    onConfirmed(it, selected)
                },
                onDecline = {
                    open = false
                    onDecline()
                }
            )
        }
    }
}

// AI Citation [AI-53]
// OpenAI, Codex, US 01.03.01, 2026-11-28. Reuses the calendar from a push tap.
// See the team AI Documentation Google Doc.
/** Renders the winner's calendar and refreshes date availability from Firebase. */
@Composable
internal fun ReservationDateSelectionDialog(
    lottery: Lottery,
    campsite: Campsite,
    controller: ReservationBookingGateway,
    otherCampsiteNames: List<String> = emptyList(),
    campsiteOptions: List<Campsite> = emptyList(),
    onSelectCampsite: (String) -> Unit = {},
    onDismiss: () -> Unit,
    onConfirmed: (ReservationConfirmation) -> Unit,
    onDecline: (() -> Unit)? = null
) {
    val timeZone = remember { TimeZone.getDefault() }
    var availability by remember(lottery.id, campsite.id) {
        mutableStateOf<LotteryBookingAvailability?>(null)
    }
    var loading by remember(lottery.id, campsite.id) { mutableStateOf(true) }
    var refreshError by remember(lottery.id, campsite.id) { mutableStateOf<String?>(null) }
    var confirming by remember(lottery.id, campsite.id) { mutableStateOf(false) }
    var confirmationError by remember(lottery.id, campsite.id) { mutableStateOf<String?>(null) }
    var availabilityRequest by remember(lottery.id, campsite.id) { mutableIntStateOf(0) }

    // AI Citation [AI-55] (Bhav Saluja). Blocks confirmation until a refresh succeeds.
    // See the team AI Documentation Google Doc.
    fun refreshAvailability() {
        val request = ++availabilityRequest
        loading = true
        controller.getBookingAvailability(
            lotteryId = lottery.id,
            campsiteId = campsite.id,
            onSuccess = { result ->
                if (request == availabilityRequest) {
                    availability = result
                    loading = false
                    refreshError = null
                }
            },
            onError = { message ->
                if (request == availabilityRequest) {
                    loading = false
                    refreshError = message
                }
            }
        )
    }

    DisposableEffect(lottery.id, campsite.id) {
        val listener = controller.listenForBookingAvailabilityChanges(
            lotteryId = lottery.id,
            onChanged = ::refreshAvailability,
            onError = { refreshError = it }
        )
        onDispose { listener?.remove() }
    }

    LaunchedEffect(lottery.id, campsite.id) {
        refreshAvailability()
        while (isActive) {
            delay(AVAILABILITY_REFRESH_INTERVAL_MS)
            if (!loading) {
                refreshAvailability()
            }
        }
    }

    val currentAvailability = availability

    Dialog(
        onDismissRequest = {
            if (!confirming) {
                onDismiss()
            }
        },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        // AI Citation [AI-45] Anthropic, Claude Code, opaque date dialog. See the AI Documentation.
        // A full-screen dialog has no surface of its own, so the screen behind it showed through.
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background)
                .verticalScroll(rememberScrollState())
                .padding(16.dp)
                .testTag("ReservationDatePicker"),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            TextButton(onClick = onDismiss, enabled = !confirming) {
                Text("‹ Back")
            }
            Text(
                text = "Select Reservation Dates",
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
            // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
            if (campsiteOptions.isEmpty()) {
                Text(campsite.name.ifBlank { "Campsite" }, style = MaterialTheme.typography.titleMedium)
            } else {
                Text("Choose a campsite:")
                campsiteOptions.forEach { option ->
                    Row(
                        modifier = Modifier.fillMaxWidth().selectable(
                            selected = option.id == campsite.id,
                            enabled = !confirming,
                            role = Role.RadioButton,
                            onClick = { onSelectCampsite(option.id) }
                        ),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        RadioButton(selected = option.id == campsite.id, onClick = null)
                        Text(option.name.ifBlank { "Campsite ${option.id}" })
                    }
                }
            }
            when {
                loading && currentAvailability == null -> {
                    Box(
                        modifier = Modifier.fillMaxWidth().height(280.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator()
                    }
                }

                currentAvailability != null -> {
                    ReservationDateSelectionContent(
                        availability = currentAvailability,
                        timeZone = timeZone,
                        otherCampsiteNames = otherCampsiteNames,
                        confirming = confirming,
                        availabilityReady = !loading && refreshError == null,
                        confirmationError = confirmationError,
                        maxGuests = campsite.maxOccupancy.coerceAtLeast(1),
                        onConfirm = { checkInMillis, checkoutMillis, guests, rulesVersion ->
                            if (!loading && refreshError == null && !confirming &&
                                availability?.rules?.version == rulesVersion
                            ) {
                                // Hiral - [AI-013] OpenAI ChatGPT Implementing Entrant lottery list viewing, Available dates, Reserve notifications and Reservations CSV Downloadable
                                confirming = true
                                confirmationError = null
                                controller.confirmBooking(
                                    lotteryId = lottery.id,
                                    campsiteId = campsite.id,
                                    start = checkInMillis,
                                    end = checkoutMillis,
                                    numberOfGuests = guests,
                                    bookingTimeZone = timeZone.id,
                                    rulesVersion = rulesVersion,
                                    onSuccess = onConfirmed,
                                    onError = { message, rulesChanged ->
                                        confirming = false
                                        confirmationError = message
                                        if (rulesChanged) {
                                            availability = availability?.copy(rules = null)
                                        }
                                        refreshAvailability()
                                    }
                                )
                            }
                        },
                        onDecline = onDecline
                    )
                    if (currentAvailability.rules == null) {
                        TextButton(onClick = ::refreshAvailability) { Text("Reload campsite rules") }
                    }
                }
            }
            refreshError?.let {
                Text("Could not refresh dates and campsite rules. $it", color = MaterialTheme.colorScheme.error)
                OutlinedButton(onClick = ::refreshAvailability, enabled = !loading && !confirming) {
                    Text("Retry availability")
                }
            }
            if (currentAvailability != null && loading) {
                Text("Updating availability…", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

// AI Citation [AI-54] [AI-55] (Bhav Saluja).
// OpenAI, Codex, US 01.05.01, 2026-11-28. Requires the current policy and a valid guest count.
// See Bhav's entry in the team AI Documentation Google Doc.
/** Renders the calendar, guest count, and policy to acknowledge. */
@Composable
internal fun ReservationDateSelectionContent(
    availability: LotteryBookingAvailability,
    timeZone: TimeZone,
    otherCampsiteNames: List<String> = emptyList(),
    confirming: Boolean = false,
    availabilityReady: Boolean = true,
    confirmationError: String? = null,
    nowMillis: Long = System.currentTimeMillis(),
    maxGuests: Int = 1,
    onConfirm: (Long, Long, Int, String) -> Unit,
    onDecline: (() -> Unit)?
) {
    val dates = remember(availability) { availability.copy(rules = null) }
    var checkInMillis by remember(dates) {
        mutableLongStateOf(0L)
    }
    var checkoutMillis by remember(dates) {
        mutableLongStateOf(0L)
    }
    val rules = availability.rules
    var acknowledged by remember(rules?.version) { mutableStateOf(false) }
    var guestText by rememberSaveable { mutableStateOf("") }
    val numberOfGuests = guestText.toIntOrNull()?.takeIf { it in 1..maxGuests }
    var visibleMonth by remember(availability.bookingStartMillis, availability.bookingEndMillis) {
        mutableStateOf(LotteryBookingPickerController.monthFor(availability.bookingStartMillis, timeZone))
    }
    val checkInDays = LotteryBookingPickerController.availableDayStarts(
        visibleMonth,
        availability,
        timeZone,
        nowMillis
    )
    val choosingCheckout = checkInMillis > 0L && checkoutMillis == 0L
    val checkoutDays = if (choosingCheckout) {
        LotteryBookingPickerController.availableCheckoutDayStarts(
            visibleMonth,
            checkInMillis,
            availability,
            timeZone,
            nowMillis
        )
    } else {
        emptySet()
    }
    val isSelectionComplete = checkInMillis > 0L && checkoutMillis > checkInMillis &&
        LotteryBookingPickerController.isAvailableStay(
            checkInMillis,
            checkoutMillis,
            availability,
            timeZone,
            nowMillis
        )
    val dateFormat = remember { SimpleDateFormat("MMM d, yyyy", Locale.getDefault()) }

    if (!LotteryBookingPickerController.hasAnyAvailableCheckIn(availability, timeZone, nowMillis)) {
        NoAvailableDates(otherCampsiteNames, onDecline)
        return
    }

    Text(
        if (choosingCheckout) {
            "Choose a check-out date. A booked date can still be a valid check-out boundary."
        } else {
            "Choose a check-in date. Booked and owner-blocked dates are unavailable."
        }
    )
    ReservationMonthHeader(
        visibleMonth = visibleMonth,
        timeZone = timeZone,
        onPreviousMonth = {
            visibleMonth = LotteryBookingPickerController.shiftMonth(visibleMonth, -1)
        },
        onNextMonth = {
            visibleMonth = LotteryBookingPickerController.shiftMonth(visibleMonth, 1)
        }
    )
    ReservationCalendar(
        month = visibleMonth,
        checkInDays = checkInDays,
        checkoutDays = checkoutDays,
        choosingCheckout = choosingCheckout,
        availability = availability,
        checkInMillis = checkInMillis,
        checkoutMillis = checkoutMillis,
        timeZone = timeZone,
        onSelectDay = { selectedDay ->
            if (choosingCheckout) {
                checkoutMillis = selectedDay
            } else {
                checkInMillis = selectedDay
                checkoutMillis = 0L
            }
        }
    )
    CalendarDateLegend(
        CalendarDateStatus.AVAILABLE,
        CalendarDateStatus.BOOKED,
        CalendarDateStatus.UNAVAILABLE,
        CalendarDateStatus.SELECTED
    )
    if (checkInMillis > 0L) {
        Text(
            if (checkoutMillis > checkInMillis) {
                "Check-in: ${dateFormat.format(checkInMillis)}\n" +
                    "Check-out: ${dateFormat.format(checkoutMillis)}"
            } else {
                "Check-in: ${dateFormat.format(checkInMillis)}\nSelect a check-out date."
            }
        )
    }
    if (choosingCheckout) {
        TextButton(onClick = {
            checkInMillis = 0L
            checkoutMillis = 0L
        }) {
            Text("Change check-in date")
        }
    }
    if (isSelectionComplete) {
        OutlinedTextField(
            value = guestText,
            onValueChange = { value ->
                if (value.all { it in '0'..'9' }) {
                    guestText = value
                }
            },
            label = { Text("Number of guests") },
            supportingText = { Text("Maximum $maxGuests") },
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
            isError = numberOfGuests == null,
            enabled = !confirming,
            singleLine = true,
            modifier = Modifier.fillMaxWidth().testTag("ReservationGuestCount")
        )
    }
    if (rules != null) {
        Text("Campsite rules and policies", style = MaterialTheme.typography.titleMedium)
        Text(rules.text.ifBlank { "The owner has not provided campsite rules or policies." })
        Row(
            modifier = Modifier.fillMaxWidth().toggleable(
                value = acknowledged,
                enabled = !confirming,
                role = Role.Checkbox,
                onValueChange = { acknowledged = it }
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Checkbox(checked = acknowledged, onCheckedChange = null, enabled = !confirming)
            Text("I have read and agree to the campsite rules and policies.")
        }
    }
    confirmationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
    val canConfirm = isSelectionComplete && numberOfGuests != null &&
        rules != null && acknowledged && availabilityReady && !confirming
    Button(
        onClick = {
            if (rules != null && numberOfGuests != null && canConfirm) {
                onConfirm(checkInMillis, checkoutMillis, numberOfGuests, rules.version)
            }
        },
        enabled = canConfirm,
        modifier = Modifier.fillMaxWidth().testTag("ConfirmReservation")
    ) {
        Text(if (confirming) "Confirming…" else "Confirm Reservation")
    }
    if (onDecline != null) {
        OutlinedButton(
            onClick = onDecline,
            enabled = !confirming,
            modifier = Modifier.fillMaxWidth()
        ) {
            Text("Decline")
        }
    }
}

@Composable
private fun ReservationMonthHeader(
    visibleMonth: ReservationBookingMonth,
    timeZone: TimeZone,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit
) {
    val formatter = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val firstDay = LotteryBookingPickerController.dayStartMillis(visibleMonth, 1, timeZone)
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        TextButton(onClick = onPreviousMonth) { Text("<") }
        Text(formatter.format(firstDay), fontWeight = FontWeight.Bold)
        TextButton(onClick = onNextMonth) { Text(">") }
    }
}

@Composable
private fun ReservationCalendar(
    month: ReservationBookingMonth,
    checkInDays: Set<Long>,
    checkoutDays: Set<Long>,
    choosingCheckout: Boolean,
    availability: LotteryBookingAvailability,
    checkInMillis: Long,
    checkoutMillis: Long,
    timeZone: TimeZone,
    onSelectDay: (Long) -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa").forEach { weekday ->
            Text(
                weekday,
                modifier = Modifier.weight(1f),
                textAlign = TextAlign.Center,
                style = MaterialTheme.typography.labelMedium
            )
        }
    }
    val daysInMonth = LotteryBookingPickerController.daysInMonth(month, timeZone)
    val firstDayOffset = LotteryBookingPickerController.firstDayOffset(month, timeZone)
    val weekCount = (firstDayOffset + daysInMonth + 6) / 7
    repeat(weekCount) { week ->
        Row(modifier = Modifier.fillMaxWidth()) {
            repeat(7) { weekday ->
                val dayOfMonth = week * 7 + weekday - firstDayOffset + 1
                if (dayOfMonth !in 1..daysInMonth) {
                    Spacer(modifier = Modifier.weight(1f).height(46.dp))
                } else {
                    val dayStart = LotteryBookingPickerController.dayStartMillis(month, dayOfMonth, timeZone)
                    val isCheckInDay = dayStart in checkInDays
                    val isCheckoutDay = dayStart in checkoutDays
                    val isSelectable = if (choosingCheckout) isCheckoutDay else isCheckInDay
                    val isBooked = availability.bookedPeriods.any { period ->
                        dayStart < period.endMillis && period.startMillis <
                            LotteryBookingPickerController.dayStartMillis(
                                LotteryBookingPickerController.monthFor(dayStart, timeZone),
                                Calendar.getInstance(timeZone).apply { timeInMillis = dayStart }
                                    .get(Calendar.DAY_OF_MONTH) + 1,
                                timeZone
                            )
                    }
                    val isSelected = dayStart == checkInMillis || dayStart == checkoutMillis ||
                        (checkInMillis > 0L && checkoutMillis > checkInMillis &&
                            dayStart > checkInMillis && dayStart < checkoutMillis)
                    val status = when {
                        isSelected -> CalendarDateStatus.SELECTED
                        // AI Citation [AI-58]
                        // OpenAI, Codex, US WF.01.01 follow-up, 2026-11-29. Uses current-step availability.
                        // See Bhav's entry in the team AI Documentation Google Doc.
                        isSelectable -> CalendarDateStatus.AVAILABLE
                        isBooked -> CalendarDateStatus.BOOKED
                        else -> CalendarDateStatus.UNAVAILABLE
                    }
                    ReservationCalendarDay(dayOfMonth, dayStart, status, isSelectable, onSelectDay)
                }
            }
        }
    }
}

/** Presents a date's booking status without relying on its background color. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.ReservationCalendarDay(
    dayOfMonth: Int,
    dayStart: Long,
    status: CalendarDateStatus,
    isSelectable: Boolean,
    onSelectDay: (Long) -> Unit
) {
    val colors = MaterialTheme.colorScheme
    val background = when (status) {
        CalendarDateStatus.AVAILABLE -> accessibilityColor(RESERVATION_ACTION_GREEN, colors.primary)
        CalendarDateStatus.BOOKED -> accessibilityColor(BOOKED_DATE_COLOR, colors.tertiary)
        CalendarDateStatus.UNAVAILABLE -> accessibilityColor(Color.White, colors.surfaceVariant)
        CalendarDateStatus.SELECTED -> accessibilityColor(SELECTED_DATE_COLOR, colors.secondary)
    }
    val foreground = when (status) {
        CalendarDateStatus.AVAILABLE -> accessibilityColor(Color.White, colors.onPrimary)
        CalendarDateStatus.BOOKED -> accessibilityColor(Color.Black, colors.onTertiary)
        CalendarDateStatus.UNAVAILABLE -> accessibilityColor(Color.Black, colors.onSurfaceVariant)
        CalendarDateStatus.SELECTED -> accessibilityColor(Color.Black, colors.onSecondary)
    }
    val statusLabel = stringResource(status.label)
    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 46.dp)
            .padding(2.dp)
            .clip(RoundedCornerShape(6.dp))
            .background(background)
            .clickable(enabled = isSelectable) { onSelectDay(dayStart) }
            .semantics {
                selected = status == CalendarDateStatus.SELECTED
                stateDescription = statusLabel
            }
            .testTag("ReservationDate_$dayStart"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(dayOfMonth.toString(), color = foreground, style = MaterialTheme.typography.bodyMedium)
        CalendarDateMarker(status, foreground)
    }
}

@Composable
private fun NoAvailableDates(otherCampsiteNames: List<String>, onDecline: (() -> Unit)?) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 72.dp)
            .testTag("NoAvailableReservationDates"),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("No Available Dates", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
        Text(
            "All reservation dates for this campsite have been booked or blocked by the owner.",
            textAlign = TextAlign.Center
        )
        Text(
            when {
                otherCampsiteNames.isEmpty() ->
                    "You can no longer make a reservation for this lottery."
                onDecline == null ->
                    "Use Back to check ${otherCampsiteNames.joinToString()}."
                else ->
                    "Use Back to check ${otherCampsiteNames.joinToString()} before declining this lottery offer."
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall
        )
        if (onDecline != null) {
            OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth()) {
                Text("Decline")
            }
        }
    }
}
