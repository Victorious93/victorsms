package com.victorious.comms

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/** [SearchDates] on its own: the typed-date forms, the exclusive upper bound, and day boundaries in a zone with DST. */
class SearchDatesTest {
    private val utc = ZoneOffset.UTC
    private val day = 86_400_000L

    private fun utcMs(date: String) = LocalDate.parse(date).atStartOfDay(utc).toInstant().toEpochMilli()

    @Test fun startOfDayAcceptsDashSlashAndDotSeparatorsAndSurroundingSpaces() {
        val want = utcMs("2026-03-07")
        assertEquals(want, SearchDates.startOfDay("2026-03-07", utc))
        assertEquals(want, SearchDates.startOfDay("2026/03/07", utc))
        assertEquals(want, SearchDates.startOfDay("2026.03.07", utc))
        assertEquals(want, SearchDates.startOfDay("  2026-03-07 ", utc))
    }

    @Test fun blankAndNonDatesGiveNull() {
        for (t in listOf("", "   ", "yesterday", "2026-13-01", "2026-02-30", "07-03-2026", "2026-3-7")) {
            assertNull("start of '$t'", SearchDates.startOfDay(t, utc))
            assertNull("end of '$t'", SearchDates.endExclusive(t, utc))
        }
    }

    @Test fun endExclusiveIsTheFirstMillisecondOfTheNextDay() {
        assertEquals(utcMs("2026-03-08"), SearchDates.endExclusive("2026-03-07", utc))
        assertEquals(utcMs("2027-01-01"), SearchDates.endExclusive("2026-12-31", utc))
        assertEquals(utcMs("2024-03-01"), SearchDates.endExclusive("2024-02-29", utc))
    }

    @Test fun aSingleDayRangeCoversExactlyThatDay() {
        val from = SearchDates.startOfDay("2026-03-07", utc)!!
        val to = SearchDates.endExclusive("2026-03-07", utc)!!
        assertEquals(day, to - from)
    }

    @Test fun dayBoundariesFollowTheZoneIncludingDaylightSaving() {
        val ny = ZoneId.of("America/New_York")
        // US clocks went forward on 2026-03-08: that local day is 23 hours long.
        val from = SearchDates.startOfDay("2026-03-08", ny)!!
        val to = SearchDates.endExclusive("2026-03-08", ny)!!
        assertEquals(day - 3_600_000L, to - from)
        assertEquals(LocalDate.parse("2026-03-08").atStartOfDay(ny).toInstant().toEpochMilli(), from)
    }

    @Test fun lastDaysStartsAtMidnightThatManyDaysBeforeToday() {
        val now = utcMs("2026-03-07") + 15 * 3_600_000L // 15:00 UTC
        assertEquals(utcMs("2026-02-05"), SearchDates.lastDays(30, now, utc))
        assertEquals(utcMs("2026-03-07"), SearchDates.lastDays(0, now, utc))
        assertEquals(utcMs("2026-03-06"), SearchDates.lastDays(1, now, utc))
    }

    @Test fun lastDaysUsesTheLocalDateNotTheUtcDate() {
        val tokyo = ZoneId.of("Asia/Tokyo")
        // 2026-03-07 20:00 UTC is already 2026-03-08 05:00 in Tokyo.
        val now = utcMs("2026-03-07") + 20 * 3_600_000L
        assertEquals(LocalDate.parse("2026-03-07").atStartOfDay(tokyo).toInstant().toEpochMilli(), SearchDates.lastDays(1, now, tokyo))
    }
}
