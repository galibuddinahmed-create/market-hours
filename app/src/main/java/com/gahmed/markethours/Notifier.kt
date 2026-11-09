package com.gahmed.markethours

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.media.AudioAttributes
import android.media.RingtoneManager
import java.time.Instant

object Notifier {

    const val CHANNEL_ALERTS = "market_alerts"
    const val CHANNEL_ALARMS = "market_alarms"
    const val CHANNEL_ALARM_BACKUP = "alarm_backup"
    const val CHANNEL_QUIET = "quiet_alerts"
    const val CHANNEL_SUMMARY = "morning_summary"
    const val CHANNEL_STATUS = "market_status"

    const val ID_STATUS = 1
    const val ID_RINGING = 2
    private const val ID_SUMMARY = 3
    private const val TAG_ALERT = "alert"

    /** Alerts tidy themselves away a while after the moment they were about. */
    private const val KEEP_AFTER_MS = 15 * 60_000L

    fun manager(context: Context): NotificationManager = context.systemService<NotificationManager>()

    fun ensureChannels(context: Context) {
        val nm = manager(context)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALERTS, "Session, index and news alerts", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "A pop-up with sound before a session or index opens or closes, or before a news release (items set to 🔔)"
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARMS, "Alarms", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "The pop-up with “Stop alarm” while an alarm rings (items set to ⏰). " +
                    "The alarm sound is played by the app itself, at your alarm volume."
                setSound(null, null)
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_ALARM_BACKUP, "Alarms (backup sound)", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Used only if Android won't let the app start its alarm: the notification repeats " +
                    "your alarm sound until you open or swipe it away"
                setSound(
                    RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM),
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ALARM)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                enableVibration(true)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SUMMARY, "Morning summary", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Bank holidays, market closures and the day's high-impact news, once each morning"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_QUIET, "Quiet alerts", NotificationManager.IMPORTANCE_LOW).apply {
                description = "Alerts during quiet hours, and alarms you have stopped – no sound or pop-up"
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_STATUS, "Always-on market status", NotificationManager.IMPORTANCE_LOW).apply {
                description = "The permanent notification showing which sessions and indices are open"
                setShowBadge(false)
                lockscreenVisibility = Notification.VISIBILITY_PUBLIC
            }
        )
    }

    fun notificationsAllowed(context: Context): Boolean {
        val nm = manager(context)
        if (!nm.areNotificationsEnabled()) return false
        val channel = nm.getNotificationChannel(CHANNEL_ALERTS)
        return channel == null || channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    /** The second line: when, on the chosen clock, plus the details of a single news item. */
    fun groupText(context: Context, group: AlertGroup, now: Instant): String {
        val times = Times(context)
        val whenText = "At ${times.time(group.eventAt, now)} ${times.clockName}"
        val detail = group.items.singleOrNull()?.detail.orEmpty()
        return if (detail.isEmpty()) whenText else "$whenText · $detail"
    }

    private fun bigText(context: Context, group: AlertGroup, now: Instant): String {
        if (group.items.size == 1) return groupText(context, group, now)
        val times = Times(context)
        val lines = group.items.map { item ->
            val head = "${item.subject} ${item.what}"
            if (item.detail.isEmpty()) head else "$head – ${item.detail}"
        }
        return "At ${times.time(group.eventAt, now)} ${times.clockName}\n" + lines.joinToString("\n")
    }

    /**
     * One notification for a group of alerts, with sound or ([quiet]) without. With [alarmSound]
     * it repeats the alarm sound until opened or swiped away – the fallback when Android won't
     * start the alarm service.
     */
    fun postGroup(context: Context, group: AlertGroup, now: Instant, quiet: Boolean, test: Boolean = false, alarmSound: Boolean = false) {
        val title = (if (test) "Test: " else "") + (if (alarmSound) "⏰ " else "") + group.title(now)
        post(context, group.key.hashCode(), title, groupText(context, group, now), bigText(context, group, now), group.eventAt, now, quiet, alarmSound)
    }

    /** A plain alert line, e.g. an alarm that was stopped and stays in the shade. */
    fun post(
        context: Context,
        id: Int,
        title: String,
        text: String,
        big: String,
        eventAt: Instant,
        now: Instant,
        quiet: Boolean,
        alarmSound: Boolean = false,
    ) {
        val leftMs = eventAt.toEpochMilli() - now.toEpochMilli()
        val channel = when {
            alarmSound -> CHANNEL_ALARM_BACKUP
            quiet -> CHANNEL_QUIET
            else -> CHANNEL_ALERTS
        }
        val notification = base(context, channel, title, text, eventAt)
            .setStyle(Notification.BigTextStyle().bigText(big))
            .setAutoCancel(true)
            .setTimeoutAfter(leftMs.coerceAtLeast(0L) + if (alarmSound) 5 * 60_000L else KEEP_AFTER_MS)
            .apply { if (alarmSound) setCategory(Notification.CATEGORY_ALARM) }
            .build()
        // Insistent: the sound repeats until the notification is opened, swiped away or times out.
        if (alarmSound) notification.flags = notification.flags or Notification.FLAG_INSISTENT
        manager(context).notify(TAG_ALERT, id, notification)
    }

    /** Shown while an alarm rings: “Stop alarm” (or swiping it away) silences it. */
    fun ringing(context: Context, title: String, text: String, eventAt: Instant, stop: PendingIntent): Notification {
        val stopAction = Notification.Action.Builder(
            Icon.createWithResource(context, R.drawable.ic_stat_market), "Stop alarm", stop,
        ).build()
        return base(context, CHANNEL_ALARMS, "⏰ $title", text, eventAt)
            .setStyle(Notification.BigTextStyle().bigText(text))
            .addAction(stopAction)
            .setDeleteIntent(stop)
            .setOngoing(true)
            .setCategory(Notification.CATEGORY_ALARM)
            .build()
    }

    fun postSummary(context: Context, title: String, lines: List<String>, quiet: Boolean, test: Boolean = false) {
        val text = lines.firstOrNull().orEmpty()
        val notification = Notification.Builder(context, if (quiet) CHANNEL_QUIET else CHANNEL_SUMMARY)
            .setSmallIcon(R.drawable.ic_stat_market)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle((if (test) "Test: " else "") + title)
            .setContentText(text)
            .setStyle(Notification.BigTextStyle().bigText(lines.joinToString("\n")))
            .setAutoCancel(true)
            .setTimeoutAfter(18 * 3600_000L)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context, MainActivity.TAB_CALENDAR))
            .build()
        manager(context).notify(ID_SUMMARY, notification)
    }

    private fun base(context: Context, channel: String, title: String, text: String, eventAt: Instant): Notification.Builder =
        Notification.Builder(context, channel)
            .setSmallIcon(R.drawable.ic_stat_market)
            .setColor(context.getColor(R.color.brand))
            .setContentTitle(title)
            .setContentText(text)
            .setWhen(eventAt.toEpochMilli())
            .setShowWhen(true)
            .setUsesChronometer(eventAt.toEpochMilli() > System.currentTimeMillis())
            .setChronometerCountDown(true)
            .setCategory(Notification.CATEGORY_REMINDER)
            .setVisibility(Notification.VISIBILITY_PUBLIC)
            .setContentIntent(openAppIntent(context))

    /** Opening the app also stops a ringing alarm. */
    fun openAppIntent(context: Context, tab: Int = -1): PendingIntent {
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(MainActivity.EXTRA_TAB, tab)
        return PendingIntent.getActivity(
            context, 10 + tab + 1, intent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}
