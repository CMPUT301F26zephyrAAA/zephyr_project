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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.RadioButton
import androidx.compose.material3.RadioButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

private const val AVAILABILITY_REFRESH_INTERVAL_MS = 10_000L
private val AvailableReservationDateColor = ReservationActionGreen
private val CheckoutReservationDateColor = ReservationActionGreen
private val BookedReservationDateColor = Color(0xFFEA4040)
private val BlockedReservationDateColor = Color.White
private val SelectedReservationDateColor = Color(0xFFF18A00)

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

    fun dayStartMillis(month: ReservationBookingMonth, dayOfMonth: Int, timeZone: TimeZone): Long {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, dayOfMonth, 0, 0, 0)
        }.timeInMillis
    }

    fun dayStartMillis(timeMillis: Long, timeZone: TimeZone): Long {
        return Calendar.getInstance(timeZone).apply {
            timeInMillis = timeMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /** Returns the days that can start a one-night stay in the displayed month. */
    fun availableDayStarts(
        month: ReservationBookingMonth,
        availability: LotteryBookingAvailability,
        timeZone: TimeZone,
        nowMillis: Long = System.currentTimeMillis()
    ): Set<Long> {
        val firstFutureDay = nextDayStart(dayStartMillis(nowMillis, timeZone), timeZone)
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
        if (checkInMillis >= checkoutMillis) {
            return false
        }
        var night = checkInMillis
        while (night < checkoutMillis) {
            val nextNight = nextDayStart(night, timeZone)
            if (night < nextDayStart(dayStartMillis(nowMillis, timeZone), timeZone) ||
                night < availability.bookingStartMillis ||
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

    private fun nextDayStart(dayStart: Long, timeZone: TimeZone): Long {
        return Calendar.getInstance(timeZone).apply {
            timeInMillis = dayStart
            add(Calendar.DAY_OF_MONTH, 1)
        }.timeInMillis
    }
}

/** Opens the winning entrant's booking and campsite selection. */
@Composable
internal fun LotteryBookingPicker(
    lottery: Lottery,
    campsite: Campsite,
    controller: ReservationOfferController,
    lotteryCampsites: List<Campsite> = emptyList(),
    onConfirmed: (ReservationReceipt) -> Unit,
    onDecline: () -> Unit
) {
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

    if (open) {
        key(selected.id) {
            ReservationDateSelectionDialog(
                lottery = lottery,
                campsite = selected,
                campsiteOptions = options,
                onSelectCampsite = { selectedId = it },
                controller = controller,
                onDismiss = { open = false },
                onConfirmed = {
                    open = false
                    onConfirmed(it)
                },
                onDecline = {
                    open = false
                    onDecline()
                }
            )
        }
    }
}

/** Presents the live calendar and requires a separate rules confirmation before booking. */
@Composable
private fun ReservationDateSelectionDialog(
    lottery: Lottery,
    campsite: Campsite,
    campsiteOptions: List<Campsite>,
    onSelectCampsite: (String) -> Unit,
    controller: ReservationOfferController,
    onDismiss: () -> Unit,
    onConfirmed: (ReservationReceipt) -> Unit,
    onDecline: () -> Unit
) {
    val timeZone = remember { TimeZone.getDefault() }
    var availability by remember { mutableStateOf<LotteryBookingAvailability?>(null) }
    var loading by remember { mutableStateOf(true) }
    var loadError by remember { mutableStateOf<String?>(null) }
    var bookingError by remember { mutableStateOf<String?>(null) }
    var confirming by remember { mutableStateOf(false) }
    var guests by rememberSaveable { mutableStateOf("") }
    var pendingStay by remember { mutableStateOf<Pair<Long, Long>?>(null) }
    val guestCount = guests.toIntOrNull()?.takeIf { it in 1..campsite.maxOccupancy }

    fun refreshAvailability() {
        controller.getBookingAvailability(
            lotteryId = lottery.id,
            campsiteId = campsite.id,
            onSuccess = { result ->
                availability = result
                loading = false
                loadError = null
            },
            onError = { message ->
                loading = false
                loadError = message
            }
        )
    }

    DisposableEffect(lottery.id, campsite.id) {
        val listener = controller.listenForBookingAvailabilityChanges(
            lotteryId = lottery.id,
            onChanged = ::refreshAvailability,
            onError = { message ->
                if (availability == null) {
                    loading = false
                    loadError = message
                }
            }
        )
        onDispose { listener?.remove() }
    }

    LaunchedEffect(lottery.id, campsite.id) {
        while (isActive) {
            refreshAvailability()
            delay(AVAILABILITY_REFRESH_INTERVAL_MS)
        }
    }

    val currentAvailability = availability
    Dialog(
        onDismissRequest = { if (!confirming) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        MaterialTheme(colorScheme = lightColorScheme(primary = ReservationActionGreen)) {
            Column(
                modifier = Modifier.fillMaxSize().background(Color.White).padding(16.dp)
                    .testTag("ReservationDatePicker"),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text("Choose a campsite:", color = ReservationActionGreen)
                Column(Modifier.heightIn(max = 144.dp).verticalScroll(rememberScrollState())) {
                    campsiteOptions.forEach { option ->
                        Row(
                            modifier = Modifier.fillMaxWidth().selectable(
                                selected = option.id == campsite.id,
                                enabled = !confirming,
                                role = Role.RadioButton,
                                onClick = { onSelectCampsite(option.id) }
                            ).padding(vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            RadioButton(
                                selected = option.id == campsite.id,
                                onClick = null,
                                colors = RadioButtonDefaults.colors(selectedColor = ReservationActionGreen)
                            )
                            Text(
                                text = option.name.ifBlank { "Campsite ${option.id}" },
                                modifier = Modifier.padding(start = 8.dp),
                                color = Color.Black
                            )
                        }
                    }
                }
                Text("Choose dates:", color = ReservationActionGreen)
                when {
                    loading && currentAvailability == null -> {
                        Box(Modifier.fillMaxWidth().height(280.dp), contentAlignment = Alignment.Center) {
                            CircularProgressIndicator()
                        }
                    }
                    currentAvailability == null -> {
                        Text(loadError ?: "Unable to load available dates.", color = MaterialTheme.colorScheme.error)
                        Button(onClick = {
                            loading = true
                            refreshAvailability()
                        }) { Text("Retry") }
                    }
                    else -> ReservationDateSelectionContent(
                        availability = currentAvailability,
                        timeZone = timeZone,
                        otherCampsiteNames = campsiteOptions.filter { it.id != campsite.id }.map { it.name },
                        confirming = confirming,
                        confirmationError = loadError,
                        canConfirm = guestCount != null,
                        bookingFields = {
                            OutlinedTextField(
                                value = guests,
                                onValueChange = { guests = it },
                                label = { Text("Number of Guests:") },
                                supportingText = { Text("Maximum guests: ${campsite.maxOccupancy}") },
                                placeholder = { Text("0") },
                                isError = guests.isNotEmpty() && guestCount == null,
                                singleLine = true,
                                enabled = !confirming,
                                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                                modifier = Modifier.width(190.dp).testTag("reservationGuestCount")
                            )
                        },
                        onConfirm = { checkIn, checkout ->
                            bookingError = null
                            pendingStay = checkIn to checkout
                        },
                        onDecline = onDecline
                    )
                }
            }
        }
    }

    pendingStay?.let { (checkIn, checkout) ->
        ReservationRulesDialog(
            campsite = campsite,
            confirming = confirming,
            error = bookingError,
            onDismiss = { pendingStay = null },
            onConfirm = book@{
                val guestsToBook = guestCount ?: return@book
                val latestAvailability = availability ?: return@book
                if (!LotteryBookingPickerController.isAvailableStay(
                        checkIn, checkout, latestAvailability, timeZone
                    )
                ) {
                    bookingError = "These dates are no longer available. Cancel and choose new dates."
                    return@book
                }
                confirming = true
                bookingError = null
                controller.checkOrConfirmBooking(
                    lotteryId = lottery.id,
                    campsiteId = campsite.id,
                    start = checkIn,
                    end = checkout,
                    checkOnly = false,
                    numberOfGuests = guestsToBook,
                    onSuccess = { booking ->
                        if (booking != null) {
                            onConfirmed(
                                ReservationReceipt(
                                    ReservedUser(
                                        id = booking.id,
                                        campsiteId = campsite.id,
                                        bookedPeriodStart = Date(checkIn),
                                        bookedPeriodEnd = Date(checkout),
                                        numberOfGuests = booking.numberOfGuests,
                                        bookedNightlyPrice = booking.bookedNightlyPrice
                                    ),
                                    campsite,
                                    timeZone
                                )
                            )
                        } else {
                            confirming = false
                            bookingError = "Could not verify your reservation. Check My Trips."
                        }
                    },
                    onError = { message ->
                        confirming = false
                        bookingError = message
                        refreshAvailability()
                    }
                )
            }
        )
    }
}

/** Renders a testable calendar state once Firebase has supplied availability. */
@Composable
internal fun ReservationDateSelectionContent(
    availability: LotteryBookingAvailability,
    timeZone: TimeZone,
    otherCampsiteNames: List<String> = emptyList(),
    confirming: Boolean = false,
    confirmationError: String? = null,
    nowMillis: Long = System.currentTimeMillis(),
    onConfirm: (Long, Long) -> Unit,
    onDecline: () -> Unit,
    canConfirm: Boolean = true,
    bookingFields: @Composable () -> Unit = {}
) {
    var checkInMillis by remember(availability) { mutableLongStateOf(0L) }
    var checkoutMillis by remember(availability) { mutableLongStateOf(0L) }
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
    val dateFormat = remember(timeZone) {
        SimpleDateFormat("MMM d, yyyy", Locale.getDefault()).apply { this.timeZone = timeZone }
    }

    if (!LotteryBookingPickerController.hasAnyAvailableCheckIn(availability, timeZone, nowMillis)) {
        NoAvailableDates(otherCampsiteNames, onDecline)
        return
    }

    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState())) {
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
            ReservationLegend()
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
            bookingFields()
            confirmationError?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Button(
                onClick = { onConfirm(checkInMillis, checkoutMillis) },
                enabled = isSelectionComplete && !confirming && canConfirm,
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(containerColor = ReservationActionGreen),
                modifier = Modifier.testTag("ConfirmReservation")
            ) { Text("CONTINUE", color = Color.White) }
            Button(
                onClick = onDecline,
                enabled = !confirming,
                shape = RoundedCornerShape(5.dp),
                colors = ButtonDefaults.buttonColors(containerColor = BookedReservationDateColor)
            ) { Text("DECLINE", color = Color.White) }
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
        TextButton(onClick = onPreviousMonth) { Text("‹") }
        Text(formatter.format(firstDay), fontWeight = FontWeight.Bold)
        TextButton(onClick = onNextMonth) { Text("›") }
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
                    val color = when {
                        isSelected -> SelectedReservationDateColor
                        isCheckoutDay -> CheckoutReservationDateColor
                        isCheckInDay -> AvailableReservationDateColor
                        isBooked -> BookedReservationDateColor
                        else -> BlockedReservationDateColor
                    }
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(46.dp)
                            .padding(2.dp)
                            .clip(RoundedCornerShape(6.dp))
                            .background(color)
                            .clickable(enabled = isSelectable) { onSelectDay(dayStart) }
                            .testTag("ReservationDate_$dayStart"),
                        contentAlignment = Alignment.Center
                    ) {
                        Text(
                            text = dayOfMonth.toString(),
                            color = if (isSelected || isSelectable || isBooked || isCheckInDay) Color.White else Color.Black,
                            textAlign = TextAlign.Center
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ReservationLegend() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically
    ) {
        ReservationLegendItem("Available", AvailableReservationDateColor)
        Spacer(modifier = Modifier.width(12.dp))
        ReservationLegendItem("Booked", BookedReservationDateColor)
        Spacer(modifier = Modifier.width(12.dp))
        ReservationLegendItem("Selected", SelectedReservationDateColor)
    }
}

@Composable
private fun ReservationLegendItem(label: String, color: Color) {
    Box(
        modifier = Modifier
            .height(10.dp)
            .width(10.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(color)
    )
    Spacer(modifier = Modifier.width(4.dp))
    Text(label, style = MaterialTheme.typography.labelSmall)
}

@Composable
private fun NoAvailableDates(otherCampsiteNames: List<String>, onDecline: () -> Unit) {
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
            if (otherCampsiteNames.isEmpty()) {
                "You can no longer make a reservation for this lottery."
            } else {
                "Check ${otherCampsiteNames.joinToString()} before declining this lottery offer."
            },
            textAlign = TextAlign.Center,
            style = MaterialTheme.typography.bodySmall
        )
        OutlinedButton(onClick = onDecline, modifier = Modifier.fillMaxWidth()) {
            Text("Decline")
        }
    }
}
