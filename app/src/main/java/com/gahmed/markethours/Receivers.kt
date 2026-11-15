package com.gahmed.markethours

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

class App : Application() {
    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
    }
}

/** The alert, refresh and calendar alarms booked by [Scheduler]. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Scheduler.ACTION_FETCH) {
            Scheduler.update(context, fromAlertAlarm = intent.action == Scheduler.ACTION_ALERT)
            return
        }
        // Downloading takes a few seconds: keep the receiver alive on a background thread.
        val pending = goAsync()
        val app = context.applicationContext
        Thread {
            try {
                if (System.currentTimeMillis() >= CalendarStore.nextFetchAt(app)) CalendarStore.download(app)
                if (Mt5Store.isDue(app)) Mt5Store.download(app)
                Scheduler.update(app)
            } finally {
                pending.finish()
            }
        }.start()
    }
}

/** Books the alarms again after a reboot, an app update, or a change to the phone's clock or time zone. */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) = Scheduler.update(context)
}
