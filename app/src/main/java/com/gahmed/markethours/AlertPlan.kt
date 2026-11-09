package com.gahmed.markethours

import java.time.Duration
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** What the alert planner needs to know from the settings (Prefs in the app, a fake in tests). */
interface AlertConfig {
    val marketLead: Int
    val newsLead: Int
    val briefEnabled: Boolean
    val briefMinute: Int
    /** Off: the Indices section is switched off and index alerts are paused. */
    val indicesEnabled: Boolean
    fun shownSessions(): List<FxSession>
    fun sessionVenue(session: FxSession): Venue
    fun sessionAlert(session: FxSession, opening: Boolean): AlertMode
    fun indexAlert(key: String, alert: IndexAlert): AlertMode
    fun eventAlert(event: EconEvent): AlertMode
    fun currencyPasses(event: EconEvent): Boolean
}

enum class AlertKind { SESSION, INDEX, NEWS, BRIEF }

/**
 * One alert: "[subject] [what]" at [eventAt], sent at [fireAt] (the lead time before).
 * [whatPlural] is used when several subjects share the moment ("US500, NAS100 cash open").
 */
data class AlertItem(
    val key: String,
    val kind: AlertKind,
    val fireAt: Instant,
    val eventAt: Instant,
    val subject: String,
    val what: String,
    val whatPlural: String,
    val mode: AlertMode,
    val detail: String = "",
)

/** Alerts that share a moment and a kind go out as one notification. */
class AlertGroup(val kind: AlertKind, val eventAt: Instant, val items: List<AlertItem>) {

    val mode: AlertMode get() = items.maxOf { it.mode }

    val key: String get() = "${kind.name}|${eventAt.epochSecond}"

    /** "London session opens in 5 min", "US500, NAS100 cash open now", "USD CPI m/m in 10 min". */
    fun title(now: Instant): String {
        val phrase = if (kind == AlertKind.NEWS) {
            items.joinToString(", ") { "${it.subject} ${it.what}" }
        } else {
            items.groupBy { it.what }.values.joinToString(" · ") { same ->
                val subjects = same.map { it.subject }.distinct()
                subjects.joinToString(", ") + " " + if (subjects.size == 1) same.first().what else same.first().whatPlural
            }
        }
        val seconds = Duration.between(now, eventAt).seconds
        val minutes = (seconds + 59) / 60
        return when {
            seconds < 30 -> "$phrase now"
            minutes >= 120 -> "$phrase in ${minutes / 60}h ${minutes % 60}m"
            else -> "$phrase in $minutes min"
        }
    }
}

object AlertPlan {

    /** An alarm can go off a moment early; anything due this soon is sent straight away. */
    private const val EARLY_SLACK_S = 2L
    /** How late an alert may still go out (the phone may have been asleep). */
    private val LATE_OK: Duration = Duration.ofMinutes(1)
    /** The morning summary is still worth sending a few hours late. */
    private val BRIEF_LATE_OK: Duration = Duration.ofHours(3)
    private val HORIZON: Duration = Duration.ofHours(48)

    /** Every alert from shortly before [now] to two days ahead. [events] is the merged calendar. */
    fun items(config: AlertConfig, events: List<EconEvent>, now: Instant, phoneZone: ZoneId): List<AlertItem> {
        val from = now.minus(Duration.ofMinutes(2))
        val until = now.plus(HORIZON)
        val marketLead = Duration.ofMinutes(config.marketLead.toLong())
        val newsLead = Duration.ofMinutes(config.newsLead.toLong())
        val out = mutableListOf<AlertItem>()

        for (session in config.shownSessions()) {
            val openMode = config.sessionAlert(session, true)
            val closeMode = config.sessionAlert(session, false)
            if (openMode == AlertMode.OFF && closeMode == AlertMode.OFF) continue
            for (b in config.sessionVenue(session).boundaries(from, until)) {
                val mode = if (b.opening) openMode else closeMode
                if (mode == AlertMode.OFF) continue
                val word = if (b.opening) "open" else "close"
                out += AlertItem(
                    key = "sess|${session.name}|$word|${b.at.epochSecond}",
                    kind = AlertKind.SESSION,
                    fireAt = b.at.minus(marketLead),
                    eventAt = b.at,
                    subject = session.label,
                    what = "session ${word}s",
                    whatPlural = "sessions $word",
                    mode = mode,
                )
            }
        }

        for (index in if (config.indicesEnabled) Markets.indices else emptyList()) {
            for (alert in IndexAlert.entries) {
                val mode = config.indexAlert(index.key, alert)
                if (mode == AlertMode.OFF) continue
                val venue = if (alert.cash) index.cash else index.futures
                for (b in venue.boundaries(from, until)) {
                    if (b.opening != alert.opening) continue
                    val what = when (alert) {
                        IndexAlert.CASH_OPEN -> "cash opens" to "cash open"
                        IndexAlert.CASH_CLOSE -> "cash closes" to "cash close"
                        IndexAlert.FUTURES_OPEN -> "futures open" to "futures open"
                        IndexAlert.FUTURES_CLOSE -> "futures close" to "futures close"
                    }
                    val early = venue.special(b.day)?.takeIf { !it.closed && !b.opening }
                    out += AlertItem(
                        key = "idx|${index.key}|${alert.name}|${b.at.epochSecond}",
                        kind = AlertKind.INDEX,
                        fireAt = b.at.minus(marketLead),
                        eventAt = b.at,
                        subject = index.key,
                        what = what.first,
                        whatPlural = what.second,
                        mode = mode,
                        detail = early?.let { "Early close: ${it.name}" }.orEmpty(),
                    )
                }
            }
        }

        for (event in events) {
            val time = event.time ?: continue
            if (time.isBefore(from) || time.isAfter(until)) continue
            if (!config.currencyPasses(event)) continue
            val mode = config.eventAlert(event)
            if (mode == AlertMode.OFF) continue
            out += AlertItem(
                key = "news|${event.key}|${time.epochSecond}",
                kind = AlertKind.NEWS,
                fireAt = time.minus(newsLead),
                eventAt = time,
                subject = event.currency,
                what = event.title,
                whatPlural = event.title,
                mode = mode,
                detail = newsDetail(event),
            )
        }

        if (config.briefEnabled) {
            val today = now.atZone(phoneZone).toLocalDate()
            for (day in listOf(today, today.plusDays(1))) {
                val at = ZonedDateTime.of(day, LocalTime.of(config.briefMinute / 60, config.briefMinute % 60), phoneZone).toInstant()
                if (at.isBefore(now.minus(BRIEF_LATE_OK))) continue
                out += AlertItem("brief|$day", AlertKind.BRIEF, at, at, "Morning summary", "", "", AlertMode.NOTIFY)
            }
        }
        return out.sortedBy { it.fireAt }
    }

    fun newsDetail(event: EconEvent): String = buildList {
        add("${event.impact.label} impact")
        if (event.forecast.isNotEmpty()) add("Forecast ${event.forecast}")
        if (event.previous.isNotEmpty()) add("Previous ${event.previous}")
    }.joinToString(" · ")

    /** Alerts to send at [now]: their time has come, they're still relevant, and they haven't been sent. */
    fun due(items: List<AlertItem>, fired: Set<String>, now: Instant): List<AlertItem> {
        val soon = now.plusSeconds(EARLY_SLACK_S)
        return items.filter { item ->
            val lateOk = if (item.kind == AlertKind.BRIEF) BRIEF_LATE_OK else LATE_OK
            !item.fireAt.isAfter(soon) && !item.eventAt.isBefore(now.minus(lateOk)) && item.key !in fired
        }
    }

    /** When the next alert should go off, or null if there is none in the next two days. */
    fun next(items: List<AlertItem>, fired: Set<String>, now: Instant): Instant? {
        val soon = now.plusSeconds(EARLY_SLACK_S)
        return items.filter { it.key !in fired && it.fireAt.isAfter(soon) }.minOfOrNull { it.fireAt }
    }

    /**
     * When the alert alarm should go off. With [holdingDue] (alerts that are due weren't sent
     * because this wasn't the alert alarm or the app on screen), straight away: a second from now.
     */
    fun wakeAt(items: List<AlertItem>, fired: Set<String>, now: Instant, holdingDue: Boolean): Instant? =
        if (holdingDue && due(items, fired, now).isNotEmpty()) now.plusSeconds(1) else next(items, fired, now)

    fun group(items: List<AlertItem>): List<AlertGroup> =
        items.filter { it.kind != AlertKind.BRIEF }
            .groupBy { it.kind to it.eventAt }
            .map { (k, list) -> AlertGroup(k.first, k.second, list) }
            .sortedBy { it.eventAt }

    /**
     * Whether [time] falls within quiet hours from [startMinute] up to [endMinute] (minutes after
     * midnight). The window may run past midnight, e.g. 22:00 to 07:00.
     */
    fun inQuietHours(startMinute: Int, endMinute: Int, time: LocalTime): Boolean {
        if (startMinute == endMinute) return false
        val minute = time.hour * 60 + time.minute
        return if (startMinute < endMinute) {
            minute in startMinute until endMinute
        } else {
            minute >= startMinute || minute < endMinute
        }
    }
}
