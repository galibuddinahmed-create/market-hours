package com.gahmed.markethours

import android.content.Context
import android.text.format.DateFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The MT5 broker clock: New York time + 7 hours (GMT+3 in U.S. summer, GMT+2 in winter), as Fusion uses. */
object BrokerClock {
    fun offset(at: Instant): ZoneOffset =
        ZoneOffset.ofTotalSeconds(Zones.NEW_YORK.rules.getOffset(at).totalSeconds + 7 * 3600)

    fun at(at: Instant): OffsetDateTime = at.atOffset(offset(at))

    fun label(at: Instant): String = "GMT+${offset(at).totalSeconds / 3600}"
}

/** Formats times on the clock the user chose: the phone's own, or the broker's. */
class Times(private val context: Context, private val broker: Boolean = Prefs(context).brokerClock) {

    private val use24h: Boolean get() = broker || DateFormat.is24HourFormat(context)
    private val timePattern: String get() = if (use24h) "HH:mm" else "h:mm a"

    fun local(at: Instant): OffsetDateTime =
        if (broker) BrokerClock.at(at) else at.atZone(ZoneId.systemDefault()).toOffsetDateTime()

    fun date(at: Instant): LocalDate = local(at).toLocalDate()

    fun today(now: Instant = Instant.now()): LocalDate = date(now)

    /** Midnight at the start of [day] on the chosen clock. */
    fun startOfDay(day: LocalDate): Instant =
        if (broker) day.atStartOfDay().toInstant(BrokerClock.offset(day.atStartOfDay(Zones.NEW_YORK).toInstant()))
        else day.atStartOfDay(ZoneId.systemDefault()).toInstant()

    /** "13:30", or "Tue 13:30" when not today. */
    fun time(at: Instant, now: Instant = Instant.now()): String {
        val t = local(at)
        val pattern = if (t.toLocalDate() == date(now)) timePattern else "EEE $timePattern"
        return DateTimeFormatter.ofPattern(pattern, Locale.getDefault()).format(t)
    }

    /** Always just the time of day. */
    fun clock(at: Instant): String = DateTimeFormatter.ofPattern(timePattern, Locale.getDefault()).format(local(at))

    /** "Mon 13:30:05" for the ticking header. */
    fun clockWithSeconds(at: Instant): String =
        DateTimeFormatter.ofPattern(if (use24h) "EEE HH:mm:ss" else "EEE h:mm:ss a", Locale.getDefault()).format(local(at))

    /** "Today", "Tomorrow", "Wed 21 Oct". */
    fun dayHeader(day: LocalDate, now: Instant = Instant.now()): String {
        val today = date(now)
        return when (day) {
            today -> "Today · " + DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(day)
            today.plusDays(1) -> "Tomorrow · " + DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(day)
            today.minusDays(1) -> "Yesterday · " + DateTimeFormatter.ofPattern("EEE d MMM", Locale.getDefault()).format(day)
            else -> DateTimeFormatter.ofPattern("EEEE d MMM", Locale.getDefault()).format(day)
        }
    }

    /** "your time" or "broker time" – which clock the times are on. */
    val clockName: String get() = if (broker) "broker time" else "your time"

    /** A time of day given as minutes after midnight, in the phone's 12/24-hour style. */
    fun ofDay(minutes: Int): String =
        DateTimeFormatter.ofPattern(if (DateFormat.is24HourFormat(context)) "HH:mm" else "h:mm a", Locale.getDefault())
            .format(LocalTime.of((minutes / 60) % 24, minutes % 60))

    companion object {
        /** "2h 05m", "45m", "3d 4h", "now". Rounds up to the minute. */
        fun span(millis: Long): String {
            val minutes = (millis.coerceAtLeast(0L) + 59_999L) / 60_000L
            return when {
                minutes <= 0 -> "now"
                minutes < 60 -> "${minutes}m"
                minutes < 24 * 60 -> String.format(Locale.US, "%dh %02dm", minutes / 60, minutes % 60)
                else -> "${minutes / 1440}d ${minutes % 1440 / 60}h"
            }
        }

        /** A local time of day in a market's own zone: "09:30". */
        fun hm(time: LocalTime): String = String.format(Locale.US, "%02d:%02d", time.hour, time.minute)
    }
}
