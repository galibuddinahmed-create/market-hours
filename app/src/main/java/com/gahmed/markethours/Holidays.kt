package com.gahmed.markethours

import java.time.DayOfWeek
import java.time.DayOfWeek.FRIDAY
import java.time.DayOfWeek.MONDAY
import java.time.DayOfWeek.SATURDAY
import java.time.DayOfWeek.SUNDAY
import java.time.DayOfWeek.THURSDAY
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.TemporalAdjusters
import java.util.concurrent.ConcurrentHashMap

/** A weekday a market is shut, or closes early at [closeAt] (the market's own clock). */
data class Special(val name: String, val closeAt: LocalTime? = null) {
    val closed: Boolean get() = closeAt == null
}

object Dates {

    /** Easter Sunday (Gregorian), by the Meeus/Jones/Butcher method. */
    fun easter(year: Int): LocalDate {
        val a = year % 19
        val b = year / 100
        val c = year % 100
        val d = b / 4
        val e = b % 4
        val f = (b + 8) / 25
        val g = (b - f + 1) / 3
        val h = (19 * a + b - d - g + 15) % 30
        val i = c / 4
        val k = c % 4
        val l = (32 + 2 * e + 2 * i - h - k) % 7
        val m = (a + 11 * h + 22 * l) / 451
        val month = (h + l - 7 * m + 114) / 31
        val day = (h + l - 7 * m + 114) % 31 + 1
        return LocalDate.of(year, month, day)
    }

    /** The [n]th [day] of the month, e.g. the 3rd Monday of January. */
    fun nth(year: Int, month: Int, day: DayOfWeek, n: Int): LocalDate =
        LocalDate.of(year, month, 1).with(TemporalAdjusters.dayOfWeekInMonth(n, day))

    fun last(year: Int, month: Int, day: DayOfWeek): LocalDate =
        LocalDate.of(year, month, 1).with(TemporalAdjusters.lastInMonth(day))

    fun isWeekend(date: LocalDate): Boolean = date.dayOfWeek == SATURDAY || date.dayOfWeek == SUNDAY

    /** U.S. rule: a Saturday holiday is kept on Friday, a Sunday one on Monday. */
    fun usObserved(date: LocalDate): LocalDate = when (date.dayOfWeek) {
        SATURDAY -> date.minusDays(1)
        SUNDAY -> date.plusDays(1)
        else -> date
    }

    fun sundayToMonday(date: LocalDate): LocalDate = if (date.dayOfWeek == SUNDAY) date.plusDays(1) else date

    fun nextWeekday(date: LocalDate): LocalDate {
        var d = date.plusDays(1)
        while (isWeekend(d)) d = d.plusDays(1)
        return d
    }

    fun previousWeekday(date: LocalDate): LocalDate {
        var d = date.minusDays(1)
        while (isWeekend(d)) d = d.minusDays(1)
        return d
    }

    private fun equinox(year: Int, base: Double): LocalDate? {
        if (year !in 1980..2099) return null
        val day = (base + 0.242194 * (year - 1980) - (year - 1980) / 4).toInt()
        return LocalDate.of(year, if (base < 22) 3 else 9, day)
    }

    /** Japan's Vernal / Autumnal Equinox Day (the standard formula, valid 1980–2099). */
    fun vernalEquinox(year: Int): LocalDate? = equinox(year, 20.8431)
    fun autumnalEquinox(year: Int): LocalDate? = equinox(year, 23.2488)
}

/**
 * Collects a year's holidays. [rolled] holidays that fall on a weekend move to the next weekday
 * that isn't already a holiday (the British, Australian and New Zealand "substitute day"), after
 * every weekday holiday is in place – so Christmas on a Sunday moves past Boxing Day Monday.
 * Weekend days never appear in the result.
 */
class HolidayBuilder {
    private val days = sortedMapOf<LocalDate, Special>()
    private val toRoll = mutableListOf<Pair<LocalDate, String>>()

    fun closed(date: LocalDate?, name: String) {
        if (date == null || Dates.isWeekend(date)) return
        days[date] = Special(name)
    }

    fun rolled(date: LocalDate, name: String) {
        if (Dates.isWeekend(date)) toRoll += date to name else days[date] = Special(name)
    }

    /** An early close, unless the market is already shut that day. */
    fun early(date: LocalDate, name: String, closeAt: LocalTime) {
        if (Dates.isWeekend(date) || days.containsKey(date)) return
        days[date] = Special(name, closeAt)
    }

    fun has(date: LocalDate): Boolean = days.containsKey(date)

    fun build(): Map<LocalDate, Special> {
        for ((date, name) in toRoll.sortedBy { it.first }) {
            var d = date
            while (Dates.isWeekend(d) || days[d]?.closed == true) d = d.plusDays(1)
            days[d] = Special("$name (substitute day)")
        }
        toRoll.clear()
        return days.toMap()
    }
}

private fun holidays(block: HolidayBuilder.() -> Unit): Map<LocalDate, Special> =
    HolidayBuilder().apply(block).build()

private fun date(year: Int, month: Int, day: Int): LocalDate = LocalDate.of(year, month, day)

private fun time(hour: Int, minute: Int = 0): LocalTime = LocalTime.of(hour, minute)

/** Memoises a year → holidays function; every calendar is asked for the same few years over and over. */
private class YearCache(private val compute: (Int) -> Map<LocalDate, Special>) : (Int) -> Map<LocalDate, Special> {
    private val cache = ConcurrentHashMap<Int, Map<LocalDate, Special>>()
    override fun invoke(year: Int): Map<LocalDate, Special> = cache.getOrPut(year) { compute(year) }
}

/**
 * Exchange calendars: the weekdays each cash market or futures venue is shut or closes early.
 * Early-close times are in the venue's own clock.
 */
object ExchangeHolidays {

    // --- United States --------------------------------------------------------------------

    private class UsDays(year: Int) {
        val newYear: LocalDate? = date(year, 1, 1).let { if (it.dayOfWeek == SATURDAY) null else Dates.usObserved(it) }
        val mlk: LocalDate = Dates.nth(year, 1, MONDAY, 3)
        val presidents: LocalDate = Dates.nth(year, 2, MONDAY, 3)
        val goodFriday: LocalDate = Dates.easter(year).minusDays(2)
        val memorial: LocalDate = Dates.last(year, 5, MONDAY)
        val juneteenth: LocalDate = Dates.usObserved(date(year, 6, 19))
        val independence: LocalDate = Dates.usObserved(date(year, 7, 4))
        val labor: LocalDate = Dates.nth(year, 9, MONDAY, 1)
        val thanksgiving: LocalDate = Dates.nth(year, 11, THURSDAY, 4)
        val christmas: LocalDate = Dates.usObserved(date(year, 12, 25))
        /** July 3 and Christmas Eve are half days only when they fall Monday to Thursday. */
        val july3: LocalDate? = date(year, 7, 3).takeIf { it.dayOfWeek <= THURSDAY }
        val christmasEve: LocalDate? = date(year, 12, 24).takeIf { it.dayOfWeek <= THURSDAY }
    }

    /** NYSE and Nasdaq (US500, NAS100, US30, US2000 cash). Half days end at 13:00 New York. */
    val nyse: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        val us = UsDays(y)
        holidays {
            closed(us.newYear, "New Year's Day")
            closed(us.mlk, "Martin Luther King Jr. Day")
            closed(us.presidents, "Washington's Birthday")
            closed(us.goodFriday, "Good Friday")
            closed(us.memorial, "Memorial Day")
            closed(us.juneteenth, "Juneteenth")
            closed(us.independence, "Independence Day")
            closed(us.labor, "Labor Day")
            closed(us.thanksgiving, "Thanksgiving")
            closed(us.christmas, "Christmas Day")
            us.july3?.let { early(it, "Day before Independence Day", time(13)) }
            early(us.thanksgiving.plusDays(1), "Day after Thanksgiving", time(13))
            us.christmasEve?.let { early(it, "Christmas Eve", time(13)) }
        }
    }

    /**
     * CME Globex equity index futures (ES, NQ, YM, RTY and the Nikkei future behind JP225).
     * Shut on New Year's Day, Good Friday and Christmas. On other U.S. holidays trading halts at
     * 13:00 New York (12:00 Chicago), and on the U.S. half days at 13:15.
     */
    val cme: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        val us = UsDays(y)
        holidays {
            closed(us.newYear, "New Year's Day")
            closed(us.goodFriday, "Good Friday")
            closed(us.christmas, "Christmas Day")
            early(us.mlk, "Martin Luther King Jr. Day", time(13))
            early(us.presidents, "Washington's Birthday", time(13))
            early(us.memorial, "Memorial Day", time(13))
            early(us.juneteenth, "Juneteenth", time(13))
            early(us.independence, "Independence Day", time(13))
            early(us.labor, "Labor Day", time(13))
            early(us.thanksgiving, "Thanksgiving", time(13))
            us.july3?.let { early(it, "Day before Independence Day", time(13, 15)) }
            early(us.thanksgiving.plusDays(1), "Day after Thanksgiving", time(13, 15))
            us.christmasEve?.let { early(it, "Christmas Eve", time(13, 15)) }
        }
    }

    // --- United Kingdom -------------------------------------------------------------------

    private fun HolidayBuilder.englandBankHolidays(y: Int) {
        val easter = Dates.easter(y)
        rolled(date(y, 1, 1), "New Year's Day")
        closed(easter.minusDays(2), "Good Friday")
        closed(easter.plusDays(1), "Easter Monday")
        closed(Dates.nth(y, 5, MONDAY, 1), "Early May bank holiday")
        closed(Dates.last(y, 5, MONDAY), "Spring bank holiday")
        closed(Dates.last(y, 8, MONDAY), "Summer bank holiday")
        rolled(date(y, 12, 25), "Christmas Day")
        rolled(date(y, 12, 26), "Boxing Day")
    }

    private fun yearEndEarlyCloses(y: Int, closeAt: LocalTime): Map<LocalDate, Special> = holidays {
        early(date(y, 12, 24), "Christmas Eve", closeAt)
        early(date(y, 12, 31), "New Year's Eve", closeAt)
    }

    /** Adds year-end half days to a calendar without overriding days it already shuts. */
    private fun withYearEnd(base: Map<LocalDate, Special>, y: Int, closeAt: LocalTime): Map<LocalDate, Special> =
        yearEndEarlyCloses(y, closeAt).filterKeys { it !in base } + base

    /** London Stock Exchange (UK100 cash). Half days end at 12:30 London. */
    val lse: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { englandBankHolidays(y) }, y, time(12, 30))
    }

    /** ICE Futures Europe FTSE 100 future. Shut on English bank holidays; half days end at 13:00. */
    val iceFtse: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { englandBankHolidays(y) }, y, time(13))
    }

    // --- Euro area -------------------------------------------------------------------------

    private fun HolidayBuilder.europeanCore(y: Int) {
        val easter = Dates.easter(y)
        closed(date(y, 1, 1), "New Year's Day")
        closed(easter.minusDays(2), "Good Friday")
        closed(easter.plusDays(1), "Easter Monday")
        closed(date(y, 5, 1), "Labour Day")
        closed(date(y, 12, 25), "Christmas Day")
        closed(date(y, 12, 26), "Boxing Day")
    }

    /** Eurex (FDAX, FESX), Xetra (GER40 cash) and the Euro Stoxx 50 cash index: also shut 24 and 31 December. */
    val eurex: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        holidays {
            europeanCore(y)
            closed(date(y, 12, 24), "Christmas Eve")
            closed(date(y, 12, 31), "New Year's Eve")
        }
    }

    /** Euronext Paris cash and CAC 40 futures. Half days end at 14:05 Paris. */
    val euronext: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { europeanCore(y) }, y, time(14, 5))
    }

    /** BME Madrid cash and MEFF IBEX 35 futures. Half days end at 14:00 Madrid. */
    val bme: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { europeanCore(y) }, y, time(14))
    }

    // --- Japan -----------------------------------------------------------------------------

    /** Japan's national holidays, with substitute holidays and the "citizens' holiday" between two holidays. */
    fun japanNational(y: Int): Map<LocalDate, String> {
        val base = sortedMapOf<LocalDate, String>()
        base[date(y, 1, 1)] = "New Year's Day"
        base[Dates.nth(y, 1, MONDAY, 2)] = "Coming of Age Day"
        base[date(y, 2, 11)] = "National Foundation Day"
        base[date(y, 2, 23)] = "Emperor's Birthday"
        Dates.vernalEquinox(y)?.let { base[it] = "Vernal Equinox Day" }
        base[date(y, 4, 29)] = "Shōwa Day"
        base[date(y, 5, 3)] = "Constitution Memorial Day"
        base[date(y, 5, 4)] = "Greenery Day"
        base[date(y, 5, 5)] = "Children's Day"
        base[Dates.nth(y, 7, MONDAY, 3)] = "Marine Day"
        base[date(y, 8, 11)] = "Mountain Day"
        base[Dates.nth(y, 9, MONDAY, 3)] = "Respect for the Aged Day"
        Dates.autumnalEquinox(y)?.let { base[it] = "Autumnal Equinox Day" }
        base[Dates.nth(y, 10, MONDAY, 2)] = "Sports Day"
        base[date(y, 11, 3)] = "Culture Day"
        base[date(y, 11, 23)] = "Labour Thanksgiving Day"

        val result = sortedMapOf<LocalDate, String>()
        result.putAll(base)
        // A day squeezed between two holidays is a holiday too.
        for (d in base.keys) {
            val gap = d.plusDays(1)
            if (gap !in base && gap.plusDays(1) in base && gap.dayOfWeek != SUNDAY) result[gap] = "Citizens' Holiday"
        }
        // A holiday on Sunday moves to the next day that isn't already a holiday.
        for (d in base.keys.filter { it.dayOfWeek == SUNDAY }) {
            var sub = d.plusDays(1)
            while (sub in result) sub = sub.plusDays(1)
            result[sub] = "Substitute holiday (${base[d]})"
        }
        return result
    }

    /** Tokyo Stock Exchange (JP225 cash): national holidays plus 2–3 January and 31 December. */
    val tse: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        holidays {
            japanNational(y).forEach { (d, name) -> closed(d, name) }
            closed(date(y, 1, 2), "New Year holiday")
            closed(date(y, 1, 3), "New Year holiday")
            closed(date(y, 12, 31), "Year-end holiday")
        }
    }

    // --- Hong Kong -------------------------------------------------------------------------

    /** Weekday general holidays as gazetted by the Hong Kong government (gov.hk). */
    private val hongKongTable: Map<Int, List<Pair<String, String>>> = mapOf(
        2026 to listOf(
            "01-01" to "New Year's Day",
            "02-17" to "Lunar New Year's Day",
            "02-18" to "Second day of Lunar New Year",
            "02-19" to "Third day of Lunar New Year",
            "04-03" to "Good Friday",
            "04-06" to "Day after Ching Ming Festival",
            "04-07" to "Day after Easter Monday",
            "05-01" to "Labour Day",
            "05-25" to "Day after the Birthday of the Buddha",
            "06-19" to "Tuen Ng Festival",
            "07-01" to "HKSAR Establishment Day",
            "10-01" to "National Day",
            "10-19" to "Day after Chung Yeung Festival",
            "12-25" to "Christmas Day",
        ),
        2027 to listOf(
            "01-01" to "New Year's Day",
            "02-08" to "Third day of Lunar New Year",
            "02-09" to "Fourth day of Lunar New Year",
            "03-26" to "Good Friday",
            "03-29" to "Easter Monday",
            "04-05" to "Ching Ming Festival",
            "05-13" to "Birthday of the Buddha",
            "06-09" to "Tuen Ng Festival",
            "07-01" to "HKSAR Establishment Day",
            "09-16" to "Day after Mid-Autumn Festival",
            "10-01" to "National Day",
            "10-08" to "Chung Yeung Festival",
            "12-27" to "First weekday after Christmas Day",
        ),
    )

    /** Lunar New Year's Eve: Hong Kong trades the morning only. */
    private val hongKongLunarEve: Map<Int, String> = mapOf(2026 to "02-16", 2027 to "02-05")

    /** Years whose lunar-calendar holidays (Lunar New Year, Ching Ming, Buddha, Tuen Ng, Mid-Autumn, Chung Yeung) are known. */
    fun hongKongLunarKnown(year: Int): Boolean = year in hongKongTable

    private fun hongKongFixedOnly(y: Int): Map<LocalDate, String> {
        val easter = Dates.easter(y)
        val days = sortedMapOf<LocalDate, String>()
        days[Dates.sundayToMonday(date(y, 1, 1))] = "New Year's Day"
        days[easter.minusDays(2)] = "Good Friday"
        days[easter.plusDays(1)] = "Easter Monday"
        days[Dates.sundayToMonday(date(y, 5, 1))] = "Labour Day"
        days[Dates.sundayToMonday(date(y, 7, 1))] = "HKSAR Establishment Day"
        days[Dates.sundayToMonday(date(y, 10, 1))] = "National Day"
        days[Dates.sundayToMonday(date(y, 12, 25))] = "Christmas Day"
        days[Dates.nextWeekday(date(y, 12, 25))] = "First weekday after Christmas Day"
        return days
    }

    /**
     * HKEX cash and HKFE futures (HK50). On Christmas Eve, New Year's Eve and Lunar New Year's Eve
     * both trade the morning only, with no evening session.
     */
    val hkex: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        holidays {
            val table = hongKongTable[y]
            if (table != null) {
                table.forEach { (md, name) -> closed(LocalDate.parse("$y-$md"), name) }
            } else {
                hongKongFixedOnly(y).forEach { (d, name) -> closed(d, name) }
            }
            hongKongLunarEve[y]?.let { early(LocalDate.parse("$y-$it"), "Lunar New Year's Eve", time(12)) }
            early(date(y, 12, 24), "Christmas Eve", time(12))
            early(date(y, 12, 31), "New Year's Eve", time(12))
        }
    }

    // --- Australia -------------------------------------------------------------------------

    private fun HolidayBuilder.asxClosures(y: Int) {
        val easter = Dates.easter(y)
        rolled(date(y, 1, 1), "New Year's Day")
        rolled(date(y, 1, 26), "Australia Day")
        closed(easter.minusDays(2), "Good Friday")
        closed(easter.plusDays(1), "Easter Monday")
        closed(date(y, 4, 25), "Anzac Day")
        closed(Dates.nth(y, 6, MONDAY, 2), "King's Birthday")
        rolled(date(y, 12, 25), "Christmas Day")
        rolled(date(y, 12, 26), "Boxing Day")
    }

    /** ASX cash (AUS200). Half days end at 14:10 Sydney. */
    val asx: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { asxClosures(y) }, y, time(14, 10))
    }

    /** ASX 24 SPI 200 futures. Half days end at 14:30 Sydney, with no night session. */
    val asx24: (Int) -> Map<LocalDate, Special> = YearCache { y ->
        withYearEnd(holidays { asxClosures(y) }, y, time(14, 30))
    }

    /** No holidays: the forex sessions run every weekday. */
    val none: (Int) -> Map<LocalDate, Special> = { emptyMap() }
}

/** Bank holidays of each currency's home country, for the economic calendar. Weekdays only. */
object BankHolidays {

    private val cache = ConcurrentHashMap<Pair<Currency, Int>, Map<LocalDate, String>>()

    fun of(currency: Currency, year: Int): Map<LocalDate, String> =
        cache.getOrPut(currency to year) { compute(currency, year) }

    /** Holidays from [from] to [to] inclusive, soonest first. */
    fun between(currency: Currency, from: LocalDate, to: LocalDate): List<Pair<LocalDate, String>> =
        (from.year..to.year).flatMap { y -> of(currency, y).entries.map { it.key to it.value } }
            .filter { it.first in from..to }
            .sortedBy { it.first }

    private fun compute(currency: Currency, y: Int): Map<LocalDate, String> {
        val easter = Dates.easter(y)
        val goodFriday = easter.minusDays(2)
        val easterMonday = easter.plusDays(1)
        val ascension = easter.plusDays(39)
        val whitMonday = easter.plusDays(50)
        val built: Map<LocalDate, Special> = when (currency) {
            Currency.USD -> holidays {
                // Federal holidays as observed (Saturday → Friday, Sunday → Monday). New Year's Day
                // on a Saturday isn't moved back into the old year.
                closed(Dates.sundayToMonday(date(y, 1, 1)), "New Year's Day")
                closed(Dates.nth(y, 1, MONDAY, 3), "Martin Luther King Jr. Day")
                closed(Dates.nth(y, 2, MONDAY, 3), "Washington's Birthday")
                closed(Dates.last(y, 5, MONDAY), "Memorial Day")
                closed(Dates.usObserved(date(y, 6, 19)), "Juneteenth")
                closed(Dates.usObserved(date(y, 7, 4)), "Independence Day")
                closed(Dates.nth(y, 9, MONDAY, 1), "Labor Day")
                closed(Dates.nth(y, 10, MONDAY, 2), "Columbus Day")
                closed(Dates.usObserved(date(y, 11, 11)), "Veterans Day")
                closed(Dates.nth(y, 11, THURSDAY, 4), "Thanksgiving")
                closed(Dates.usObserved(date(y, 12, 25)), "Christmas Day")
            }
            Currency.EUR -> holidays {
                closed(date(y, 5, 8), "Victory in Europe Day (France)")
                closed(ascension, "Ascension Day (Germany, France)")
                closed(whitMonday, "Whit Monday (Germany, France)")
                closed(date(y, 7, 14), "Bastille Day (France)")
                closed(date(y, 8, 15), "Assumption Day (France, Italy)")
                closed(date(y, 10, 3), "German Unity Day (Germany)")
                closed(date(y, 11, 1), "All Saints' Day (France, Italy)")
                closed(date(y, 11, 11), "Armistice Day (France)")
                // TARGET2 closing days: euro-area payments shut everywhere.
                closed(date(y, 1, 1), "New Year's Day (all euro area)")
                closed(goodFriday, "Good Friday (all euro area)")
                closed(easterMonday, "Easter Monday (all euro area)")
                closed(date(y, 5, 1), "Labour Day (all euro area)")
                closed(date(y, 12, 25), "Christmas Day (all euro area)")
                closed(date(y, 12, 26), "Boxing Day (all euro area)")
            }
            Currency.GBP -> holidays {
                rolled(date(y, 1, 1), "New Year's Day")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                closed(Dates.nth(y, 5, MONDAY, 1), "Early May bank holiday")
                closed(Dates.last(y, 5, MONDAY), "Spring bank holiday")
                closed(Dates.last(y, 8, MONDAY), "Summer bank holiday")
                rolled(date(y, 12, 25), "Christmas Day")
                rolled(date(y, 12, 26), "Boxing Day")
            }
            Currency.JPY -> holidays {
                ExchangeHolidays.japanNational(y).forEach { (d, name) -> closed(d, name) }
                closed(date(y, 1, 2), "New Year bank holiday")
                closed(date(y, 1, 3), "New Year bank holiday")
                closed(date(y, 12, 31), "Year-end bank holiday")
            }
            Currency.CHF -> holidays {
                closed(date(y, 1, 1), "New Year's Day")
                closed(date(y, 1, 2), "Berchtold's Day")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                closed(ascension, "Ascension Day")
                closed(whitMonday, "Whit Monday")
                closed(date(y, 8, 1), "Swiss National Day")
                closed(date(y, 12, 25), "Christmas Day")
                closed(date(y, 12, 26), "St Stephen's Day")
            }
            Currency.CAD -> holidays {
                rolled(date(y, 1, 1), "New Year's Day")
                closed(Dates.nth(y, 2, MONDAY, 3), "Family Day")
                closed(goodFriday, "Good Friday")
                closed(date(y, 5, 25).with(TemporalAdjusters.previous(MONDAY)), "Victoria Day")
                rolled(date(y, 7, 1), "Canada Day")
                closed(Dates.nth(y, 8, MONDAY, 1), "Civic Holiday")
                closed(Dates.nth(y, 9, MONDAY, 1), "Labour Day")
                rolled(date(y, 9, 30), "National Day for Truth and Reconciliation")
                closed(Dates.nth(y, 10, MONDAY, 2), "Thanksgiving")
                rolled(date(y, 11, 11), "Remembrance Day")
                rolled(date(y, 12, 25), "Christmas Day")
                rolled(date(y, 12, 26), "Boxing Day")
            }
            Currency.AUD -> holidays {
                // New South Wales, where the Reserve Bank's payment system is run.
                rolled(date(y, 1, 1), "New Year's Day")
                rolled(date(y, 1, 26), "Australia Day")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                closed(date(y, 4, 25), "Anzac Day")
                closed(Dates.nth(y, 6, MONDAY, 2), "King's Birthday")
                closed(Dates.nth(y, 8, MONDAY, 1), "Bank Holiday")
                closed(Dates.nth(y, 10, MONDAY, 1), "Labour Day")
                rolled(date(y, 12, 25), "Christmas Day")
                rolled(date(y, 12, 26), "Boxing Day")
            }
            Currency.NZD -> holidays {
                rolled(date(y, 1, 1), "New Year's Day")
                rolled(date(y, 1, 2), "Day after New Year's Day")
                rolled(date(y, 2, 6), "Waitangi Day")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                rolled(date(y, 4, 25), "Anzac Day")
                closed(Dates.nth(y, 6, MONDAY, 1), "King's Birthday")
                MATARIKI[y]?.let { closed(LocalDate.parse("$y-$it"), "Matariki") }
                closed(Dates.nth(y, 10, MONDAY, 4), "Labour Day")
                rolled(date(y, 12, 25), "Christmas Day")
                rolled(date(y, 12, 26), "Boxing Day")
            }
            Currency.NOK -> holidays {
                closed(date(y, 1, 1), "New Year's Day")
                closed(easter.minusDays(3), "Maundy Thursday")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                closed(date(y, 5, 1), "Labour Day")
                closed(date(y, 5, 17), "Constitution Day")
                closed(ascension, "Ascension Day")
                closed(whitMonday, "Whit Monday")
                closed(date(y, 12, 24), "Christmas Eve (banks closed)")
                closed(date(y, 12, 25), "Christmas Day")
                closed(date(y, 12, 26), "Boxing Day")
                closed(date(y, 12, 31), "New Year's Eve (banks closed)")
            }
            Currency.SEK -> holidays {
                closed(date(y, 1, 1), "New Year's Day")
                closed(date(y, 1, 6), "Epiphany")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Easter Monday")
                closed(date(y, 5, 1), "Labour Day")
                closed(ascension, "Ascension Day")
                closed(date(y, 6, 6), "National Day")
                closed(date(y, 6, 19).with(TemporalAdjusters.nextOrSame(FRIDAY)), "Midsummer Eve")
                closed(date(y, 12, 24), "Christmas Eve")
                closed(date(y, 12, 25), "Christmas Day")
                closed(date(y, 12, 26), "Boxing Day")
                closed(date(y, 12, 31), "New Year's Eve")
            }
            Currency.SGD -> holidays {
                // Chinese New Year, Hari Raya, Vesak and Deepavali follow the lunar and Islamic
                // calendars: Singapore's gazetted list (mom.gov.sg) for the years known, else the fixed-date ones.
                val table = SINGAPORE[y]
                if (table != null) {
                    table.forEach { (md, name) -> closed(LocalDate.parse("$y-$md"), name) }
                } else {
                    closed(Dates.sundayToMonday(date(y, 1, 1)), "New Year's Day")
                    closed(goodFriday, "Good Friday")
                    closed(Dates.sundayToMonday(date(y, 5, 1)), "Labour Day")
                    closed(Dates.sundayToMonday(date(y, 8, 9)), "National Day")
                    closed(Dates.sundayToMonday(date(y, 12, 25)), "Christmas Day")
                }
            }
            Currency.MXN -> holidays {
                // Mexican bank holidays (CNBV): banks and Banxico's FIX are closed.
                closed(date(y, 1, 1), "New Year's Day")
                closed(Dates.nth(y, 2, MONDAY, 1), "Constitution Day")
                closed(Dates.nth(y, 3, MONDAY, 3), "Benito Juárez's Birthday")
                closed(easter.minusDays(3), "Holy Thursday")
                closed(goodFriday, "Good Friday")
                closed(date(y, 5, 1), "Labour Day")
                closed(date(y, 9, 16), "Independence Day")
                closed(date(y, 11, 2), "Day of the Dead")
                closed(Dates.nth(y, 11, MONDAY, 3), "Revolution Day")
                closed(date(y, 12, 12), "Day of the Virgin of Guadalupe")
                closed(date(y, 12, 25), "Christmas Day")
            }
            Currency.ZAR -> holidays {
                // South Africa: a holiday on a Sunday is kept on the Monday.
                closed(Dates.sundayToMonday(date(y, 1, 1)), "New Year's Day")
                closed(Dates.sundayToMonday(date(y, 3, 21)), "Human Rights Day")
                closed(goodFriday, "Good Friday")
                closed(easterMonday, "Family Day")
                closed(Dates.sundayToMonday(date(y, 4, 27)), "Freedom Day")
                closed(Dates.sundayToMonday(date(y, 5, 1)), "Workers' Day")
                closed(Dates.sundayToMonday(date(y, 6, 16)), "Youth Day")
                closed(Dates.sundayToMonday(date(y, 8, 9)), "National Women's Day")
                closed(Dates.sundayToMonday(date(y, 9, 24)), "Heritage Day")
                closed(Dates.sundayToMonday(date(y, 12, 16)), "Day of Reconciliation")
                closed(Dates.sundayToMonday(date(y, 12, 25)), "Christmas Day")
                closed(Dates.sundayToMonday(date(y, 12, 26)), "Day of Goodwill")
            }
        }
        return built.mapValues { it.value.name }
    }

    /** Singapore's weekday public holidays as gazetted by the Ministry of Manpower, with Mondays in lieu. */
    private val SINGAPORE: Map<Int, List<Pair<String, String>>> = mapOf(
        2026 to listOf(
            "01-01" to "New Year's Day",
            "02-17" to "Chinese New Year",
            "02-18" to "Chinese New Year (day 2)",
            "04-03" to "Good Friday",
            "05-01" to "Labour Day",
            "05-27" to "Hari Raya Haji",
            "06-01" to "Vesak Day (Monday in lieu)",
            "08-10" to "National Day (Monday in lieu)",
            "11-09" to "Deepavali (Monday in lieu)",
            "12-25" to "Christmas Day",
        ),
        2027 to listOf(
            "01-01" to "New Year's Day",
            "02-08" to "Chinese New Year (Monday in lieu)",
            "03-10" to "Hari Raya Puasa",
            "03-26" to "Good Friday",
            "05-17" to "Hari Raya Haji",
            "05-20" to "Vesak Day",
            "08-09" to "National Day",
            "10-28" to "Deepavali",
        ),
    )

    /** New Zealand's Matariki public holiday, set by law for each year. */
    private val MATARIKI = mapOf(
        2025 to "06-20", 2026 to "07-10", 2027 to "06-25", 2028 to "07-14",
        2029 to "07-06", 2030 to "06-21", 2031 to "07-11", 2032 to "07-02",
    )
}
