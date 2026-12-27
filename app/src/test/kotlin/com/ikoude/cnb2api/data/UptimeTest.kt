package com.ikoude.cnb2api.data

import org.junit.Assert.assertEquals
import org.junit.Test

class UptimeTest {
    private val now = 1_000_000_000L

    @Test fun zeroSinceIsBlank() = assertEquals("", formatUptime(0, now))

    @Test fun includesMinutesWhenOverAnHour() {
        assertEquals("1h", formatUptime(now - 60 * 60_000L, now))
        assertEquals("1h45m", formatUptime(now - 105 * 60_000L, now))
    }

    @Test fun hoursOnlyWhenExact() = assertEquals("2h", formatUptime(now - 120 * 60_000L, now))
    @Test fun daysKeepHours() = assertEquals("1d2h", formatUptime(now - 26 * 60 * 60_000L, now))
    @Test fun subHourMinutes() = assertEquals("42m", formatUptime(now - 42 * 60_000L, now))
}
