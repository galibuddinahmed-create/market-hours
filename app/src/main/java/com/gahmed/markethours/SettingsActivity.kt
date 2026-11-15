package com.gahmed.markethours

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.Switch
import android.widget.TextView
import java.time.Duration
import java.time.Instant

class SettingsActivity : Activity() {

    private lateinit var prefs: Prefs
    private lateinit var list: LinearLayout
    private lateinit var widgetStatus: TextView
    private val refreshers = mutableListOf<() -> Unit>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        list = column().apply { setPadding(dp(16), dp(16), dp(16), dp(40)) }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            addView(list)
        }
        setContentView(scroll)
        scroll.padForSystemBars()

        list.addView(label("Settings", 24f, bold = true))

        // Clock.
        section("Clock")
        val group = RadioGroup(this)
        val phone = RadioButton(this).apply { text = "Your phone's clock"; id = View.generateViewId() }
        val broker = RadioButton(this).apply { text = "MT5 broker clock (New York close: GMT+3 in U.S. summer, GMT+2 in winter)"; id = View.generateViewId() }
        group.addView(phone)
        group.addView(broker)
        group.check(if (prefs.brokerClock) broker.id else phone.id)
        group.setOnCheckedChangeListener { _, checked ->
            prefs.brokerClock = checked == broker.id
            Scheduler.update(this)
            refresh()
        }
        list.addView(group)
        note("Every time in the app, the widget and the alerts uses this clock. Fusion Markets, FTMO and most MT5 brokers use New York close.")

        // Alert timing.
        section("Alert timing")
        list.addView(label("Sessions and indices", 15f, top = 4))
        spinner(Prefs.LEAD_MINUTES.map { leadLabel(it, "opens or closes") }, Prefs.LEAD_MINUTES.indexOf(prefs.marketLead).coerceAtLeast(0)) {
            prefs.marketLead = Prefs.LEAD_MINUTES[it]
        }
        list.addView(label("News releases", 15f, top = 8))
        spinner(Prefs.LEAD_MINUTES.map { leadLabel(it, "is released") }, Prefs.LEAD_MINUTES.indexOf(prefs.newsLead).coerceAtLeast(0)) {
            prefs.newsLead = Prefs.LEAD_MINUTES[it]
        }

        // News alerts.
        section("News alerts by impact")
        for (impact in listOf(Impact.HIGH, Impact.MEDIUM, Impact.LOW)) {
            val line = row()
            line.addWeighted(label("${impact.dot} ${impact.label} impact", 16f))
            val holder = LinearLayout(this)
            line.addView(holder)
            fun draw() {
                holder.removeAllViews()
                holder.addView(bell("", prefs.impactAlert(impact)) {
                    prefs.setImpactAlert(impact, prefs.impactAlert(impact).next())
                    Scheduler.update(this@SettingsActivity)
                    draw()
                })
            }
            draw()
            list.addView(line)
        }
        note("For releases in the currencies ticked on the Calendar tab. A bell set on a single release in the Calendar replaces this default for that release.")

        // Morning summary.
        section("Morning summary")
        switch("Send a morning summary", prefs.briefEnabled) { prefs.briefEnabled = it }
        val briefTime = Button(this)
        refreshers += { briefTime.text = "At ${Times(this).ofDay(prefs.briefMinute)} (your phone's clock)" }
        briefTime.setOnClickListener { pickTime(prefs.briefMinute) { prefs.briefMinute = it; Scheduler.update(this); refresh() } }
        list.addView(briefTime)
        switch("Include the day's high-impact news", prefs.briefNews) { prefs.briefNews = it }
        list.addView(Button(this).apply {
            text = "Show today's summary now"
            setOnClickListener {
                if (!MorningSummary.send(this@SettingsActivity, quiet = false, test = true)) {
                    toast("Nothing to report today: no bank holidays, market closures or high-impact news.")
                }
            }
        })
        note("Lists today's bank holidays, index market closures and early closes, and – if ticked – the day's high-impact releases, plus tomorrow's holidays. Nothing is sent on a day with none of these.")

        // Indices.
        section("Indices")
        switch("Show the Indices section", prefs.indicesEnabled) { prefs.indicesEnabled = it }
        note("Off hides the Indices tab and the index lines in the widget, the always-on notification, the calendar " +
            "and the morning summary, and pauses index alerts. Your index bells are kept for when you switch it back on.")

        // Sessions.
        section("Forex sessions")
        for (session in FxSession.entries) {
            val line = row()
            val sw = Switch(this).apply {
                text = session.label
                textSize = 16f
                isChecked = prefs.sessionShown(session)
                setOnCheckedChangeListener { _, on ->
                    prefs.setSessionShown(session, on)
                    Scheduler.update(this@SettingsActivity)
                }
            }
            line.addWeighted(sw)
            list.addView(line)
            val hours = Button(this)
            refreshers += {
                val o = prefs.sessionOpenMinute(session)
                val c = prefs.sessionCloseMinute(session)
                hours.text = "%02d:%02d – %02d:%02d %s time".format(o / 60, o % 60, c / 60, c % 60, session.zoneLabel())
            }
            hours.setOnClickListener { editSession(session) }
            list.addView(hours)
        }
        note("Hours are in each centre's own local time, so they follow its daylight saving. Tap to change them; " +
            "set the same time for both to go back to the standard hours.")

        // Alarms.
        section("Alarms")
        switch("Ring alarms for ⏰ items", prefs.alarmsEnabled) { prefs.alarmsEnabled = it }
        note("Alarms ring at your phone's alarm volume, even on silent, until you press “Stop alarm” or open the app (5 minutes at most). With this off, ⏰ items get a notification instead. Alerts for the same moment share one notification.")
        val tests = row()
        tests.addWeighted(Button(this).apply { text = "Test notification"; setOnClickListener { testAlert(false) } })
        tests.addWeighted(Button(this).apply { text = "Test alarm"; setOnClickListener { testAlert(true) } })
        list.addView(tests)

        // Quiet hours.
        section("Quiet hours")
        switch("Quiet hours on", prefs.quietEnabled) { prefs.quietEnabled = it }
        val quiet = row()
        val from = Button(this)
        val until = Button(this)
        refreshers += {
            val times = Times(this)
            from.text = "From ${times.ofDay(prefs.quietStart)}"
            until.text = "Until ${times.ofDay(prefs.quietEnd)}"
            from.isEnabled = prefs.quietEnabled
            until.isEnabled = prefs.quietEnabled
        }
        from.setOnClickListener { pickTime(prefs.quietStart) { prefs.quietStart = it; refresh() } }
        until.setOnClickListener { pickTime(prefs.quietEnd) { prefs.quietEnd = it; refresh() } }
        quiet.addWeighted(from)
        quiet.addWeighted(until)
        list.addView(quiet)
        note("Uses your phone's clock. During quiet hours alerts still appear in your notifications, but nothing rings, beeps or pops up.")

        // Displays.
        section("Always-on notification")
        switch("Show which markets are open in the notification shade", prefs.ongoingEnabled) {
            prefs.ongoingEnabled = it
            if (it && !Notifier.notificationsAllowed(this)) {
                toast("Notifications are turned off for this app. Please allow them first.")
                startActivity(Intent(this, SetupActivity::class.java))
            }
        }
        note("Pull it down to see every session, which index cash markets and futures are open, and the next releases. If you swipe it away it comes back at the next change – switch it off here to remove it for good.")

        section("Home-screen widget")
        widgetStatus = label("", 15f)
        list.addView(widgetStatus)
        list.addView(Button(this).apply { text = "Add widget to home screen"; setOnClickListener { addWidget() } })
        note("Shows the open sessions, two dots per index (cash, futures: green open, orange break, grey shut) and the next releases. Press and hold it on the home screen to resize or remove it.")

        section("Phone setup")
        list.addView(Button(this).apply {
            text = "Phone setup guide"
            setOnClickListener { startActivity(Intent(this@SettingsActivity, SetupActivity::class.java)) }
        })

        section("About the data")
        note("• Economic calendar: ForexFactory's free weekly export (USD, EUR, GBP, JPY, AUD, NZD, CAD, CHF, plus CNY and global items). It is refreshed every 3 hours and holds one week, Sunday to Saturday.\n" +
            "• NOK, SEK, SGD, MXN and ZAR from MT5: SesCompanion on your PC saves MT5's calendar (with forecast, previous and actual) and a Windows task uploads it every 15 minutes; the app reads it every 30 minutes. It only updates while MT5 is open with SesCompanion on a chart.\n" +
            "• When MT5's figures aren't there, the main releases for those five are built in from each official calendar – rate decisions for all five, CPI for SGD and ZAR, and CPI, GDP, activity, jobs and trade for MXN (${BuiltInReleases.coverage()}). Forecasts and previous figures aren't included.\n" +
            "• Bank holidays for all 13 currencies (G10, SGD, MXN, ZAR), and every exchange holiday and early close, are worked out by the app from each country's and exchange's rules. Hong Kong's lunar holidays are built in to the end of 2027.\n" +
            "• Futures hours match what Fusion's index CFDs trade (checked on its 2025–2026 price history).")
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        refreshers.forEach { it() }
        widgetStatus.text = if (MarketWidget.isOnHomeScreen(this)) "The widget is on your home screen ✓" else "The widget isn't on your home screen."
    }

    private fun section(text: String) = list.addView(label(text, 18f, bold = true, top = 24))

    private fun note(text: String) = list.addView(label(text, 13f, alpha = 0.7f, top = 4))

    private fun leadLabel(minutes: Int, what: String) = when (minutes) {
        0 -> "At the moment it $what"
        1 -> "1 minute before it $what"
        else -> "$minutes minutes before it $what"
    }

    private fun switch(text: String, on: Boolean, onChange: (Boolean) -> Unit) {
        list.addView(Switch(this).apply {
            this.text = text
            textSize = 15f
            isChecked = on
            setPadding(0, dp(6), 0, dp(6))
            setOnCheckedChangeListener { _, checked ->
                onChange(checked)
                Scheduler.update(this@SettingsActivity)
                refresh()
            }
        })
    }

    /** Calls [onChange] only when the user picks something different, then updates alerts and displays. */
    private fun spinner(labels: List<String>, selected: Int, onChange: (Int) -> Unit) {
        val spinner = Spinner(this)
        spinner.adapter = ArrayAdapter(this, android.R.layout.simple_spinner_item, labels).also {
            it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
        }
        spinner.setSelection(selected)
        var current = selected
        spinner.onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
            override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                if (position == current) return
                current = position
                onChange(position)
                Scheduler.update(this@SettingsActivity)
            }

            override fun onNothingSelected(parent: AdapterView<*>?) = Unit
        }
        list.addView(spinner)
    }

    private fun pickTime(current: Int, onPicked: (Int) -> Unit) {
        TimePickerDialog(this, { _, hour, minute -> onPicked(hour * 60 + minute) }, current / 60, current % 60,
            DateFormat.is24HourFormat(this)).show()
    }

    private fun editSession(session: FxSession) {
        toast("Pick the opening time (${session.zoneLabel()} time)")
        pickTime(prefs.sessionOpenMinute(session)) { open ->
            toast("Now the closing time (${session.zoneLabel()} time)")
            pickTime(prefs.sessionCloseMinute(session)) { close ->
                if (open == close) prefs.resetSessionHours(session) else prefs.setSessionHours(session, open, close)
                Scheduler.update(this)
                refresh()
            }
        }
    }

    /** Goes through the same notification (or alarm) as a real alert, ignoring quiet hours. */
    private fun testAlert(alarm: Boolean) {
        if (!Notifier.notificationsAllowed(this)) {
            toast("Notifications are turned off for this app. Please allow them first.")
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        val now = Instant.now()
        val at = now.plus(Duration.ofMinutes(prefs.newsLead.toLong()))
        val item = AlertItem("test", AlertKind.NEWS, now, at, "USD", "Non-Farm Employment Change", "", AlertMode.NOTIFY, "High impact · Forecast 150K · Previous 140K")
        val group = AlertGroup(AlertKind.NEWS, at, listOf(item))
        if (!alarm) {
            Notifier.postGroup(this, group, now, quiet = false, test = true)
        } else if (AlarmService.alarmVolumeIsOff(this)) {
            toast("Your alarm volume is at zero, so the alarm would be silent. Turn it up in your phone's Sound settings.")
        } else if (AlarmService.ring(this, 99, "Test: " + group.title(now), Notifier.groupText(this, group, now), at)) {
            toast("Test alarm ringing – press “Stop alarm” on the notification to silence it.")
        } else {
            toast("Android wouldn't start the alarm. Try the Phone setup guide.")
        }
    }

    private fun addWidget() {
        val manager = AppWidgetManager.getInstance(this)
        val asked = try {
            manager.isRequestPinAppWidgetSupported && manager.requestPinAppWidget(MarketWidget.component(this), null, null)
        } catch (e: Exception) {
            false
        }
        if (asked) {
            toast("Confirm on the pop-up to place the widget.")
        } else {
            AlertDialog.Builder(this)
                .setTitle("Add the widget yourself")
                .setMessage(
                    "1. Go to your home screen.\n" +
                        "2. Press and hold an empty spot (or pinch two fingers together).\n" +
                        "3. Tap “Widgets”.\n" +
                        "4. Find “Market Hours”, then press and hold it and drag it onto the home screen."
                )
                .setPositiveButton("OK", null)
                .show()
        }
    }
}
