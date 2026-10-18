package com.gahmed.markethours

import android.content.Context
import java.time.Instant

/**
 * Once each morning (7:00 by default): today's bank holidays, index market closures and
 * early closes, and the day's high-impact news. Nothing is sent on a day with none of these.
 */
object MorningSummary {

    class Summary(val title: String, val lines: List<String>)

    fun build(context: Context, now: Instant = Instant.now()): Summary? {
        val prefs = Prefs(context)
        val snapshot = Snapshot(context, now)
        val times = snapshot.times
        val today = snapshot.today
        val tomorrow = today.plusDays(1)

        val holidays = snapshot.bankHolidays(today)
        val notes = snapshot.marketNotes(today)
        val news = if (prefs.briefNews) {
            snapshot.calendar.filter { e ->
                val t = e.time
                t != null && e.impact == Impact.HIGH && times.date(t) == today && prefs.currencyPasses(e)
            }
        } else {
            emptyList()
        }
        val tomorrowHolidays = snapshot.bankHolidays(tomorrow)
        val tomorrowNotes = snapshot.marketNotes(tomorrow)

        if (holidays.isEmpty() && notes.isEmpty() && news.isEmpty() && tomorrowHolidays.isEmpty() && tomorrowNotes.isEmpty()) {
            return null
        }

        val lines = mutableListOf<String>()
        holidays.forEach { (c, name) -> lines += "🏖 ${c.name} bank holiday – $name" }
        notes.forEach { lines += "🏛 ${it.text}" }
        if (news.isNotEmpty()) {
            lines += "High-impact news (${times.clockName}):"
            news.take(10).forEach { lines += "🔴 ${times.clock(it.time!!)} ${it.currency} ${it.title}" }
            if (news.size > 10) lines += "…and ${news.size - 10} more"
        }
        if (tomorrowHolidays.isNotEmpty() || tomorrowNotes.isNotEmpty()) {
            lines += "Tomorrow:"
            tomorrowHolidays.forEach { (c, name) -> lines += "🏖 ${c.name} bank holiday – $name" }
            tomorrowNotes.forEach { lines += "🏛 ${it.text}" }
        }

        val parts = mutableListOf<String>()
        if (holidays.isNotEmpty()) parts += holidays.joinToString(", ") { it.first.name } + " bank holiday" + if (holidays.size > 1) "s" else ""
        if (notes.isNotEmpty()) parts += notes.joinToString(", ") { it.index.key } + " hours changed"
        if (news.isNotEmpty()) parts += "${news.size} high-impact release" + if (news.size > 1) "s" else ""
        val title = if (parts.isEmpty()) "Tomorrow: holidays ahead" else "Today: " + parts.joinToString(" · ")
        return Summary(title, lines)
    }

    fun send(context: Context, quiet: Boolean, test: Boolean = false): Boolean {
        val summary = build(context) ?: return false
        Notifier.postSummary(context, summary.title, summary.lines, quiet, test)
        return true
    }
}
