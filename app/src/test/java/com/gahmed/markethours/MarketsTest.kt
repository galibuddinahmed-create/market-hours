package com.gahmed.markethours

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

/**
 * The futures hours match the hours Fusion's index CFDs quoted in its M15 history
 * (July–October 2026 for summer, November 2025–February 2026 for winter), and its holiday gaps.
 */
class MarketsTest {

    private fun at(utc: String): Instant = Instant.parse("${utc}:00Z")

    private fun futures(key: String) = Markets.index(key)!!.futures
    private fun cash(key: String) = Markets.index(key)!!.cash

    private fun assertOpen(venue: Venue, vararg times: String) =
        times.forEach { assertTrue("${venue.name} should be open at $it", venue.isOpen(at(it))) }

    private fun assertShut(venue: Venue, vararg times: String) =
        times.forEach { assertFalse("${venue.name} should be shut at $it", venue.isOpen(at(it))) }

    @Test
    fun eurexSummerAndWinter() {
        for (key in listOf("GER40", "EU50")) {
            assertShut(futures(key), "2026-09-16T00:05", "2026-09-16T20:05", "2026-01-14T00:05", "2026-01-14T21:05")
            assertOpen(futures(key), "2026-09-16T00:20", "2026-09-16T19:55", "2026-01-14T00:15", "2026-01-14T20:55")
        }
        assertOpen(cash("GER40"), "2026-09-16T07:05", "2026-09-16T15:25")
        assertShut(cash("GER40"), "2026-09-16T06:55", "2026-09-16T15:35")
    }

    @Test
    fun ftseFuturesAndCash() {
        assertOpen(futures("UK100"), "2026-09-16T00:05", "2026-09-16T19:55", "2026-01-14T01:05", "2026-01-14T20:55")
        assertShut(futures("UK100"), "2026-09-15T23:55", "2026-09-16T20:05", "2026-01-14T00:55", "2026-01-14T21:05")
        assertOpen(cash("UK100"), "2026-09-16T07:05", "2026-01-14T16:25")
        assertShut(cash("UK100"), "2026-09-16T15:35", "2026-01-14T16:35")
    }

    @Test
    fun cacAndIbexFutures() {
        assertShut(futures("FRA40"), "2026-09-16T05:55", "2026-09-16T20:05")
        assertOpen(futures("FRA40"), "2026-09-16T06:05", "2026-09-16T19:55")
        assertShut(futures("E35"), "2026-09-16T05:55", "2026-09-16T18:05")
        assertOpen(futures("E35"), "2026-09-16T06:05", "2026-09-16T17:55")
    }

    @Test
    fun cmeDailyBreak() {
        for (key in listOf("US500", "NAS100", "US30", "US2000", "JP225")) {
            assertOpen(futures(key), "2026-09-16T20:55", "2026-09-16T22:05", "2026-01-14T21:55", "2026-01-14T23:05")
            assertShut(futures(key), "2026-09-16T21:30", "2026-01-14T22:30")
        }
        // Weekend: shut from Friday 17:00 to Sunday 18:00 New York.
        assertShut(futures("US500"), "2026-09-18T21:05", "2026-09-20T21:55")
        assertOpen(futures("US500"), "2026-09-18T20:55", "2026-09-20T22:05")
        assertOpen(cash("US500"), "2026-09-16T13:35", "2026-09-16T19:55")
        assertShut(cash("US500"), "2026-09-16T13:25", "2026-09-16T20:05")
    }

    @Test
    fun hangSengSessions() {
        val f = futures("HK50")
        assertOpen(f, "2026-09-16T01:20", "2026-09-16T05:05", "2026-09-16T09:20", "2026-09-16T18:55")
        assertShut(f, "2026-09-16T01:10", "2026-09-16T04:30", "2026-09-16T08:40", "2026-09-16T19:05")
        assertTrue("lunch is a break", f.state(at("2026-09-16T04:30")).onBreak)
        assertTrue("16:30–17:15 is a break", f.state(at("2026-09-16T08:40")).onBreak)
        assertFalse("after 03:00 the day is over", f.state(at("2026-09-16T19:05")).onBreak)
        assertOpen(cash("HK50"), "2026-09-16T01:35", "2026-09-16T07:55")
        assertShut(cash("HK50"), "2026-09-16T01:25", "2026-09-16T04:30", "2026-09-16T08:05")
    }

    @Test
    fun spiFutures() {
        val f = futures("AUS200")
        // Summer (Sydney +10, U.S. summer time): 09:50–16:30 and 17:10–07:00 Sydney.
        assertShut(f, "2026-09-15T23:45", "2026-09-16T06:35", "2026-09-16T21:05")
        assertOpen(f, "2026-09-15T23:55", "2026-09-16T07:15", "2026-09-16T20:55")
        // Winter (Sydney +11, U.S. winter time): night session to 08:00 Sydney.
        assertShut(f, "2026-01-14T05:35", "2026-01-14T21:05")
        assertOpen(f, "2026-01-14T06:15", "2026-01-14T20:55")
        assertOpen(cash("AUS200"), "2026-09-16T00:05", "2026-09-16T05:55")
        assertShut(cash("AUS200"), "2026-09-15T23:55", "2026-09-16T06:05")
    }

    @Test
    fun holidays() {
        // Chung Yeung (observed Monday 19 October 2026): Hong Kong shut all day.
        assertShut(futures("HK50"), "2026-10-19T02:00", "2026-10-19T10:00")
        assertShut(cash("HK50"), "2026-10-19T02:00")
        assertEquals("Day after Chung Yeung Festival", cash("HK50").special(java.time.LocalDate.of(2026, 10, 19))?.name)
        // Lunar New Year's Eve 2026: morning only, no evening session.
        assertOpen(futures("HK50"), "2026-02-16T02:00")
        assertShut(futures("HK50"), "2026-02-16T05:00", "2026-02-16T10:00")
        assertFalse(futures("HK50").state(at("2026-02-16T05:00")).onBreak)
        // Australia Day 2026: day session shut, night session runs.
        assertShut(futures("AUS200"), "2026-01-26T00:00")
        assertShut(cash("AUS200"), "2026-01-26T00:00")
        assertOpen(futures("AUS200"), "2026-01-26T07:00")
        // ...and the Friday night session before it still runs.
        assertOpen(futures("AUS200"), "2026-01-23T10:00")
        // The night before Good Friday stops at midnight Sydney; none on Good Friday evening.
        assertOpen(futures("AUS200"), "2026-04-02T10:00")
        assertShut(futures("AUS200"), "2026-04-02T14:00", "2026-04-03T10:00")
        // Martin Luther King Day 2026: CME stops at 13:00 New York, reopens 18:00.
        assertOpen(futures("US500"), "2026-01-19T17:55")
        assertShut(futures("US500"), "2026-01-19T18:05")
        assertOpen(futures("US500"), "2026-01-19T23:05")
        assertShut(cash("US500"), "2026-01-19T15:00")
        // Christmas 2026: CME shut from Thursday 13:15 to Sunday 18:00.
        assertOpen(futures("US500"), "2026-12-24T18:10")
        assertShut(futures("US500"), "2026-12-24T18:20", "2026-12-25T15:00", "2026-12-27T22:55")
        assertOpen(futures("US500"), "2026-12-27T23:05")
        // Early May bank holiday: FTSE futures shut.
        assertShut(futures("UK100"), "2026-05-04T10:00")
        // Japan's Vernal Equinox Day: Tokyo shut, the CME Nikkei future trades.
        assertShut(cash("JP225"), "2026-03-20T01:00")
        assertOpen(futures("JP225"), "2026-03-20T01:00")
        // Good Friday: Eurex shut.
        assertShut(futures("GER40"), "2026-04-03T10:00")
    }

    @Test
    fun nextChange() {
        val state = futures("US500").state(at("2026-09-16T21:30"))
        assertFalse(state.open)
        assertFalse(state.onBreak)
        assertEquals(at("2026-09-16T22:00"), state.next)
        val lunch = futures("HK50").state(at("2026-09-16T03:00"))
        assertTrue(lunch.open)
        assertTrue(lunch.nextIsBreak)
        assertEquals(at("2026-09-16T04:00"), lunch.next)
        assertEquals(at("2026-09-16T05:00"), lunch.reopens)
    }

    @Test
    fun alertBoundaries() {
        // HK cash on a normal day: one open (09:30) and one close (16:00), no lunch alerts.
        val hk = cash("HK50").boundaries(at("2026-09-15T20:00"), at("2026-09-16T12:00"))
        assertEquals(listOf(at("2026-09-16T01:30") to true, at("2026-09-16T08:00") to false), hk.map { it.at to it.opening })
    }

    @Test
    fun forexSessions() {
        val london = FxSession.LONDON.venue(8 * 60, 17 * 60)
        assertOpen(london, "2026-09-16T07:30", "2026-01-14T16:30")
        assertShut(london, "2026-09-16T16:30", "2026-01-14T07:30", "2026-09-19T10:00")
        val sydney = FxSession.SYDNEY.venue(7 * 60, 16 * 60)
        // Monday 07:00 Sydney is Sunday evening in London.
        assertOpen(sydney, "2026-09-20T21:30")
        val overnight = FxSession.TOKYO.venue(22 * 60, 2 * 60)
        assertOpen(overnight, "2026-09-16T13:30", "2026-09-16T16:30")
    }
}
