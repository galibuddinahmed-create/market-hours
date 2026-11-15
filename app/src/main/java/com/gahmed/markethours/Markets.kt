package com.gahmed.markethours

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

object Zones {
    val NEW_YORK: ZoneId = ZoneId.of("America/New_York")
    val LONDON: ZoneId = ZoneId.of("Europe/London")
    val BERLIN: ZoneId = ZoneId.of("Europe/Berlin")
    val PARIS: ZoneId = ZoneId.of("Europe/Paris")
    val MADRID: ZoneId = ZoneId.of("Europe/Madrid")
    val ZURICH: ZoneId = ZoneId.of("Europe/Zurich")
    val OSLO: ZoneId = ZoneId.of("Europe/Oslo")
    val STOCKHOLM: ZoneId = ZoneId.of("Europe/Stockholm")
    val TOKYO: ZoneId = ZoneId.of("Asia/Tokyo")
    val HONG_KONG: ZoneId = ZoneId.of("Asia/Hong_Kong")
    val SYDNEY: ZoneId = ZoneId.of("Australia/Sydney")
    val TORONTO: ZoneId = ZoneId.of("America/Toronto")
    val AUCKLAND: ZoneId = ZoneId.of("Pacific/Auckland")
    val SINGAPORE: ZoneId = ZoneId.of("Asia/Singapore")
    val MEXICO_CITY: ZoneId = ZoneId.of("America/Mexico_City")
    val JOHANNESBURG: ZoneId = ZoneId.of("Africa/Johannesburg")

    fun usDst(day: LocalDate): Boolean =
        NEW_YORK.rules.isDaylightSavings(ZonedDateTime.of(day, LocalTime.NOON, NEW_YORK).toInstant())
}

/** The currencies the app follows (the G10 plus SGD, MXN and ZAR), with the time zone their bank holidays follow. */
enum class Currency(val country: String, val zone: ZoneId) {
    USD("United States", Zones.NEW_YORK),
    EUR("Euro area", Zones.BERLIN),
    GBP("United Kingdom", Zones.LONDON),
    JPY("Japan", Zones.TOKYO),
    CHF("Switzerland", Zones.ZURICH),
    CAD("Canada", Zones.TORONTO),
    AUD("Australia", Zones.SYDNEY),
    NZD("New Zealand", Zones.AUCKLAND),
    NOK("Norway", Zones.OSLO),
    SEK("Sweden", Zones.STOCKHOLM),
    SGD("Singapore", Zones.SINGAPORE),
    MXN("Mexico", Zones.MEXICO_CITY),
    ZAR("South Africa", Zones.JOHANNESBURG);

    companion object {
        fun of(code: String): Currency? = entries.firstOrNull { it.name == code }
    }
}

private fun t(hour: Int, minute: Int = 0): LocalTime = LocalTime.of(hour, minute)

/**
 * ASX 24 SPI 200 futures: a day session 09:50–16:30 and a night session from 17:10 to 07:00 the
 * next morning (08:00 while the U.S. is on winter time). The night session also runs on the
 * evening of Australia-only holidays (Australia Day, Anzac Day, King's Birthday), but not on
 * New Year's Day, Good Friday, Easter Monday, Christmas, Boxing Day or the year-end half days,
 * and the night before Good Friday stops at midnight – as Fusion's AUS200 traded in 2025–2026.
 */
class Asx24Venue : Venue("ASX 24 (SPI 200 futures)", Zones.SYDNEY, emptyList(), ExchangeHolidays.asx24) {
    private val daySession = SegSpec(t(9, 50), t(16, 30))
    private val night = SegSpec(0, { _: LocalDate -> t(17, 10) }, 1, { d -> if (Zones.usDst(d)) t(7) else t(8) })
    private val nightToMidnight = SegSpec(t(17, 10), t(0))
    private val noNightAfter = listOf("New Year", "Good Friday", "Easter Monday", "Christmas", "Boxing")

    override fun spansOf(day: LocalDate): List<Span> {
        if (Dates.isWeekend(day)) return emptyList()
        val special = special(day)
        val raw = mutableListOf<Pair<Instant, Instant>>()
        if (special?.closed != true) raw += daySession.toSpan(day)
        val noNight = special != null && (!special.closed || noNightAfter.any { special.name.startsWith(it) })
        if (!noNight) {
            val beforeGoodFriday = day == Dates.easter(day.year).minusDays(3)
            raw += (if (beforeGoodFriday) nightToMidnight else night).toSpan(day)
        }
        return finish(day, raw, special?.closeAt)
    }
}

/** An index CFD: its cash market and the futures market its price follows outside cash hours. */
class IndexDef(
    val key: String,
    val name: String,
    val cash: Venue,
    val futures: Venue,
    /** Shown in the details: anything about the hours worth knowing. */
    val note: String? = null,
)

object Markets {

    private val nyseCash get() = listOf(SegSpec(t(9, 30), t(16)))
    private val cmeGlobex get() = listOf(SegSpec(-1, t(18), 0, t(17)))
    private val europeCash get() = listOf(SegSpec(t(9), t(17, 30)))

    /** Eurex opens 00:10 GMT all year: 01:10 Frankfurt in winter, 02:10 in summer. Closes 22:00. */
    private val eurexHours = listOf(
        SegSpec(0, { d -> ZonedDateTime.of(d, t(0, 10), ZoneOffset.UTC).withZoneSameInstant(Zones.BERLIN).toLocalTime() }, 0, { _: LocalDate -> t(22) })
    )

    private fun cme(product: String) = Venue("CME Globex ($product)", Zones.NEW_YORK, cmeGlobex, ExchangeHolidays.cme)

    /** The 12 indices of IndexMomentumMatrix, in its order. */
    val indices: List<IndexDef> = listOf(
        IndexDef("US500", "S&P 500",
            Venue("NYSE", Zones.NEW_YORK, nyseCash, ExchangeHolidays.nyse), cme("E-mini S&P 500")),
        IndexDef("NAS100", "Nasdaq 100",
            Venue("Nasdaq", Zones.NEW_YORK, nyseCash, ExchangeHolidays.nyse), cme("E-mini Nasdaq 100")),
        IndexDef("US30", "Dow Jones 30",
            Venue("NYSE", Zones.NEW_YORK, nyseCash, ExchangeHolidays.nyse), cme("E-mini Dow")),
        IndexDef("US2000", "Russell 2000",
            Venue("NYSE", Zones.NEW_YORK, nyseCash, ExchangeHolidays.nyse), cme("E-mini Russell 2000")),
        IndexDef("GER40", "DAX 40",
            Venue("Xetra", Zones.BERLIN, europeCash, ExchangeHolidays.eurex),
            Venue("Eurex (DAX futures)", Zones.BERLIN, eurexHours, ExchangeHolidays.eurex)),
        IndexDef("UK100", "FTSE 100",
            Venue("London Stock Exchange", Zones.LONDON, listOf(SegSpec(t(8), t(16, 30))), ExchangeHolidays.lse),
            Venue("ICE (FTSE 100 futures)", Zones.LONDON, listOf(SegSpec(t(1), t(21))), ExchangeHolidays.iceFtse)),
        IndexDef("EU50", "Euro Stoxx 50",
            Venue("Euro area exchanges", Zones.BERLIN, europeCash, ExchangeHolidays.eurex),
            Venue("Eurex (Euro Stoxx 50 futures)", Zones.BERLIN, eurexHours, ExchangeHolidays.eurex)),
        IndexDef("FRA40", "CAC 40",
            Venue("Euronext Paris", Zones.PARIS, europeCash, ExchangeHolidays.euronext),
            Venue("Euronext (CAC 40 futures)", Zones.PARIS, listOf(SegSpec(t(8), t(22))), ExchangeHolidays.euronext)),
        IndexDef("E35", "IBEX 35",
            Venue("BME Madrid", Zones.MADRID, europeCash, ExchangeHolidays.bme),
            Venue("MEFF (IBEX 35 futures)", Zones.MADRID, listOf(SegSpec(t(8), t(20))), ExchangeHolidays.bme),
            note = "MEFF trades IBEX futures until 22:00, but Fusion's E35 stops at 20:00 Madrid, so the app uses 20:00."),
        IndexDef("JP225", "Nikkei 225",
            Venue("Tokyo Stock Exchange", Zones.TOKYO, listOf(SegSpec(t(9), t(11, 30)), SegSpec(t(12, 30), t(15, 30))), ExchangeHolidays.tse),
            cme("Nikkei 225 futures"),
            note = "Fusion's JP225 follows the CME Nikkei future, so it trades nearly 24 hours and on Japanese holidays, but follows U.S. holidays."),
        IndexDef("HK50", "Hang Seng",
            Venue("Hong Kong Exchange", Zones.HONG_KONG, listOf(SegSpec(t(9, 30), t(12)), SegSpec(t(13), t(16))), ExchangeHolidays.hkex),
            Venue("HKFE (Hang Seng futures)", Zones.HONG_KONG,
                listOf(SegSpec(t(9, 15), t(12)), SegSpec(t(13), t(16, 30)), SegSpec(t(17, 15), t(3))), ExchangeHolidays.hkex),
            note = "Lunch break 12:00–13:00 Hong Kong. Typhoon or rainstorm closures can't be known in advance."),
        IndexDef("AUS200", "ASX 200",
            Venue("ASX", Zones.SYDNEY, listOf(SegSpec(t(10), t(16))), ExchangeHolidays.asx),
            Asx24Venue()),
    )

    fun index(key: String): IndexDef? = indices.firstOrNull { it.key == key }
}

/** The forex trading sessions, in each centre's local time. The hours can be changed in Settings. */
enum class FxSession(
    val label: String,
    val zone: ZoneId,
    val defaultOpen: Int,
    val defaultClose: Int,
    val currency: Currency,
    val colorHex: Long,
) {
    SYDNEY("Sydney", Zones.SYDNEY, 7 * 60, 16 * 60, Currency.AUD, 0xFF26A69A),
    TOKYO("Tokyo (Asian)", Zones.TOKYO, 9 * 60, 18 * 60, Currency.JPY, 0xFFEC407A),
    FRANKFURT("Frankfurt", Zones.BERLIN, 8 * 60, 17 * 60, Currency.EUR, 0xFFFFA726),
    LONDON("London", Zones.LONDON, 8 * 60, 17 * 60, Currency.GBP, 0xFF42A5F5),
    NEW_YORK("New York", Zones.NEW_YORK, 8 * 60, 17 * 60, Currency.USD, 0xFFAB47BC);

    /** Opening and closing minute after midnight, local time. A close at or before the open is the next day. */
    fun venue(openMinute: Int, closeMinute: Int): Venue =
        Venue(label, zone, listOf(SegSpec(minuteTime(openMinute), minuteTime(closeMinute))), ExchangeHolidays.none)

    fun zoneLabel(): String = zone.id.substringAfter('/').replace('_', ' ')

    private fun minuteTime(minute: Int): LocalTime = LocalTime.of((minute / 60) % 24, minute % 60)
}
