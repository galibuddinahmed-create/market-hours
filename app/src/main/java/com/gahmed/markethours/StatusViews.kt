package com.gahmed.markethours

import android.app.Notification
import android.app.NotificationManager
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.graphics.Typeface
import android.view.View
import android.widget.RemoteViews
import java.time.ZoneId

/** Words for a venue's state: "open · closes 17:00 (in 2h 05m)". */
object StateText {

    fun describe(state: VenueState, times: Times, snapshotNow: java.time.Instant): String {
        val next = state.next
        return when {
            state.open && next != null && state.nextIsBreak ->
                "open · break at ${times.time(next, snapshotNow)} (in ${Times.span(next.toEpochMilli() - snapshotNow.toEpochMilli())})"
            state.open && next != null ->
                "open · closes ${times.time(next, snapshotNow)} (in ${Times.span(next.toEpochMilli() - snapshotNow.toEpochMilli())})"
            state.open -> "open"
            next == null -> "shut"
            state.onBreak ->
                "on a break · reopens ${times.time(next, snapshotNow)} (in ${Times.span(next.toEpochMilli() - snapshotNow.toEpochMilli())})"
            else -> "shut · opens ${times.time(next, snapshotNow)} (in ${Times.span(next.toEpochMilli() - snapshotNow.toEpochMilli())})"
        }
    }

    fun dot(state: VenueState): String = when {
        state.open -> "●"
        state.onBreak -> "◐"
        else -> "○"
    }

    const val GREEN = 0xFF10B981.toInt()
    const val AMBER = 0xFFF59E0B.toInt()
    const val GREY = 0xFF64748B.toInt()
    const val RED = 0xFFEF4444.toInt()

    fun color(state: VenueState): Int = when {
        state.open -> GREEN
        state.onBreak -> AMBER
        else -> GREY
    }

    fun impactColor(impact: Impact): Int = when (impact) {
        Impact.HIGH -> RED
        Impact.MEDIUM -> AMBER
        Impact.LOW -> 0xFFEAB308.toInt()
        Impact.HOLIDAY -> 0xFFA855F7.toInt()
        Impact.NONE -> GREY
    }
}

/**
 * The permanent notification: which sessions are open, which index cash markets and futures
 * trade, today's holidays and the next releases. It isn't tied to a running service, so on
 * Android 14+ it can be swiped away; it comes back at the next change while switched on.
 */
object StatusNotifier {

    fun isShowing(context: Context): Boolean {
        if (!Prefs(context).ongoingEnabled) return false
        val nm = Notifier.manager(context)
        if (!nm.areNotificationsEnabled()) return false
        val channel = nm.getNotificationChannel(Notifier.CHANNEL_STATUS)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    fun update(context: Context, s: Snapshot) {
        val nm = Notifier.manager(context)
        if (!isShowing(context)) {
            nm.cancel(Notifier.ID_STATUS)
            return
        }
        val times = s.times
        val open = s.openSessions.map { it.session.label }
        val title = if (open.isEmpty()) "No forex session open" else open.joinToString(" · ") + " open"
        val cashOpen = s.indices.filter { it.cash.open }.map { it.index.key }
        val futuresShut = s.indices.filter { !it.futures.open }.map { it.index.key }
        val next = s.upcomingNews.firstOrNull()
        val nextText = next?.let { "${times.time(it.time!!, s.now)} ${it.currency} ${it.title}" }

        val indicesOn = s.indices.isNotEmpty()
        val collapsed = buildString {
            if (indicesOn) append("Cash open: ").append(cashOpen.joinToString(" ").ifEmpty { "none" })
            if (nextText != null) append(if (indicesOn) " · Next: " else "Next: ").append(nextText)
            if (isEmpty()) append("No news ahead in the calendar")
        }
        val lines = mutableListOf<String>()
        s.sessions.forEach { lines += "${StateText.dot(it.state)} ${it.session.label} – ${StateText.describe(it.state, times, s.now)}" }
        if (indicesOn) {
            lines += "Cash open: " + cashOpen.joinToString(", ").ifEmpty { "none" }
            lines += if (futuresShut.isEmpty()) "Futures: all ${s.indices.size} trading" else "Futures shut: " + futuresShut.joinToString(", ")
        }
        val holidays = s.bankHolidays(s.today)
        if (holidays.isNotEmpty()) lines += "🏖 Bank holiday: " + holidays.joinToString(", ") { "${it.first.name} (${it.second})" }
        s.upcomingNews.take(3).forEach { e -> lines += "${e.impact.dot} ${times.time(e.time!!, s.now)} ${e.currency} ${e.title}" }

        val notification = Notification.Builder(context, Notifier.CHANNEL_STATUS)
            .setSmallIcon(R.drawable.ic_stat_market)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(collapsed)
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setCategory(Notification.CATEGORY_STATUS)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(Notifier.openAppIntent(context))
            .build()
        nm.notify(Notifier.ID_STATUS, notification)
    }
}

/** Home-screen widget: open sessions, a dot pair per index (cash, futures) and the next releases. */
class MarketWidget : AppWidgetProvider() {

    override fun onUpdate(context: Context, appWidgetManager: AppWidgetManager, appWidgetIds: IntArray) =
        Scheduler.update(context)

    override fun onAppWidgetOptionsChanged(context: Context, appWidgetManager: AppWidgetManager, appWidgetId: Int, newOptions: Bundle?) =
        Scheduler.update(context)

    /** The last widget was removed: stop the refresh alarm if nothing else needs it. */
    override fun onDisabled(context: Context) = Scheduler.update(context)

    companion object {

        fun component(context: Context) = ComponentName(context, MarketWidget::class.java)

        fun isOnHomeScreen(context: Context): Boolean =
            AppWidgetManager.getInstance(context).getAppWidgetIds(component(context)).isNotEmpty()

        fun refreshAll(context: Context, s: Snapshot) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(component(context))
            if (ids.isEmpty()) return
            manager.updateAppWidget(ids, build(context, s))
        }

        private fun SpannableStringBuilder.add(text: String, color: Int? = null, bold: Boolean = false): SpannableStringBuilder {
            val start = length
            append(text)
            if (color != null) setSpan(ForegroundColorSpan(color), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            if (bold) setSpan(StyleSpan(Typeface.BOLD), start, length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            return this
        }

        private fun build(context: Context, s: Snapshot): RemoteViews {
            val prefs = Prefs(context)
            val views = RemoteViews(context.packageName, R.layout.widget_market)
            val zone = if (prefs.brokerClock) "GMT+%02d:00".format(BrokerClock.offset(s.now).totalSeconds / 3600) else ZoneId.systemDefault().id
            views.setString(R.id.clock, "setTimeZone", zone)

            val widgetWhite = 0xFFF8FAFC.toInt()
            val widgetDim = 0xFF94A3B8.toInt()
            val widgetHoliday = 0xFFC084FC.toInt()

            val sessions = SpannableStringBuilder()
            s.sessions.forEachIndexed { i, row ->
                if (i > 0) sessions.add("  ")
                sessions.add(StateText.dot(row.state) + " ", StateText.color(row.state))
                sessions.add(row.session.label.substringBefore(" ("), if (row.state.open) widgetWhite else widgetDim, bold = row.state.open)
            }
            views.setTextViewText(R.id.sessions, sessions)

            val indicesOn = s.indices.isNotEmpty()
            views.setViewVisibility(R.id.indexDivider, if (indicesOn) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.indexColumns, if (indicesOn) View.VISIBLE else View.GONE)
            views.setViewVisibility(R.id.indexLegend, if (indicesOn) View.VISIBLE else View.GONE)
            val half = (s.indices.size + 1) / 2
            listOf(R.id.colLeft to s.indices.take(half), R.id.colRight to s.indices.drop(half)).forEach { (id, rows) ->
                val text = SpannableStringBuilder()
                rows.forEachIndexed { i, row ->
                    if (i > 0) text.add("\n")
                    text.add(row.index.key.padEnd(7), widgetWhite)
                    text.add(StateText.dot(row.cash), StateText.color(row.cash))
                    text.add(" ")
                    text.add(StateText.dot(row.futures), StateText.color(row.futures))
                }
                views.setTextViewText(id, text)
            }

            val news = SpannableStringBuilder()
            val holidays = s.bankHolidays(s.today)
            if (holidays.isNotEmpty()) news.add("🏖 " + holidays.joinToString(", ") { it.first.name } + " bank holiday\n", widgetHoliday)
            val upcoming = s.upcomingNews.take(2)
            if (upcoming.isEmpty()) {
                news.add("No high/medium news ahead in the calendar", widgetDim)
            } else {
                upcoming.forEachIndexed { i, e ->
                    if (i > 0) news.add("\n")
                    news.add("● ", StateText.impactColor(e.impact))
                    news.add("${s.times.time(e.time!!, s.now)} ${e.currency} ${e.title}", widgetWhite)
                }
            }
            views.setTextViewText(R.id.news, news)
            views.setOnClickPendingIntent(R.id.widgetRoot, Notifier.openAppIntent(context))
            return views
        }
    }
}
