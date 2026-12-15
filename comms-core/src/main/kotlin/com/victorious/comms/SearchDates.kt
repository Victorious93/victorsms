package com.victorious.comms

import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeParseException

/** Turns what the owner types into the half-open millisecond range [SearchFilter] uses. Pure, so the screen stays thin. */
object SearchDates {
    /** "2026-03-07" (also with / or . separators) as the first millisecond of that day in [zone]; null if blank or not a real date. */
    fun startOfDay(text: String, zone: ZoneId): Long? = parse(text)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

    /** The first millisecond AFTER the typed day, so a "to" date includes the whole day (exclusive upper bound). */
    fun endExclusive(text: String, zone: ZoneId): Long? = parse(text)?.plusDays(1)?.atStartOfDay(zone)?.toInstant()?.toEpochMilli()

    /** A preset such as "last 30 days": from the start of the day [days] ago until now. */
    fun lastDays(days: Int, now: Long, zone: ZoneId): Long {
        val today = java.time.Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        return today.minusDays(days.toLong()).atStartOfDay(zone).toInstant().toEpochMilli()
    }

    private fun parse(text: String): LocalDate? {
        val t = text.trim().replace('/', '-').replace('.', '-')
        if (t.isEmpty()) return null
        return try { LocalDate.parse(t) } catch (_: DateTimeParseException) { null }
    }
}
