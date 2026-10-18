package com.gahmed.markethours

import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/**
 * One stretch of trading. [day] is the trading day it belongs to, in the venue's own calendar
 * (CME's Monday session starts on Sunday evening). [first] / [last] mark the day's first open
 * and final close; the gaps in between (lunch, an evening break) are breaks, not closes.
 */
data class Span(
    val start: Instant,
    val end: Instant,
    val day: LocalDate,
    val first: Boolean,
    val last: Boolean,
)

/** A session of a trading day, in the venue's local time. Times may depend on the date. */
class SegSpec(
    val startDay: Int,
    val start: (LocalDate) -> LocalTime,
    val endDay: Int,
    val end: (LocalDate) -> LocalTime,
) {
    constructor(start: LocalTime, end: LocalTime) :
        this(0, { _: LocalDate -> start }, if (end <= start) 1 else 0, { _: LocalDate -> end })

    constructor(startDay: Int, start: LocalTime, endDay: Int, end: LocalTime) :
        this(startDay, { _: LocalDate -> start }, endDay, { _: LocalDate -> end })
}

/** Whether a venue is trading right now, and when that changes. */
data class VenueState(
    val open: Boolean,
    /** Shut only for a break inside the trading day (lunch, evening break). */
    val onBreak: Boolean,
    /** The next open (when shut) or close (when open), or null if none in the next two weeks. */
    val next: Instant?,
    /** When open: the coming close is only a break. */
    val nextIsBreak: Boolean,
    /** When open and closing for a break: when it reopens. */
    val reopens: Instant?,
)

/**
 * A market that trades on weekdays in its own time zone, with a holiday calendar.
 * Times are converted with the zone's own daylight-saving rules.
 */
open class Venue(
    val name: String,
    val zone: ZoneId,
    private val segs: List<SegSpec>,
    val holidays: (Int) -> Map<LocalDate, Special>,
) {

    fun special(day: LocalDate): Special? = holidays(day.year)[day]

    fun isTradingDay(day: LocalDate): Boolean = !Dates.isWeekend(day) && special(day)?.closed != true

    /** The sessions of trading [day] after holidays and early closes. */
    open fun spansOf(day: LocalDate): List<Span> {
        if (Dates.isWeekend(day)) return emptyList()
        val special = special(day)
        if (special?.closed == true) return emptyList()
        return finish(day, segs.map { it.toSpan(day) }, special?.closeAt)
    }

    protected fun SegSpec.toSpan(day: LocalDate): Pair<Instant, Instant> {
        val s = ZonedDateTime.of(day.plusDays(startDay.toLong()), start(day), zone).toInstant()
        val e = ZonedDateTime.of(day.plusDays(endDay.toLong()), end(day), zone).toInstant()
        return s to e
    }

    /** Cuts the sessions at an early close and marks the day's first open and final close. */
    protected fun finish(day: LocalDate, raw: List<Pair<Instant, Instant>>, closeAt: LocalTime?): List<Span> {
        val cut = closeAt?.let { ZonedDateTime.of(day, it, zone).toInstant() }
        val kept = raw.mapNotNull { (s, e) ->
            when {
                cut == null -> s to e
                !s.isBefore(cut) -> null
                e.isAfter(cut) -> s to cut
                else -> s to e
            }
        }.filter { it.first.isBefore(it.second) }
        return kept.mapIndexed { i, (s, e) -> Span(s, e, day, first = i == 0, last = i == kept.lastIndex) }
    }

    /** Every session from [daysBack] trading-calendar days before [now] to [daysAhead] after, in order. */
    fun spansAround(now: Instant, daysBack: Long = 3, daysAhead: Long = 12): List<Span> {
        val today = now.atZone(zone).toLocalDate()
        val all = mutableListOf<Span>()
        var d = today.minusDays(daysBack)
        val last = today.plusDays(daysAhead)
        while (!d.isAfter(last)) {
            all += spansOf(d)
            d = d.plusDays(1)
        }
        return merge(all.sortedBy { it.start })
    }

    /** Sessions that run straight into each other count as one. */
    private fun merge(spans: List<Span>): List<Span> {
        val out = mutableListOf<Span>()
        for (span in spans) {
            val prev = out.lastOrNull()
            if (prev != null && !span.start.isAfter(prev.end)) {
                out[out.lastIndex] = prev.copy(end = maxOf(prev.end, span.end), last = span.last)
            } else {
                out += span
            }
        }
        return out
    }

    fun state(now: Instant): VenueState {
        val spans = spansAround(now)
        val current = spans.firstOrNull { !now.isBefore(it.start) && now.isBefore(it.end) }
        if (current != null) {
            val after = spans.firstOrNull { it.start >= current.end }
            val isBreak = !current.last
            return VenueState(true, false, current.end, isBreak, if (isBreak) after?.start else null)
        }
        val next = spans.firstOrNull { it.start.isAfter(now) }
        val prev = spans.lastOrNull { !it.end.isAfter(now) }
        val onBreak = prev != null && next != null && !prev.last && prev.day == next.day
        return VenueState(false, onBreak, next?.start, false, null)
    }

    fun isOpen(now: Instant): Boolean = state(now).open

    /** Opens and closes worth an alert (first open and final close of each trading day) after [from]. */
    fun boundaries(from: Instant, until: Instant): List<Boundary> =
        spansAround(from, daysBack = 2, daysAhead = Duration.between(from, until).toDays() + 3).flatMap { span ->
            listOfNotNull(
                Boundary(span.start, opening = true, day = span.day).takeIf { span.first },
                Boundary(span.end, opening = false, day = span.day).takeIf { span.last },
            )
        }.filter { it.at.isAfter(from) && !it.at.isAfter(until) }

    /** Today's (or the next) trading day's sessions, for "hours" lines. */
    fun sessionsFor(day: LocalDate): List<Span> = spansOf(day)

    /** The trading day [now] belongs to: the current session's day, else the next session's. */
    fun currentOrNextDay(now: Instant): LocalDate? {
        val spans = spansAround(now)
        return (spans.firstOrNull { !now.isBefore(it.start) && now.isBefore(it.end) }
            ?: spans.firstOrNull { it.start.isAfter(now) })?.day
    }
}

data class Boundary(val at: Instant, val opening: Boolean, val day: LocalDate)
