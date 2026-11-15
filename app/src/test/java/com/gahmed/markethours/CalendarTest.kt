package com.gahmed.markethours

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class CalendarTest {

    private val sample: String =
        javaClass.classLoader!!.getResourceAsStream("ff_sample.json")!!.bufferedReader().use { it.readText() }

    @Test
    fun parsesForexFactoryWeek() {
        val events = ForexFactory.parse(sample)
        assertEquals(15, events.size)
        val jpyHoliday = events.first { it.currency == "JPY" }
        assertEquals(Impact.HOLIDAY, jpyHoliday.impact)
        assertNull(jpyHoliday.time)
        // 19:00 New York on Sunday 11 October is Monday 12 October in Tokyo.
        assertEquals(LocalDate.of(2026, 10, 12), jpyHoliday.date)
        val cpi = events.first { it.title == "CPI m/m" }
        assertEquals(Instant.parse("2026-10-14T12:30:00Z"), cpi.time)
        assertEquals("0.6%", cpi.forecast)
        assertEquals("0.4%", cpi.previous)
        assertEquals(Impact.HIGH, cpi.impact)
    }

    @Test
    fun mergeNamesHolidaysAndAddsNordicDecisions() {
        val ff = ForexFactory.parse(sample)
        val merged = CalendarMerge.merge(ff, LocalDate.of(2026, 10, 11), LocalDate.of(2026, 11, 6))
        val jpy = merged.filter { it.currency == "JPY" && it.impact == Impact.HOLIDAY && it.date == LocalDate.of(2026, 10, 12) }
        assertEquals(listOf("Sports Day"), jpy.map { it.title })
        val usd = merged.filter { it.currency == "USD" && it.impact == Impact.HOLIDAY && it.date == LocalDate.of(2026, 10, 12) }
        assertEquals(listOf("Columbus Day"), usd.map { it.title })
        assertTrue(merged.any { it.currency == "NOK" && it.title.startsWith("Norges Bank") && it.time == Instant.parse("2026-11-05T09:00:00Z") })
        assertTrue(merged.any { it.currency == "SEK" && it.title.startsWith("Riksbank") && it.time == Instant.parse("2026-11-04T08:30:00Z") })
        assertTrue(merged.any { it.currency == "USD" && it.title == "Veterans Day" }.not())
    }

    @Test
    fun builtInReleasesForCurrenciesForexFactoryLacks() {
        val merged = CalendarMerge.merge(ForexFactory.parse(sample), LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 31))
        fun at(currency: String, title: String) = merged.filter { it.currency == currency && it.title == title }.mapNotNull { it.time }
        // 10:00 Johannesburg (UTC+2), 06:00 Mexico City (UTC-6, no daylight saving), 13:00 Singapore (UTC+8).
        assertTrue(Instant.parse("2026-11-18T08:00:00Z") in at("ZAR", "CPI"))
        assertTrue(Instant.parse("2026-11-19T13:00:00Z") in at("ZAR", "SARB Interest Rate Decision"))
        assertTrue(Instant.parse("2026-12-09T12:00:00Z") in at("MXN", "CPI (monthly)"))
        assertTrue(Instant.parse("2026-12-17T19:00:00Z") in at("MXN", "Banxico Interest Rate Decision"))
        assertTrue(Instant.parse("2026-11-23T05:00:00Z") in at("SGD", "CPI"))
        // Their bank holidays are in the calendar too.
        assertTrue(merged.any { it.currency == "MXN" && it.impact == Impact.HOLIDAY && it.title == "Revolution Day" && it.date == LocalDate.of(2026, 11, 16) })
        assertTrue(merged.any { it.currency == "ZAR" && it.impact == Impact.HOLIDAY && it.title == "Day of Reconciliation" })
        assertTrue(merged.any { it.currency == "SGD" && it.impact == Impact.HOLIDAY && it.title == "Christmas Day" })
        assertTrue(merged.filter { it.currency in setOf("SGD", "MXN", "ZAR") }.all { it.isTracked })
    }

    @Test
    fun ffWeekEndsOnSaturday() {
        assertEquals(LocalDate.of(2026, 10, 17), CalendarMerge.ffCoversUntil(ForexFactory.parse(sample)))
    }

    @Test
    fun marketNotes() {
        val notes = MarketNotes.forDay(LocalDate.of(2026, 10, 19)) { it.toString() }
        assertEquals(listOf("HK50"), notes.map { it.index.key })
        assertEquals("HK50: cash and futures shut – Day after Chung Yeung Festival", notes.single().text)
        val thanksgiving = MarketNotes.forDay(LocalDate.of(2026, 11, 26)) { "18:00" }
        assertEquals(
            "US500: cash shut, futures close early at 18:00 – Thanksgiving",
            thanksgiving.first { it.index.key == "US500" }.text,
        )
        val equinox = MarketNotes.forDay(LocalDate.of(2026, 3, 20)) { "" }
        assertEquals("JP225: cash shut, futures trade – Vernal Equinox Day", equinox.single { it.index.key == "JP225" }.text)
    }
}
