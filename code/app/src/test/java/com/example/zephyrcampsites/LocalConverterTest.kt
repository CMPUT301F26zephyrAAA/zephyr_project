package com.example.zephyrcampsites

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.Instant
import java.util.TimeZone

/**
 * Test class for LocalConverter
 */
class LocalConverterTest {
    val localConverter = LocalConverter()

    /**
     * Tests whether the timezoneConvert function works and output matches expected result.
     * Forces timezone to ensure test consistency.
     */
    @Test
    fun timezoneConvertTestCorrect() {
        val expectedRes : Long = 1793491200000
        val testTimeZone = TimeZone.getTimeZone("GMT-6")
        assert((localConverter.timezoneConvert(target = 1793469600000, timeZone = testTimeZone)) == expectedRes)
    }

    /**
     * Tests whether the timezoneConvert function works and output is not the initial input.
     * Forces timezone to ensure test consistency.
     */
    @Test
    fun timezoneConvertTestIncorrect() {
        val expectedFalseRes : Long = 1793491200000
        val testTimeZone = TimeZone.getTimeZone("GMT-6")
        assert((localConverter.timezoneConvert(target = 1793491200000, timeZone = testTimeZone)) != expectedFalseRes)
    }
    // AI Citation [AI-24-Bhav]. Edmonton seasonal offsets and Tokyo picker round trips.
    // See Bhav's entry in the team AI Documentation.
    // AI Citation [AI-26-Bhav]. Compare winter and summer before Alberta ended DST.
    // See Bhav's entry in the team AI Documentation.
    @Test
    fun edmontonFilterUsesTheSelectedDaysOffset() {
        val zone = TimeZone.getTimeZone("America/Edmonton")
        for ((picker, expected) in listOf(
            "2021-01-10T00:00:00Z" to "2021-01-10T07:00:00Z",
            "2021-07-10T00:00:00Z" to "2021-07-10T06:00:00Z"
        )) {
            assertEquals(Instant.parse(expected).toEpochMilli(),
                localConverter.timezoneConvert(Instant.parse(picker).toEpochMilli(), zone))
        }
    }

    @Test
    fun tokyoSavedRangeReopensOnTheSameCalendarDates() {
        val zone = TimeZone.getTimeZone("Asia/Tokyo")
        for ((saved, picker) in listOf(
            "2027-07-09T15:00:00Z" to "2027-07-10T00:00:00Z",
            "2027-07-11T15:00:00Z" to "2027-07-12T00:00:00Z"
        )) {
            val value = localConverter.pickerDateMillis(Instant.parse(saved).toEpochMilli(), zone)
            assertEquals(Instant.parse(picker).toEpochMilli(), value)
            assertEquals(Instant.parse(saved).toEpochMilli(), localConverter.timezoneConvert(value, zone))
        }
    }
}
