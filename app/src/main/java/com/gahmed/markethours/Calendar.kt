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

enum class Source { FOREX_FACTORY, CENTRAL_BANK, HOLIDAY_RULES }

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
) {
    /** Stable across refreshes, for remembering a per-event bell. */
    val key: String get() = "$currency|$title|$date"

    val isG10: Boolean get() = Currency.of(currency) != null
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

/** Norway's and Sweden's rate decisions, which ForexFactory doesn't carry (from norges-bank.no and riksbank.se). */
object CentralBanks {

    private class Bank(val currency: Currency, val name: String, val zone: ZoneId, val time: LocalTime, val dates: List<String>, val reportDates: Set<String>)

    private val banks = listOf(
        Bank(
            Currency.NOK, "Norges Bank Policy Rate Decision", Zones.OSLO, LocalTime.of(10, 0),
            listOf(
                "2026-11-05", "2026-12-17", "2027-01-21", "2027-03-18", "2027-05-05",
                "2027-06-17", "2027-08-19", "2027-09-23", "2027-11-04", "2027-12-16",
            ),
            setOf("2026-12-17", "2027-03-18", "2027-06-17", "2027-09-23", "2027-12-16"),
        ),
        Bank(
            Currency.SEK, "Riksbank Policy Rate Decision", Zones.STOCKHOLM, LocalTime.of(9, 30),
            listOf("2026-11-04", "2026-12-16", "2027-02-03", "2027-03-24", "2027-05-05", "2027-06-22"),
            setOf("2026-12-16", "2027-03-24", "2027-06-22"),
        ),
    )

    /** The last date the built-in list covers, so the app can say when it needs updating. */
    val knownUntil: LocalDate = LocalDate.of(2027, 6, 22)

    fun events(): List<EconEvent> = banks.flatMap { bank ->
        bank.dates.map { text ->
            val date = LocalDate.parse(text)
            EconEvent(
                title = bank.name + if (text in bank.reportDates) " + Monetary Policy Report" else "",
                currency = bank.currency.name,
                time = ZonedDateTime.of(date, bank.time, bank.zone).toInstant(),
                date = date,
                impact = Impact.HIGH,
                source = Source.CENTRAL_BANK,
            )
        }
    }
}

/**
 * Everything the calendar shows: ForexFactory's week, the built-in Norges Bank / Riksbank
 * decisions, and every G10 bank holiday worked out by the app. A holiday the app knows replaces
 * ForexFactory's plain "Bank Holiday" line for the same currency and day.
 */
object CalendarMerge {

    fun merge(ff: List<EconEvent>, from: LocalDate, to: LocalDate): List<EconEvent> {
        val holidays = Currency.entries.flatMap { currency ->
            BankHolidays.between(currency, from, to).map { (date, name) ->
                EconEvent(name, currency.name, null, date, Impact.HOLIDAY, source = Source.HOLIDAY_RULES)
            }
        }
        val known = holidays.map { it.currency to it.date }.toSet()
        val ffCurrencies = ff.map { it.currency }.toSet()
        val fromFf = ff.filter { it.impact != Impact.HOLIDAY || (it.currency to it.date) !in known }
        val banks = CentralBanks.events().filter { it.currency !in ffCurrencies }
        return (fromFf + banks + holidays)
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
