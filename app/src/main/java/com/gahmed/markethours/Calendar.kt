package com.gahmed.markethours

import org.json.JSONArray
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZonedDateTime

enum class Impact(val label: String, val dot: String) {
    HIGH("High", "🔴"),
    MEDIUM("Medium", "🟠"),
    LOW("Low", "🟡"),
    HOLIDAY("Holiday", "🏖"),
    NONE("Other", "⚪");

    companion object {
        fun fromFf(text: String): Impact = when (text.trim().lowercase()) {
            "high" -> HIGH
            "medium" -> MEDIUM
            "low" -> LOW
            "holiday" -> HOLIDAY
            else -> NONE
        }
    }
}

/** CENTRAL_BANK: typed into the app (BuiltInReleases); MT5: SesCompanion's upload of MT5's calendar. */
enum class Source { FOREX_FACTORY, CENTRAL_BANK, HOLIDAY_RULES, MT5 }

/** One calendar entry. [time] is null for all-day items (bank holidays); [date] is in the currency's home country. */
data class EconEvent(
    val title: String,
    val currency: String,
    val time: Instant?,
    val date: LocalDate,
    val impact: Impact,
    val forecast: String = "",
    val previous: String = "",
    val source: Source,
    /** The released figure (MT5 only; ForexFactory's free feed has none). */
    val actual: String = "",
    /** The previous figure as revised with this release (MT5 only). */
    val revised: String = "",
) {
    /** Stable across refreshes, for remembering a per-event bell. */
    val key: String get() = "$currency|$title|$date"

    /** One of the app's own currencies (the G10, SGD, MXN, ZAR), rather than CNY or a global item. */
    val isTracked: Boolean get() = Currency.of(currency) != null
}

object CurrencyZones {
    fun of(code: String): ZoneId = Currency.of(code)?.zone ?: when (code) {
        "CNY" -> ZoneId.of("Asia/Shanghai")
        else -> Zones.NEW_YORK
    }
}

/** Parses ForexFactory's weekly export (https://nfs.faireconomy.media/ff_calendar_thisweek.json). */
object ForexFactory {

    const val URL = "https://nfs.faireconomy.media/ff_calendar_thisweek.json"

    fun parse(json: String): List<EconEvent> {
        val array = JSONArray(json.trim())
        val out = ArrayList<EconEvent>(array.length())
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val title = o.optString("title").trim()
            val currency = o.optString("country").trim()
            val whenText = o.optString("date").trim()
            if (title.isEmpty() || currency.isEmpty() || whenText.isEmpty()) continue
            val moment = try {
                OffsetDateTime.parse(whenText).toInstant()
            } catch (e: Exception) {
                continue
            }
            val impact = Impact.fromFf(o.optString("impact"))
            val date = moment.atZone(CurrencyZones.of(currency)).toLocalDate()
            out += EconEvent(
                title = title,
                currency = currency,
                time = if (impact == Impact.HOLIDAY) null else moment,
                date = date,
                impact = impact,
                forecast = o.optString("forecast").trim(),
                previous = o.optString("previous").trim(),
                source = Source.FOREX_FACTORY,
            )
        }
        return out
    }
}

/**
 * Releases for the currencies ForexFactory doesn't carry, typed in from each official calendar:
 * norges-bank.no, riksbank.se, banxico.org.mx and INEGI's calendar (inegi.org.mx), resbank.co.za
 * and statssa.gov.za, mas.gov.sg. Add new dates as each publishes its next schedule.
 */
object BuiltInReleases {

    private class Series(
        val currency: Currency,
        val title: String,
        val zone: ZoneId,
        val time: LocalTime,
        val impact: Impact,
        val dates: List<String>,
        /** Extra words for particular dates, e.g. " + Monetary Policy Report". */
        val extra: Map<String, String> = emptyMap(),
    )

    private fun at(hour: Int, minute: Int = 0): LocalTime = LocalTime.of(hour, minute)

    private val series = listOf(
        Series(
            Currency.NOK, "Norges Bank Policy Rate Decision", Zones.OSLO, at(10), Impact.HIGH,
            listOf(
                "2026-11-05", "2026-12-17", "2027-01-21", "2027-03-18", "2027-05-05",
                "2027-06-17", "2027-08-19", "2027-09-23", "2027-11-04", "2027-12-16",
            ),
            listOf("2026-12-17", "2027-03-18", "2027-06-17", "2027-09-23", "2027-12-16").associateWith { " + Monetary Policy Report" },
        ),
        Series(
            Currency.SEK, "Riksbank Policy Rate Decision", Zones.STOCKHOLM, at(9, 30), Impact.HIGH,
            listOf("2026-11-04", "2026-12-16", "2027-02-03", "2027-03-24", "2027-05-05", "2027-06-22"),
            listOf("2026-12-16", "2027-03-24", "2027-06-22").associateWith { " + Monetary Policy Report" },
        ),
        // Mexico: Banxico at 13:00, INEGI at 06:00 Mexico City (no daylight saving since 2022).
        // Banxico's 2027 decision dates aren't published yet.
        Series(Currency.MXN, "Banxico Interest Rate Decision", Zones.MEXICO_CITY, at(13), Impact.HIGH, listOf("2026-12-17")),
        Series(
            Currency.MXN, "CPI (monthly)", Zones.MEXICO_CITY, at(6), Impact.HIGH,
            listOf("2026-12-09", "2027-01-07", "2027-02-09", "2027-03-09", "2027-04-08", "2027-05-07", "2027-06-09"),
        ),
        Series(
            Currency.MXN, "CPI (first half of month)", Zones.MEXICO_CITY, at(6), Impact.MEDIUM,
            listOf("2026-11-24", "2026-12-23", "2027-01-22", "2027-02-24", "2027-03-23", "2027-04-22", "2027-05-24", "2027-06-24"),
        ),
        Series(Currency.MXN, "GDP Flash Estimate (quarterly)", Zones.MEXICO_CITY, at(6), Impact.MEDIUM, listOf("2027-01-29", "2027-04-30")),
        Series(Currency.MXN, "GDP (quarterly)", Zones.MEXICO_CITY, at(6), Impact.LOW, listOf("2026-11-23", "2027-02-24", "2027-05-24")),
        Series(
            Currency.MXN, "Economic Activity (IGAE)", Zones.MEXICO_CITY, at(6), Impact.LOW,
            listOf("2026-11-23", "2026-12-23", "2027-01-25", "2027-02-24", "2027-03-24", "2027-04-23", "2027-05-24", "2027-06-24"),
        ),
        Series(
            Currency.MXN, "Unemployment Rate", Zones.MEXICO_CITY, at(6), Impact.LOW,
            listOf("2026-11-26", "2026-12-24", "2027-01-21", "2027-03-04", "2027-04-06", "2027-04-29", "2027-06-03"),
        ),
        Series(
            Currency.MXN, "Trade Balance", Zones.MEXICO_CITY, at(6), Impact.LOW,
            listOf("2026-11-27", "2026-12-23", "2027-01-26", "2027-02-26", "2027-03-24", "2027-04-27", "2027-05-25", "2027-06-25"),
        ),
        // South Africa: the SARB statement at 15:00, Stats SA's CPI at 10:00 Johannesburg.
        Series(
            Currency.ZAR, "SARB Interest Rate Decision", Zones.JOHANNESBURG, at(15), Impact.HIGH,
            listOf("2026-11-19", "2027-01-28", "2027-03-18", "2027-05-27", "2027-07-22", "2027-09-29", "2027-11-25"),
        ),
        Series(
            Currency.ZAR, "CPI", Zones.JOHANNESBURG, at(10), Impact.HIGH,
            listOf("2026-11-18", "2026-12-15", "2027-01-20", "2027-02-17", "2027-03-24"),
        ),
        // Singapore: the MAS statement at 08:00, CPI (MAS and MTI) at 13:00 Singapore.
        Series(
            Currency.SGD, "MAS Monetary Policy Statement", Zones.SINGAPORE, at(8), Impact.HIGH, listOf("2027-01-29"),
            mapOf("2027-01-29" to " (due by this date)"),
        ),
        Series(Currency.SGD, "CPI", Zones.SINGAPORE, at(13), Impact.MEDIUM, listOf("2026-11-23", "2026-12-23", "2027-01-25", "2027-02-23")),
    )

    /** The last built-in date per currency, so the app can say how far ahead each is known. */
    val knownUntil: Map<Currency, LocalDate> =
        series.groupBy { it.currency }.mapValues { (_, list) -> list.flatMap { it.dates }.maxOf { LocalDate.parse(it) } }

    /** "NOK to Dec 2027, SEK to Jun 2027, …" */
    fun coverage(): String = knownUntil.entries.joinToString(", ") { (c, d) ->
        "${c.name} to ${d.month.name.take(3).lowercase().replaceFirstChar { it.uppercase() }} ${d.year}"
    }

    fun events(): List<EconEvent> = series.flatMap { s ->
        s.dates.map { text ->
            val date = LocalDate.parse(text)
            EconEvent(
                title = s.title + s.extra[text].orEmpty(),
                currency = s.currency.name,
                time = ZonedDateTime.of(date, s.time, s.zone).toInstant(),
                date = date,
                impact = s.impact,
                source = Source.CENTRAL_BANK,
            )
        }
    }
}

/**
 * Everything the calendar shows: ForexFactory's week, the built-in releases for NOK, SEK, SGD,
 * MXN and ZAR, and every bank holiday worked out by the app. A holiday the app knows replaces
 * ForexFactory's plain "Bank Holiday" line for the same currency and day.
 */
object CalendarMerge {

    /**
     * [mt5]: SesCompanion's upload. Inside the span it covers, its events replace the built-in
     * releases for [Mt5Feed.CURRENCIES] (unless ForexFactory carries that currency).
     */
    fun merge(ff: List<EconEvent>, from: LocalDate, to: LocalDate, mt5: Mt5Week? = null): List<EconEvent> {
        val holidays = Currency.entries.flatMap { currency ->
            BankHolidays.between(currency, from, to).map { (date, name) ->
                EconEvent(name, currency.name, null, date, Impact.HOLIDAY, source = Source.HOLIDAY_RULES)
            }
        }
        val known = holidays.map { it.currency to it.date }.toSet()
        val ffCurrencies = ff.map { it.currency }.toSet()
        val fromFf = ff.filter { it.impact != Impact.HOLIDAY || (it.currency to it.date) !in known }
        // MT5 rates some key releases low (South Africa's CPI, for one). Where a typed-in release
        // falls at the same moment, the more important of the two ratings counts.
        val builtInImpact = BuiltInReleases.events().filter { it.time != null }
            .groupBy({ it.currency to it.time }, { it.impact })
            .mapValues { (_, impacts) -> impacts.minBy { it.ordinal } }
        val fromMt5 = mt5?.events.orEmpty()
            .filter { it.currency in Mt5Feed.CURRENCIES && it.currency !in ffCurrencies }
            .map { e ->
                val typed = builtInImpact[e.currency to e.time]
                if (typed != null && typed.ordinal < e.impact.ordinal) e.copy(impact = typed) else e
            }
        val mt5Currencies = fromMt5.map { it.currency }.toSet()
        val banks = BuiltInReleases.events().filter { b ->
            b.currency !in ffCurrencies && !(mt5 != null && b.currency in mt5Currencies && mt5.covers(b))
        }
        return (fromFf + fromMt5 + banks + holidays)
            .filter { it.date >= from.minusDays(1) && it.date <= to.plusDays(1) }
            .sortedWith(compareBy<EconEvent>({ sortTime(it) }, { it.impact.ordinal }))
    }

    /** All-day items sort at the start of their day. */
    fun sortTime(event: EconEvent): Instant =
        event.time ?: event.date.atStartOfDay(CurrencyZones.of(event.currency)).toInstant()

    /** The last day ForexFactory's current week covers (its week runs Sunday to Saturday, New York time). */
    fun ffCoversUntil(ff: List<EconEvent>): LocalDate? =
        ff.mapNotNull { it.time }.maxOrNull()?.atZone(Zones.NEW_YORK)?.toLocalDate()?.let { last ->
            last.with(java.time.temporal.TemporalAdjusters.nextOrSame(java.time.DayOfWeek.SATURDAY))
        }
}

/** "Which index markets are shut or close early on this day" lines, for the calendar and the morning summary. */
object MarketNotes {

    data class Note(val index: IndexDef, val text: String)

    fun forDay(day: LocalDate, describeTime: (Instant) -> String): List<Note> =
        Markets.indices.mapNotNull { index ->
            val cash = index.cash.special(day)
            val fut = index.futures.special(day)
            if (Dates.isWeekend(day) || (cash == null && fut == null)) return@mapNotNull null
            val parts = mutableListOf<String>()
            when {
                cash != null && fut != null && cash.closed && fut.closed -> parts += "cash and futures shut"
                else -> {
                    if (cash != null) parts += if (cash.closed) "cash shut" else
                        "cash closes early at ${describeTime(closeInstant(index.cash, day, cash))}"
                    if (fut != null) parts += if (fut.closed) "futures shut" else
                        "futures close early at ${describeTime(closeInstant(index.futures, day, fut))}"
                    if (fut == null && cash?.closed == true) parts += "futures trade"
                }
            }
            val name = (cash ?: fut)!!.name
            Note(index, "${index.key}: ${parts.joinToString(", ")} – $name")
        }

    private fun closeInstant(venue: Venue, day: LocalDate, special: Special): Instant =
        ZonedDateTime.of(day, special.closeAt ?: LocalTime.MIDNIGHT, venue.zone).toInstant()
}
