package com.gahmed.markethours

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalTime

/**
 * Checked against the exchanges' own published lists (NYSE 2026–2028 release, Eurex 2026 trading
 * calendar, gov.hk 2026/2027 general holidays) and against the days Fusion's index CFDs were
 * shut or short in 2025–2026.
 */
class HolidaysTest {

    private fun closedDays(map: Map<LocalDate, Special>): List<String> =
        map.filterValues { it.closed }.keys.sorted().map { it.toString().substring(5) }

    private fun earlyDays(map: Map<LocalDate, Special>): Map<String, LocalTime?> =
        map.filterValues { !it.closed }.toSortedMap().entries.associate { it.key.toString().substring(5) to it.value.closeAt }

    private fun bank(currency: Currency, year: Int): List<String> =
        BankHolidays.of(currency, year).keys.sorted().map { it.toString().substring(5) }

    @Test
    fun easter() {
        assertEquals(LocalDate.of(2025, 4, 20), Dates.easter(2025))
        assertEquals(LocalDate.of(2026, 4, 5), Dates.easter(2026))
        assertEquals(LocalDate.of(2027, 3, 28), Dates.easter(2027))
    }

    @Test
    fun nyse() {
        assertEquals(
            listOf("01-01", "01-19", "02-16", "04-03", "05-25", "06-19", "07-03", "09-07", "11-26", "12-25"),
            closedDays(ExchangeHolidays.nyse(2026)),
        )
        assertEquals(mapOf("11-27" to LocalTime.of(13, 0), "12-24" to LocalTime.of(13, 0)), earlyDays(ExchangeHolidays.nyse(2026)))
        assertEquals(
            listOf("01-01", "01-18", "02-15", "03-26", "05-31", "06-18", "07-05", "09-06", "11-25", "12-24"),
            closedDays(ExchangeHolidays.nyse(2027)),
        )
        assertEquals(mapOf("11-26" to LocalTime.of(13, 0)), earlyDays(ExchangeHolidays.nyse(2027)))
    }

    @Test
    fun cme() {
        val y2026 = ExchangeHolidays.cme(2026)
        assertEquals(listOf("01-01", "04-03", "12-25"), closedDays(y2026))
        val one = LocalTime.of(13, 0)
        val quarterPast = LocalTime.of(13, 15)
        assertEquals(
            mapOf(
                "01-19" to one, "02-16" to one, "05-25" to one, "06-19" to one, "07-03" to one,
                "09-07" to one, "11-26" to one, "11-27" to quarterPast, "12-24" to quarterPast,
            ),
            earlyDays(y2026),
        )
    }

    @Test
    fun eurexAndXetra() {
        assertEquals(listOf("01-01", "04-03", "04-06", "05-01", "12-24", "12-25", "12-31"), closedDays(ExchangeHolidays.eurex(2026)))
        assertEquals(listOf("01-01", "04-18", "04-21", "05-01", "12-24", "12-25", "12-26", "12-31"), closedDays(ExchangeHolidays.eurex(2025)))
    }

    @Test
    fun euronextAndBme() {
        assertEquals(listOf("01-01", "04-03", "04-06", "05-01", "12-25"), closedDays(ExchangeHolidays.euronext(2026)))
        assertEquals(mapOf("12-24" to LocalTime.of(14, 5), "12-31" to LocalTime.of(14, 5)), earlyDays(ExchangeHolidays.euronext(2026)))
        assertEquals(mapOf("12-24" to LocalTime.of(14, 0), "12-31" to LocalTime.of(14, 0)), earlyDays(ExchangeHolidays.bme(2026)))
    }

    @Test
    fun london() {
        val lse = ExchangeHolidays.lse(2026)
        assertEquals(listOf("01-01", "04-03", "04-06", "05-04", "05-25", "08-31", "12-25", "12-28"), closedDays(lse))
        assertEquals(mapOf("12-24" to LocalTime.of(12, 30), "12-31" to LocalTime.of(12, 30)), earlyDays(lse))
        // 2027: Christmas on Saturday, Boxing Day on Sunday.
        assertEquals(listOf("01-01", "03-26", "03-29", "05-03", "05-31", "08-30", "12-27", "12-28"), closedDays(ExchangeHolidays.lse(2027)))
        // 2022: Christmas on Sunday moves past Boxing Day Monday.
        assertEquals(listOf("12-26", "12-27"), closedDays(ExchangeHolidays.lse(2022)).filter { it.startsWith("12") })
        assertEquals(LocalTime.of(13, 0), ExchangeHolidays.iceFtse(2026)[LocalDate.of(2026, 12, 24)]?.closeAt)
    }

    @Test
    fun tokyo() {
        assertEquals(
            listOf(
                "01-01", "01-02", "01-12", "02-11", "02-23", "03-20", "04-29", "05-04", "05-05", "05-06",
                "07-20", "08-11", "09-21", "09-22", "09-23", "10-12", "11-03", "11-23", "12-31",
            ),
            closedDays(ExchangeHolidays.tse(2026)),
        )
        assertEquals(
            listOf(
                "01-01", "01-11", "02-11", "02-23", "03-22", "04-29", "05-03", "05-04", "05-05",
                "07-19", "08-11", "09-20", "09-23", "10-11", "11-03", "11-23", "12-31",
            ),
            closedDays(ExchangeHolidays.tse(2027)),
        )
    }

    @Test
    fun hongKong() {
        val y2026 = ExchangeHolidays.hkex(2026)
        assertEquals(
            listOf("01-01", "02-17", "02-18", "02-19", "04-03", "04-06", "04-07", "05-01", "05-25", "06-19", "07-01", "10-01", "10-19", "12-25"),
            closedDays(y2026),
        )
        val noon = LocalTime.of(12, 0)
        assertEquals(mapOf("02-16" to noon, "12-24" to noon, "12-31" to noon), earlyDays(y2026))
        assertEquals(
            listOf("01-01", "02-08", "02-09", "03-26", "03-29", "04-05", "05-13", "06-09", "07-01", "09-16", "10-01", "10-08", "12-27"),
            closedDays(ExchangeHolidays.hkex(2027)),
        )
    }

    @Test
    fun australia() {
        val asx = ExchangeHolidays.asx(2026)
        assertEquals(listOf("01-01", "01-26", "04-03", "04-06", "06-08", "12-25", "12-28"), closedDays(asx))
        assertEquals(mapOf("12-24" to LocalTime.of(14, 10), "12-31" to LocalTime.of(14, 10)), earlyDays(asx))
        assertEquals(listOf("01-01", "01-27", "04-18", "04-21", "04-25", "06-09", "12-25", "12-26"), closedDays(ExchangeHolidays.asx(2025)))
    }

    @Test
    fun singaporeMexicoSouthAfrica2026() {
        assertEquals(
            listOf("01-01", "02-17", "02-18", "04-03", "05-01", "05-27", "06-01", "08-10", "11-09", "12-25"),
            bank(Currency.SGD, 2026),
        )
        assertEquals(
            listOf("01-01", "02-08", "03-10", "03-26", "05-17", "05-20", "08-09", "10-28"),
            bank(Currency.SGD, 2027),
        )
        assertEquals(
            listOf("01-01", "02-02", "03-16", "04-02", "04-03", "05-01", "09-16", "11-02", "11-16", "12-25"),
            bank(Currency.MXN, 2026),
        )
        assertEquals(
            listOf("01-01", "04-03", "04-06", "04-27", "05-01", "06-16", "08-10", "09-24", "12-16", "12-25"),
            bank(Currency.ZAR, 2026),
        )
    }

    @Test
    fun bankHolidays2026() {
        assertEquals(
            listOf("01-01", "01-19", "02-16", "05-25", "06-19", "07-03", "09-07", "10-12", "11-11", "11-26", "12-25"),
            bank(Currency.USD, 2026),
        )
        assertEquals(
            listOf("01-01", "04-03", "04-06", "05-04", "05-25", "08-31", "12-25", "12-28"),
            bank(Currency.GBP, 2026),
        )
        assertEquals(
            listOf(
                "01-01", "01-02", "01-12", "02-11", "02-23", "03-20", "04-29", "05-04", "05-05", "05-06",
                "07-20", "08-11", "09-21", "09-22", "09-23", "10-12", "11-03", "11-23", "12-31",
            ),
            bank(Currency.JPY, 2026),
        )
        assertEquals(listOf("01-01", "01-02", "04-03", "04-06", "05-14", "05-25", "12-25"), bank(Currency.CHF, 2026))
        assertEquals(
            listOf("01-01", "01-26", "04-03", "04-06", "06-08", "08-03", "10-05", "12-25", "12-28"),
            bank(Currency.AUD, 2026),
        )
        assertEquals(
            listOf("01-01", "01-02", "02-06", "04-03", "04-06", "04-27", "06-01", "07-10", "10-26", "12-25", "12-28"),
            bank(Currency.NZD, 2026),
        )
        assertEquals(
            listOf("01-01", "04-02", "04-03", "04-06", "05-01", "05-14", "05-25", "12-24", "12-25", "12-31"),
            bank(Currency.NOK, 2026),
        )
        assertEquals(
            listOf("01-01", "01-06", "04-03", "04-06", "05-01", "05-14", "06-19", "12-24", "12-25", "12-31"),
            bank(Currency.SEK, 2026),
        )
        assertEquals(
            listOf("01-01", "02-16", "04-03", "05-18", "07-01", "08-03", "09-07", "09-30", "10-12", "11-11", "12-25", "12-28"),
            bank(Currency.CAD, 2026),
        )
        assertEquals(
            listOf("01-01", "04-03", "04-06", "05-01", "05-08", "05-14", "05-25", "07-14", "11-11", "12-25"),
            bank(Currency.EUR, 2026),
        )
    }
}
