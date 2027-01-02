package dev.icode.mobile.domain

import java.time.Instant
import java.time.ZoneId
import org.junit.Assert.assertEquals
import org.junit.Test

class RelativeTimeTest {
    private val now = 1_000_000_000_000L
    private val minute = 60_000L
    private val utc = ZoneId.of("UTC")

    @Test fun `under a minute is just now, and so is a clock that went backwards`() {
        assertEquals("just now", RelativeTime.since(now - 59_999, now))
        assertEquals("just now", RelativeTime.since(now + 5 * minute, now))
    }

    @Test fun `the largest whole unit`() {
        assertEquals("1 min ago", RelativeTime.since(now - minute, now))
        assertEquals("59 min ago", RelativeTime.since(now - 59 * minute, now))
        assertEquals("1 h ago", RelativeTime.since(now - 60 * minute, now))
        assertEquals("23 h ago", RelativeTime.since(now - 23 * 60 * minute, now))
        val day = 24 * 60 * minute
        assertEquals("2 days ago", RelativeTime.since(now - 2 * day, now, utc))
        assertEquals("6 days ago", RelativeTime.since(now - 6 * day, now, utc))
        assertEquals("1 week ago", RelativeTime.since(now - 7 * day, now, utc))
        assertEquals("4 weeks ago", RelativeTime.since(now - 29 * day, now, utc))
        assertEquals("1 month ago", RelativeTime.since(now - 30 * day, now, utc))
        assertEquals("2 months ago", RelativeTime.since(now - 65 * day, now, utc))
        assertEquals("12 months ago", RelativeTime.since(now - 364 * day, now, utc))
        assertEquals("1 year ago", RelativeTime.since(now - 365 * day, now, utc))
    }

    @Test fun `a day is named as one says it`() {
        fun day(text: String) = RelativeTime.day(Instant.parse(text).toEpochMilli(), Instant.parse("2026-12-30T12:00:00Z").toEpochMilli(), utc)
        assertEquals(null, day("2026-12-30T00:01:00Z"))
        assertEquals("yesterday", day("2026-12-29T23:59:00Z"))
        assertEquals("Monday", day("2026-12-28T08:00:00Z"))
        assertEquals("Thursday", day("2026-12-24T08:00:00Z"))
        assertEquals("23 Dec", day("2026-12-23T08:00:00Z"))
        assertEquals("30 Dec 2025", day("2025-12-30T08:00:00Z"))
        // A clock that went backwards: it is today.
        assertEquals(null, day("2026-12-31T08:00:00Z"))
    }

    @Test fun `yesterday is the day before, not a number of hours`() {
        fun at(text: String) = Instant.parse(text).toEpochMilli()
        val noon = at("2026-12-30T12:00:00Z")
        assertEquals("yesterday", RelativeTime.since(at("2026-12-29T11:00:00Z"), noon, utc))
        assertEquals("yesterday", RelativeTime.since(at("2026-12-29T00:10:00Z"), noon, utc))
        assertEquals("2 days ago", RelativeTime.since(at("2026-12-28T23:50:00Z"), noon, utc))
        // Under a day it is hours, also across midnight.
        assertEquals("13 h ago", RelativeTime.since(at("2026-12-29T23:00:00Z"), noon, utc))
    }
}
