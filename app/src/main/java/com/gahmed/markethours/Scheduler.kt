package com.gahmed.markethours

import android.app.Activity
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import java.time.Instant
import java.time.ZoneId

/**
 * The one place that keeps everything outside the app screen up to date: sends alerts that are
 * due, redraws the widget and the status notification, and books three alarms:
 * - the alert alarm, an alarm-clock alarm: Android delivers it on time even in deep sleep, and
 *   only from it (or with the app on screen) may the app start ringing;
 * - the refresh alarm at the next open/close or release, which doesn't wake the phone;
 * - the calendar alarm, which downloads ForexFactory's week every few hours.
 */
object Scheduler {

    const val ACTION_ALERT = "com.gahmed.markethours.ALERT"
    const val ACTION_REFRESH = "com.gahmed.markethours.REFRESH"
    const val ACTION_FETCH = "com.gahmed.markethours.FETCH"
    private const val REQUEST_ALERT = 1
    private const val REQUEST_REFRESH = 2
    private const val REQUEST_FETCH = 3

    /**
     * [fromAlertAlarm]: called by the alert alarm itself. Alerts are only sent from there or
     * while the app is on screen ([context] is an Activity): Android 12+ won't let an app start
     * its alarm sound from the widget, the refresh or the calendar download. Those calls leave
     * due alerts to the alert alarm, booked a second later.
     */
    @Synchronized
    fun update(context: Context, fromAlertAlarm: Boolean = false) {
        val now = Instant.now()
        val prefs = Prefs(context)
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val events = CalendarStore.events(context, today.minusDays(1), today.plusDays(3))
        val items = AlertPlan.items(prefs, events, now, zone)
        val canSend = fromAlertAlarm || context is Activity
        if (canSend) sendDue(context, prefs, items, now)
        val snapshot = Snapshot(context, now)
        StatusNotifier.update(context, snapshot)
        MarketWidget.refreshAll(context, snapshot)
        schedule(context, prefs, items, snapshot, holdingDue = !canSend)
    }

    fun exactAlarmsAllowed(context: Context): Boolean =
        Build.VERSION.SDK_INT < 31 || context.systemService<AlarmManager>().canScheduleExactAlarms()

    /**
     * Rings if any alert of a group is set to ⏰, otherwise posts a notification.
     * During quiet hours nothing rings or makes a sound; the alert just appears in the shade.
     */
    private fun sendDue(context: Context, prefs: Prefs, items: List<AlertItem>, now: Instant) {
        val due = AlertPlan.due(items, prefs.firedKeys(), now)
        if (due.isEmpty()) return
        prefs.markFired(due.map { it.key }, now)
        val quiet = prefs.isQuietNow()
        if (due.any { it.kind == AlertKind.BRIEF }) MorningSummary.send(context, quiet)
        for (group in AlertPlan.group(due)) {
            val ring = !quiet && prefs.alarmsEnabled && group.mode == AlertMode.ALARM
            val rang = ring && AlarmService.ring(
                context, group.key.hashCode(), group.title(now), Notifier.groupText(context, group, now), group.eventAt,
            )
            when {
                rang -> Unit
                // Android refused the alarm service: a notification that repeats the alarm sound instead.
                ring -> Notifier.postGroup(context, group, now, quiet = false, alarmSound = true)
                else -> Notifier.postGroup(context, group, now, quiet)
            }
        }
    }

    private fun schedule(context: Context, prefs: Prefs, items: List<AlertItem>, snapshot: Snapshot, holdingDue: Boolean) {
        val am = context.systemService<AlarmManager>()
        val now = snapshot.now

        val alertIntent = pendingIntent(context, REQUEST_ALERT, ACTION_ALERT)
        val alertAt = AlertPlan.wakeAt(items, prefs.firedKeys(), now, holdingDue)
        if (alertAt != null) {
            setAlarmClock(context, am, alertAt.toEpochMilli(), alertIntent)
        } else {
            // Nothing in the next two days: look again in a day, in case the calendar has new releases.
            setAlarm(context, am, now.plusSeconds(24 * 3600L).toEpochMilli(), alertIntent, wakeUp = false)
        }

        val refreshIntent = pendingIntent(context, REQUEST_REFRESH, ACTION_REFRESH)
        if (MarketWidget.isOnHomeScreen(context) || StatusNotifier.isShowing(context)) {
            setAlarm(context, am, snapshot.nextChange.toEpochMilli() + 1_000L, refreshIntent, wakeUp = false)
        } else {
            am.cancel(refreshIntent)
        }

        val fetchIntent = pendingIntent(context, REQUEST_FETCH, ACTION_FETCH)
        // ForexFactory every 3 hours, SesCompanion's MT5 figures every 30 minutes.
        val fetchAt = maxOf(minOf(CalendarStore.nextFetchAt(context), Mt5Store.nextFetchAt(context)), now.toEpochMilli() + 60_000L)
        try {
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, fetchAt, fetchIntent)
        } catch (e: Exception) {
            am.set(AlarmManager.RTC_WAKEUP, fetchAt, fetchIntent)
        }
    }

    /**
     * An alarm-clock alarm: exact, delivered even in Doze and on Xiaomi's battery saver, and not
     * limited to one every 9 minutes like other wake-up alarms. Android shows an alarm icon for it.
     */
    private fun setAlarmClock(context: Context, am: AlarmManager, at: Long, intent: PendingIntent) {
        try {
            am.setAlarmClock(AlarmManager.AlarmClockInfo(at, Notifier.openAppIntent(context)), intent)
        } catch (e: SecurityException) {
            setAlarm(context, am, at, intent, wakeUp = true)
        }
    }

    private fun setAlarm(context: Context, am: AlarmManager, at: Long, intent: PendingIntent, wakeUp: Boolean) {
        val type = if (wakeUp) AlarmManager.RTC_WAKEUP else AlarmManager.RTC
        try {
            when {
                exactAlarmsAllowed(context) && wakeUp -> am.setExactAndAllowWhileIdle(type, at, intent)
                exactAlarmsAllowed(context) -> am.setExact(type, at, intent)
                wakeUp -> am.setAndAllowWhileIdle(type, at, intent)
                else -> am.set(type, at, intent)
            }
        } catch (e: SecurityException) {
            am.set(type, at, intent)
        }
    }

    private fun pendingIntent(context: Context, requestCode: Int, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            context, requestCode,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
}
