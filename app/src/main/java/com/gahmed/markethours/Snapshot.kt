package com.gahmed.markethours

import android.content.Context
import java.time.Duration
import java.time.Instant
import java.time.LocalDate

/** What is open right now, and what's next – shared by the main screen, the widget and the status notification. */
class Snapshot(context: Context, val now: Instant = Instant.now()) {

    class SessionRow(val session: FxSession, val venue: Venue, val state: VenueState)
    class IndexRow(val index: IndexDef, val cash: VenueState, val futures: VenueState)

    private val prefs = Prefs(context)
    val times = Times(context)
    val today: LocalDate = times.today(now)

    val sessions: List<SessionRow> = prefs.shownSessions().map {
        val venue = prefs.sessionVenue(it)
        SessionRow(it, venue, venue.state(now))
    }

    /** Empty while the Indices section is switched off. */
    val indices: List<IndexRow> =
        if (prefs.indicesEnabled) Markets.indices.map { IndexRow(it, it.cash.state(now), it.futures.state(now)) } else emptyList()

    /** The calendar from yesterday to two weeks ahead (merged, unfiltered). */
    val calendar: List<EconEvent> by lazy {
        CalendarStore.events(context, today.minusDays(1), today.plusDays(14))
    }

    /** The next high- and medium-impact releases that pass the calendar's filters. */
    val upcomingNews: List<EconEvent> by lazy {
        calendar.filter { e ->
            val t = e.time
            t != null && t.isAfter(now.minusSeconds(60)) &&
                (e.impact == Impact.HIGH || e.impact == Impact.MEDIUM) && prefs.eventShown(e)
        }
    }

    /** The soonest moment anything shown changes: a session or market opening or closing, or a release. */
    val nextChange: Instant by lazy {
        val candidates = sessions.mapNotNull { it.state.next } +
            indices.flatMap { listOfNotNull(it.cash.next, it.futures.next) } +
            listOfNotNull(upcomingNews.firstOrNull()?.time?.plusSeconds(60))
        (candidates.filter { it.isAfter(now) } + now.plus(Duration.ofMinutes(15))).minOrNull()!!
    }

    val openSessions: List<SessionRow> get() = sessions.filter { it.state.open }

    /** Bank holidays for [day] in the currencies the calendar shows. */
    fun bankHolidays(day: LocalDate): List<Pair<Currency, String>> =
        Currency.entries.filter { prefs.currencyShown(it.name) }.mapNotNull { c ->
            BankHolidays.of(c, day.year)[day]?.let { c to it }
        }

    /** Index market closures and early closes on [day]; none while the Indices section is off. */
    fun marketNotes(day: LocalDate): List<MarketNotes.Note> =
        if (prefs.indicesEnabled) MarketNotes.forDay(day) { times.time(it, now) } else emptyList()
}
