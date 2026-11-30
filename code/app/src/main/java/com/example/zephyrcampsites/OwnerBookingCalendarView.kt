// Hiral - [AI-15] OpenAI ChatGPT Implement cross-owner shared campsite lottery
// Renders an owner-only monthly calendar of confirmed campsite bookings.
package com.example.zephyrcampsites

import androidx.compose.foundation.background
import androidx.compose.foundation.border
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.zephyrcampsites.ui.theme.accessibilityColor
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Locale
import java.util.TimeZone

private const val BOOKING_CALENDAR_REFRESH_INTERVAL_MS = 30_000L
private val AVAILABLE_DATE_COLOR = Color(0xFFE8F2E6)
private val BOOKED_DATE_COLOR = Color(0xFFF9DEDC)
private val UNAVAILABLE_DATE_COLOR = Color(0xFFE2E2E2)
private val SELECTED_DATE_BORDER_COLOR = Color(0xFF395B3D)

/** Describes the year and zero-based month currently rendered in the calendar. */
internal data class BookingCalendarMonth(val year: Int, val monthIndex: Int) {
    init {
        require(monthIndex in Calendar.JANUARY..Calendar.DECEMBER)
    }
}

/**
 * Converts reservation intervals into local calendar-day availability.
 *
 * A reservation occupies its check-in day through, but not including, its
 * checkout day. This matches the app's existing night-count calculation.
 */
internal object OwnerBookingCalendarController {
    /** Returns the month containing [currentTimeMillis] in [timeZone]. */
    fun currentMonth(
        currentTimeMillis: Long = System.currentTimeMillis(),
        timeZone: TimeZone = TimeZone.getDefault()
    ): BookingCalendarMonth {
        val calendar = Calendar.getInstance(timeZone).apply { timeInMillis = currentTimeMillis }
        return BookingCalendarMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH))
    }

    /** Returns the month [amount] months before or after [month]. */
    fun shiftMonth(month: BookingCalendarMonth, amount: Int): BookingCalendarMonth {
        val calendar = Calendar.getInstance().apply {
            clear()
            set(month.year, month.monthIndex, 1)
            add(Calendar.MONTH, amount)
        }
        return BookingCalendarMonth(calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH))
    }

    /** Returns the number of days in [month]. */
    fun daysInMonth(month: BookingCalendarMonth, timeZone: TimeZone): Int {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, 1)
        }.getActualMaximum(Calendar.DAY_OF_MONTH)
    }

    /** Returns the Sunday-based weekday offset for the first day of [month]. */
    fun firstDayOffset(month: BookingCalendarMonth, timeZone: TimeZone): Int {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, 1)
        }.get(Calendar.DAY_OF_WEEK) - Calendar.SUNDAY
    }

    /** Returns the local start time for [dayOfMonth] in [month]. */
    fun dayStartMillis(
        month: BookingCalendarMonth,
        dayOfMonth: Int,
        timeZone: TimeZone
    ): Long {
        return Calendar.getInstance(timeZone).apply {
            clear()
            set(month.year, month.monthIndex, dayOfMonth, 0, 0, 0)
        }.timeInMillis
    }

    /** Returns the local start time of the day containing [timeMillis]. */
    fun dayStartMillis(timeMillis: Long, timeZone: TimeZone): Long {
        return Calendar.getInstance(timeZone).apply {
            timeInMillis = timeMillis
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }

    /**
     * Returns the local day starts inside a campsite's inclusive booking period.
     *
     * The campsite form stores both period boundaries as selectable dates, so a
     * campsite remains available through the selected end date.
     */
    fun bookableDayStarts(
        month: BookingCalendarMonth,
        bookingPeriodStartMillis: Long,
        bookingPeriodEndMillis: Long,
        timeZone: TimeZone
    ): Set<Long> {
        val firstBookableDay = dayStartMillis(bookingPeriodStartMillis, timeZone)
        val lastBookableDay = dayStartMillis(bookingPeriodEndMillis, timeZone)
        if (lastBookableDay < firstBookableDay) {
            return emptySet()
        }

        return buildSet {
            for (day in 1..daysInMonth(month, timeZone)) {
                val dayStart = dayStartMillis(month, day, timeZone)
                if (dayStart in firstBookableDay..lastBookableDay) {
                    add(dayStart)
                }
            }
        }
    }

    /**
     * Returns the starts of booked calendar days in [month].
     *
     * A stay occupies the check-in date up to, but never including, its
     * checkout date. The checkout date is excluded even if its stored
     * timestamp has a time component.
     */
    fun bookedDayStarts(
        month: BookingCalendarMonth,
        reservations: List<OwnerReservation>,
        timeZone: TimeZone
    ): Set<Long> {
        return buildSet {
            for (day in 1..daysInMonth(month, timeZone)) {
                val dayStart = dayStartMillis(month, day, timeZone)
                if (reservations.any { reservation ->
                        val checkInDay = dayStartMillis(reservation.startMillis, timeZone)
                        val checkoutDay = dayStartMillis(reservation.endMillis, timeZone)
                        !reservation.cancelled &&
                            reservation.startMillis < reservation.endMillis &&
                            checkInDay <= dayStart &&
                            dayStart < checkoutDay
                    }
                ) {
                    add(dayStart)
                }
            }
        }
    }
}

/**
 * Loads and displays bookings for the campsite selected by its verified owner.
 * The regular refresh detects reservation confirmations and cancellations made
 * elsewhere while this screen stays open.
 */
@Composable
internal fun OwnerBookingCalendarScreen(
    campsite: Campsite,
    owner: Account,
    controller: ReservationsController,
    onBack: () -> Unit
) {
    val timeZone = remember { TimeZone.getDefault() }
    var visibleMonth by remember(campsite.id) {
        mutableStateOf(OwnerBookingCalendarController.currentMonth(timeZone = timeZone))
    }
    var selectedDayMillis by remember(campsite.id) {
        mutableLongStateOf(
            OwnerBookingCalendarController.dayStartMillis(System.currentTimeMillis(), timeZone)
        )
    }
    var reservations by remember(campsite.id) { mutableStateOf<List<OwnerReservation>?>(null) }
    var isRefreshing by remember(campsite.id) { mutableStateOf(false) }
    var errorMessage by remember(campsite.id) { mutableStateOf<String?>(null) }

    fun loadBookings() {
        if (isRefreshing) {
            return
        }
        isRefreshing = true
        errorMessage = null
        controller.getCampsiteBookingCalendar(
            owner = owner,
            campsiteId = campsite.id,
            onSuccess = { result ->
                reservations = result
                isRefreshing = false
            },
            onError = {
                errorMessage = "Unable to load booking information."
                isRefreshing = false
            }
        )
    }

    LaunchedEffect(campsite.id, owner.id) {
        loadBookings()
        while (isActive) {
            delay(BOOKING_CALENDAR_REFRESH_INTERVAL_MS)
            loadBookings()
        }
    }

    val bookedDayStarts = remember(reservations, visibleMonth, timeZone) {
        OwnerBookingCalendarController.bookedDayStarts(
            month = visibleMonth,
            reservations = reservations.orEmpty(),
            timeZone = timeZone
        )
    }
    val bookableDayStarts = remember(
        campsite.bookingPeriodStart.time,
        campsite.bookingPeriodEnd.time,
        visibleMonth,
        timeZone
    ) {
        OwnerBookingCalendarController.bookableDayStarts(
            month = visibleMonth,
            bookingPeriodStartMillis = campsite.bookingPeriodStart.time,
            bookingPeriodEndMillis = campsite.bookingPeriodEnd.time,
            timeZone = timeZone
        )
    }
    val activeBookedDayStarts = bookedDayStarts.intersect(bookableDayStarts)

    OwnerBookingCalendarView(
        campsiteName = campsite.name.ifBlank { "Campsite" },
        visibleMonth = visibleMonth,
        selectedDayMillis = selectedDayMillis,
        bookedDayStarts = activeBookedDayStarts,
        bookableDayStarts = bookableDayStarts,
        hasLoadedBookings = reservations != null,
        isRefreshing = isRefreshing,
        errorMessage = errorMessage,
        timeZone = timeZone,
        onPreviousMonth = {
            visibleMonth = OwnerBookingCalendarController.shiftMonth(visibleMonth, -1)
            selectedDayMillis = OwnerBookingCalendarController.dayStartMillis(
                visibleMonth,
                minOf(
                    Calendar.getInstance(timeZone).apply { timeInMillis = selectedDayMillis }
                        .get(Calendar.DAY_OF_MONTH),
                    OwnerBookingCalendarController.daysInMonth(visibleMonth, timeZone)
                ),
                timeZone
            )
        },
        onNextMonth = {
            visibleMonth = OwnerBookingCalendarController.shiftMonth(visibleMonth, 1)
            selectedDayMillis = OwnerBookingCalendarController.dayStartMillis(
                visibleMonth,
                minOf(
                    Calendar.getInstance(timeZone).apply { timeInMillis = selectedDayMillis }
                        .get(Calendar.DAY_OF_MONTH),
                    OwnerBookingCalendarController.daysInMonth(visibleMonth, timeZone)
                ),
                timeZone
            )
        },
        onSelectDay = { selectedDayMillis = it },
        onRefresh = ::loadBookings,
        onBack = onBack,
        availableDayCount = bookableDayStarts.size - activeBookedDayStarts.size
    )
}

/** Renders the owner booking calendar from already loaded reservation state. */
@Composable
internal fun OwnerBookingCalendarView(
    campsiteName: String,
    visibleMonth: BookingCalendarMonth,
    selectedDayMillis: Long,
    bookedDayStarts: Set<Long>,
    bookableDayStarts: Set<Long>,
    hasLoadedBookings: Boolean,
    isRefreshing: Boolean,
    errorMessage: String?,
    timeZone: TimeZone,
    onPreviousMonth: () -> Unit,
    onNextMonth: () -> Unit,
    onSelectDay: (Long) -> Unit,
    onRefresh: () -> Unit,
    onBack: () -> Unit,
    availableDayCount: Int
) {
    val monthFormat = remember { SimpleDateFormat("MMMM yyyy", Locale.getDefault()) }
    val dateFormat = remember { SimpleDateFormat("MMMM d, yyyy", Locale.getDefault()) }
    val monthStart = OwnerBookingCalendarController.dayStartMillis(visibleMonth, 1, timeZone)
    val daysInMonth = OwnerBookingCalendarController.daysInMonth(visibleMonth, timeZone)
    val firstDayOffset = OwnerBookingCalendarController.firstDayOffset(visibleMonth, timeZone)
    val selectedDate = OwnerBookingCalendarController.dayStartMillis(selectedDayMillis, timeZone)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp)
            .testTag("OwnerBookingCalendar"),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        TextButton(onClick = onBack) {
            Text("‹ Back")
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Booking Calendar",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold
                )
                Text(campsiteName, style = MaterialTheme.typography.titleMedium)
                Text(
                    text = "Booking overview",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
            LotteryListAction(
                label = if (isRefreshing) "Updating…" else "Refresh",
                onClick = onRefresh,
                enabled = !isRefreshing
            )
        }

        if (!hasLoadedBookings) {
            errorMessage?.let { BookingCalendarError(it, onRefresh) }
            if (errorMessage == null) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(220.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator()
                }
            }
            return@Column
        }

        errorMessage?.let {
            Text(
                text = it,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.testTag("BookingCalendarLoadError")
            )
        }

        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            IconButton(onClick = onPreviousMonth, modifier = Modifier.testTag("PreviousBookingMonth")) {
                Text("‹", style = MaterialTheme.typography.headlineSmall)
            }
            Text(
                text = monthFormat.format(monthStart),
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold
            )
            IconButton(onClick = onNextMonth, modifier = Modifier.testTag("NextBookingMonth")) {
                Text("›", style = MaterialTheme.typography.headlineSmall)
            }
        }

        Row(modifier = Modifier.fillMaxWidth()) {
            listOf("Su", "Mo", "Tu", "We", "Th", "Fr", "Sa").forEach { weekday ->
                Text(
                    text = weekday,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center,
                    style = MaterialTheme.typography.labelMedium
                )
            }
        }

        val calendarCellCount = firstDayOffset + daysInMonth
        val weekCount = (calendarCellCount + 6) / 7
        repeat(weekCount) { week ->
            Row(modifier = Modifier.fillMaxWidth()) {
                repeat(7) { weekday ->
                    val dayOfMonth = week * 7 + weekday - firstDayOffset + 1
                    if (dayOfMonth !in 1..daysInMonth) {
                        Spacer(modifier = Modifier.weight(1f).height(48.dp))
                    } else {
                        val dayStart = OwnerBookingCalendarController.dayStartMillis(
                            visibleMonth,
                            dayOfMonth,
                            timeZone
                        )
                        BookingCalendarDay(
                            dayOfMonth = dayOfMonth,
                            status = when {
                                dayStart !in bookableDayStarts -> CalendarDateStatus.UNAVAILABLE
                                dayStart in bookedDayStarts -> CalendarDateStatus.BOOKED
                                else -> CalendarDateStatus.AVAILABLE
                            },
                            isSelected = dayStart == selectedDate,
                            onClick = { onSelectDay(dayStart) },
                            testTag = "BookingCalendarDay_$dayStart"
                        )
                    }
                }
            }
        }

        CalendarDateLegend(
            CalendarDateStatus.AVAILABLE,
            CalendarDateStatus.BOOKED,
            CalendarDateStatus.UNAVAILABLE
        )

        Text(
            text = "Monthly overview",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            CalendarStatCard(
                label = "Booked days",
                count = bookedDayStarts.size,
                color = accessibilityColor(BOOKED_DATE_COLOR, MaterialTheme.colorScheme.tertiaryContainer),
                contentColor = accessibilityColor(
                    MaterialTheme.colorScheme.onSurface,
                    MaterialTheme.colorScheme.onTertiaryContainer
                ),
                modifier = Modifier.weight(1f).testTag("BookedDaysCount")
            )
            CalendarStatCard(
                label = "Available days",
                count = availableDayCount,
                color = accessibilityColor(AVAILABLE_DATE_COLOR, MaterialTheme.colorScheme.primaryContainer),
                contentColor = accessibilityColor(
                    MaterialTheme.colorScheme.onSurface,
                    MaterialTheme.colorScheme.onPrimaryContainer
                ),
                modifier = Modifier.weight(1f).testTag("AvailableDaysCount")
            )
        }

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                Text("Selected date", style = MaterialTheme.typography.labelMedium)
                Text(
                    dateFormat.format(selectedDate),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    when {
                        selectedDate in bookedDayStarts -> "Confirmed booking"
                        selectedDate in bookableDayStarts -> "Available"
                        else -> "Unavailable outside booking period"
                    },
                    color = when {
                        selectedDate in bookedDayStarts -> MaterialTheme.colorScheme.error
                        selectedDate in bookableDayStarts -> MaterialTheme.colorScheme.primary
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    }
                )
            }
        }
    }
}

/** Renders a retry affordance when the initial booking query fails. */
@Composable
private fun BookingCalendarError(message: String, onRetry: () -> Unit) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text(
            text = message,
            color = MaterialTheme.colorScheme.error,
            modifier = Modifier.testTag("BookingCalendarLoadError")
        )
        Button(onClick = onRetry) {
            Text("Retry")
        }
    }
}

/** Renders one selectable date cell with booked, available, or unavailable styling. */
@Composable
private fun androidx.compose.foundation.layout.RowScope.BookingCalendarDay(
    dayOfMonth: Int,
    status: CalendarDateStatus,
    isSelected: Boolean,
    onClick: () -> Unit,
    testTag: String
) {
    val colors = MaterialTheme.colorScheme
    val backgroundColor = when (status) {
        CalendarDateStatus.AVAILABLE -> accessibilityColor(AVAILABLE_DATE_COLOR, colors.primaryContainer)
        CalendarDateStatus.BOOKED -> accessibilityColor(BOOKED_DATE_COLOR, colors.tertiaryContainer)
        CalendarDateStatus.UNAVAILABLE, CalendarDateStatus.SELECTED ->
            accessibilityColor(UNAVAILABLE_DATE_COLOR, colors.surfaceVariant)
    }
    val textColor = when (status) {
        CalendarDateStatus.AVAILABLE -> accessibilityColor(Color(0xFF2F6841), colors.onPrimaryContainer)
        CalendarDateStatus.BOOKED -> accessibilityColor(Color(0xFF8C2424), colors.onTertiaryContainer)
        CalendarDateStatus.UNAVAILABLE, CalendarDateStatus.SELECTED ->
            accessibilityColor(Color(0xFF444952), colors.onSurfaceVariant)
    }
    val shape = RoundedCornerShape(8.dp)
    val statusLabel = stringResource(status.label)
    val selectionBorder = accessibilityColor(SELECTED_DATE_BORDER_COLOR, textColor)

    Column(
        modifier = Modifier
            .weight(1f)
            .heightIn(min = 48.dp)
            .padding(2.dp)
            .clip(shape)
            .background(backgroundColor)
            .then(
                if (isSelected) {
                    Modifier.border(2.dp, selectionBorder, shape)
                } else {
                    Modifier
                }
            )
            .clickable(onClick = onClick)
            .semantics {
                selected = isSelected
                stateDescription = statusLabel
            }
            .testTag(testTag),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Text(
            text = dayOfMonth.toString(),
            color = textColor,
            style = MaterialTheme.typography.bodyMedium,
            fontWeight = FontWeight.Medium
        )
        CalendarDateMarker(status, textColor)
    }
}

/** Renders a small monthly count card. */
@Composable
private fun CalendarStatCard(
    label: String,
    count: Int,
    color: Color,
    contentColor: Color,
    modifier: Modifier
) {
    Card(
        modifier = modifier,
        colors = CardDefaults.cardColors(containerColor = color, contentColor = contentColor)
    ) {
        Column(
            modifier = Modifier.padding(12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            Text(label, style = MaterialTheme.typography.labelMedium)
            Text(
                text = count.toString(),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold
            )
        }
    }
}
