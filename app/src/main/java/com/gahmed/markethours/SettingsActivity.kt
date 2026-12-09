package com.gahmed.markethours

import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.appwidget.AppWidgetManager
import android.content.Intent
import android.content.res.ColorStateList
import android.os.Bundle
import android.text.format.DateFormat
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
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
        applyAppTheme()
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)

        val root = column().apply {
            setBackgroundColor(themeColor(R.attr.mhBackground))
        }
        root.addView(topBar("Settings") { finish() })

        list = column().apply { setPadding(dp(16), dp(8), dp(16), dp(36)) }
        val scroll = ScrollView(this).apply {
            clipToPadding = false
            padSystemBarsBottom()
            addView(list)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)

        val tint = ColorStateList.valueOf(themeColor(R.attr.mhBrand))

        // Appearance.
        section("Appearance")
        val themeCard = cardSurface()
        val themeGroup = RadioGroup(this)
        val themeIds = ThemeMode.entries.associateWith { mode ->
            val rb = RadioButton(this).apply {
                text = mode.label
                textSize = 15f
                setTextColor(themeColor(R.attr.mhTextPrimary))
                buttonTintList = tint
                setPadding(dp(6), dp(6), 0, dp(6))
                id = View.generateViewId()
            }
            themeGroup.addView(rb)
            rb.id
        }
        themeGroup.check(themeIds.getValue(prefs.themeMode))
        themeGroup.setOnCheckedChangeListener { _, checked ->
            val chosen = themeIds.entries.first { it.value == checked }.key
            if (chosen != prefs.themeMode) {
                prefs.themeMode = chosen
                recreate()
            }
        }
        themeCard.addView(themeGroup)
        list.addView(themeCard)

        // Clock.
        section("Clock")
        val clockCard = cardSurface()
        val group = RadioGroup(this)
        val phone = RadioButton(this).apply {
            text = "Your phone's clock"
            textSize = 15f
            setTextColor(themeColor(R.attr.mhTextPrimary))
            buttonTintList = tint
            setPadding(dp(6), dp(6), 0, dp(6))
            id = View.generateViewId()
        }
        val broker = RadioButton(this).apply {
            text = "MT5 broker clock (New York close: GMT+3 in U.S. summer, GMT+2 in winter)"
            textSize = 15f
            setTextColor(themeColor(R.attr.mhTextPrimary))
            buttonTintList = tint
            setPadding(dp(6), dp(6), 0, dp(6))
            id = View.generateViewId()
        }
        group.addView(phone)
        group.addView(broker)
        group.check(if (prefs.brokerClock) broker.id else phone.id)
        group.setOnCheckedChangeListener { _, checked ->
            prefs.brokerClock = checked == broker.id
            Scheduler.update(this)
            refresh()
        }
        clockCard.addView(group)
        list.addView(clockCard)
        note("Every time in the app, the widget and the alerts uses this clock. Fusion Markets, FTMO and most MT5 brokers use New York close.")

        // Alert timing.
        section("Alert timing")
        val timingCard = cardSurface()
        timingCard.addView(label("Sessions and indices", 13.5f, bold = true, color = themeColor(R.attr.mhTextSecondary)))
        timingCard.addView(spinnerBox(
            Prefs.LEAD_MINUTES.map { leadLabel(it, "opens or closes") },
            Prefs.LEAD_MINUTES.indexOf(prefs.marketLead).coerceAtLeast(0)
        ) { prefs.marketLead = Prefs.LEAD_MINUTES[it] }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })

        timingCard.addView(label("News releases", 13.5f, bold = true, color = themeColor(R.attr.mhTextSecondary), top = 12))
        timingCard.addView(spinnerBox(
            Prefs.LEAD_MINUTES.map { leadLabel(it, "is released") },
            Prefs.LEAD_MINUTES.indexOf(prefs.newsLead).coerceAtLeast(0)
        ) { prefs.newsLead = Prefs.LEAD_MINUTES[it] }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(6) })
        list.addView(timingCard)

        // News alerts.
        section("News alerts by impact")
        val impactCard = cardSurface(paddingH = 14, paddingV = 6)
        val impacts = listOf(Impact.HIGH, Impact.MEDIUM, Impact.LOW)
        impacts.forEachIndexed { idx, impact ->
            if (idx > 0) impactCard.addView(hairline())
            val line = row().apply { setPadding(0, dp(8), 0, dp(8)) }
            val bar = View(this).apply { background = roundedBg(StateText.impactColor(impact), radiusDp = 3) }
            line.addView(bar, LinearLayout.LayoutParams(dp(4), dp(20)).apply { rightMargin = dp(10) })
            line.addWeighted(label("${impact.label} impact", 15f))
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
            impactCard.addView(line)
        }
        list.addView(impactCard)
        note("For releases in the currencies ticked on the Calendar tab. A bell set on a single release in the Calendar replaces this default for that release.")

        // Morning summary.
        section("Morning summary")
        val briefCard = cardSurface()
        briefCard.addView(switchRow("Send a morning summary", prefs.briefEnabled) { prefs.briefEnabled = it })
        briefCard.addView(hairline(verticalMarginDp = 8))
        val briefTime = pillButton("", compact = false) {
            pickTime(prefs.briefMinute) { prefs.briefMinute = it; Scheduler.update(this); refresh() }
        }
        refreshers += { briefTime.text = "At ${Times(this).ofDay(prefs.briefMinute)} (your phone's clock)" }
        briefCard.addView(briefTime, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        briefCard.addView(hairline(verticalMarginDp = 8))
        briefCard.addView(switchRow("Include the day's high-impact news", prefs.briefNews) { prefs.briefNews = it })
        briefCard.addView(pillButton("Show today's summary now") {
            if (!MorningSummary.send(this@SettingsActivity, quiet = false, test = true)) {
                toast("Nothing to report today: no bank holidays, market closures or high-impact news.")
            }
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        list.addView(briefCard)
        note("Lists today's bank holidays, index market closures and early closes, and – if ticked – the day's high-impact releases, plus tomorrow's holidays. Nothing is sent on a day with none of these.")

        // Indices.
        section("Indices")
        val indicesCard = cardSurface()
        indicesCard.addView(switchRow("Show the Indices section", prefs.indicesEnabled) { prefs.indicesEnabled = it })
        list.addView(indicesCard)
        note("Off hides the Indices tab and the index lines in the widget, the always-on notification, the calendar " +
            "and the morning summary, and pauses index alerts. Your index bells are kept for when you switch it back on.")

        // Sessions.
        section("Forex sessions")
        val sessionsCard = cardSurface(paddingH = 14, paddingV = 8)
        FxSession.entries.forEachIndexed { idx, session ->
            if (idx > 0) sessionsCard.addView(hairline(verticalMarginDp = 8))
            val block = column()
            val topRow = row()
            val accent = View(this).apply { background = roundedBg(session.colorHex.toInt(), radiusDp = 3) }
            topRow.addView(accent, LinearLayout.LayoutParams(dp(4), dp(22)).apply { rightMargin = dp(10) })
            topRow.addWeighted(switchRow(session.label, prefs.sessionShown(session)) {
                prefs.setSessionShown(session, it)
            })
            block.addView(topRow)

            val hours = pillButton("", compact = true) { editSession(session) }
            refreshers += {
                val o = prefs.sessionOpenMinute(session)
                val c = prefs.sessionCloseMinute(session)
                hours.text = "%02d:%02d – %02d:%02d %s time".format(o / 60, o % 60, c / 60, c % 60, session.zoneLabel())
            }
            block.addView(hours, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(4)
            })
            sessionsCard.addView(block)
        }
        list.addView(sessionsCard)
        note("Hours are in each centre's own local time, so they follow its daylight saving. Tap to change them; " +
            "set the same time for both to go back to the standard hours.")

        // Alarms.
        section("Alarms")
        val alarmsCard = cardSurface()
        alarmsCard.addView(switchRow("Ring alarms for ⏰ items", prefs.alarmsEnabled) { prefs.alarmsEnabled = it })
        val tests = row()
        tests.addView(pillButton("Test notification") { testAlert(false) }, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })
        tests.addWeighted(pillButton("Test alarm") { testAlert(true) })
        alarmsCard.addView(tests, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        list.addView(alarmsCard)
        note("Alarms ring at your phone's alarm volume, even on silent, until you press “Stop alarm” or open the app (5 minutes at most). With this off, ⏰ items get a notification instead. Alerts for the same moment share one notification.")

        // Quiet hours.
        section("Quiet hours")
        val quietCard = cardSurface()
        quietCard.addView(switchRow("Quiet hours on", prefs.quietEnabled) { prefs.quietEnabled = it })
        val quiet = row()
        val from = pillButton("") { pickTime(prefs.quietStart) { prefs.quietStart = it; refresh() } }
        val until = pillButton("") { pickTime(prefs.quietEnd) { prefs.quietEnd = it; refresh() } }
        refreshers += {
            val times = Times(this)
            from.text = "From ${times.ofDay(prefs.quietStart)}"
            until.text = "Until ${times.ofDay(prefs.quietEnd)}"
            from.isEnabled = prefs.quietEnabled
            until.isEnabled = prefs.quietEnabled
            from.alpha = if (prefs.quietEnabled) 1f else 0.45f
            until.alpha = if (prefs.quietEnabled) 1f else 0.45f
        }
        quiet.addView(from, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(8)
        })
        quiet.addWeighted(until)
        quietCard.addView(quiet, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        list.addView(quietCard)
        note("Uses your phone's clock. During quiet hours alerts still appear in your notifications, but nothing rings, beeps or pops up.")

        // Displays.
        section("Always-on notification")
        val ongoingCard = cardSurface()
        ongoingCard.addView(switchRow("Show which markets are open in the notification shade", prefs.ongoingEnabled) {
            prefs.ongoingEnabled = it
            if (it && !Notifier.notificationsAllowed(this)) {
                toast("Notifications are turned off for this app. Please allow them first.")
                startActivity(Intent(this, SetupActivity::class.java))
            }
        })
        list.addView(ongoingCard)
        note("Pull it down to see every session, which index cash markets and futures are open, and the next releases. If you swipe it away it comes back at the next change – switch it off here to remove it for good.")

        section("Home-screen widget")
        val widgetCard = cardSurface()
        widgetStatus = label("", 14f, bold = true)
        widgetCard.addView(widgetStatus)
        widgetCard.addView(pillButton("Add widget to home screen", primary = true) { addWidget() }, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })
        list.addView(widgetCard)
        note("Shows the open sessions, two dots per index (cash, futures: green open, orange break, grey shut) and the next releases. Press and hold it on the home screen to resize or remove it.")

        section("Phone setup")
        val setupCard = cardSurface()
        setupCard.addView(pillButton("Phone setup guide") {
            startActivity(Intent(this@SettingsActivity, SetupActivity::class.java))
        }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT))
        list.addView(setupCard)

        section("About the data")
        val aboutCard = cardSurface()
        aboutCard.addView(label(
            "• Economic calendar: ForexFactory's free weekly export (USD, EUR, GBP, JPY, AUD, NZD, CAD, CHF, plus CNY and global items). It is refreshed every 3 hours and holds one week, Sunday to Saturday.\n\n" +
                "• NOK, SEK, SGD, MXN and ZAR from MT5: SesCompanion on your PC saves MT5's calendar (with forecast, previous and actual) and a Windows task uploads it every 15 minutes; the app reads it every 30 minutes. It only updates while MT5 is open with SesCompanion on a chart.\n\n" +
                "• When MT5's figures aren't there, the main releases for those five are built in from each official calendar – rate decisions for all five, CPI for SGD and ZAR, and CPI, GDP, activity, jobs and trade for MXN (${BuiltInReleases.coverage()}). Forecasts and previous figures aren't included.\n\n" +
                "• Bank holidays for all 13 currencies (G10, SGD, MXN, ZAR), and every exchange holiday and early close, are worked out by the app from each country's and exchange's rules. Hong Kong's lunar holidays are built in to the end of 2027.\n\n" +
                "• Futures hours match what Fusion's index CFDs trade (checked on its 2025–2026 price history).",
            13f,
            color = themeColor(R.attr.mhTextSecondary)
        ).apply {
            setLineSpacing(0f, 1.25f)
        })
        list.addView(aboutCard)
        refresh()
    }

    override fun onResume() {
        super.onResume()
        refresh()
    }

    private fun refresh() {
        refreshers.forEach { it() }
        val onHome = MarketWidget.isOnHomeScreen(this)
        widgetStatus.text = if (onHome) "✓ Widget is on your home screen" else "Widget isn't on your home screen yet"
        widgetStatus.setTextColor(themeColor(if (onHome) R.attr.mhSuccess else R.attr.mhTextSecondary))
    }

    private fun section(text: String) = list.addView(sectionHeader(text, topDp = 18))

    private fun note(text: String) = list.addView(label(text, 12.5f, color = themeColor(R.attr.mhTextMuted), top = 6).apply {
        setPadding(dp(4), dp(6), dp(4), 0)
        setLineSpacing(0f, 1.25f)
    })

    private fun leadLabel(minutes: Int, what: String) = when (minutes) {
        0 -> "At the moment it $what"
        1 -> "1 minute before it $what"
        else -> "$minutes minutes before it $what"
    }

    private fun switchRow(text: String, on: Boolean, onChange: (Boolean) -> Unit): Switch = Switch(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(themeColor(R.attr.mhTextPrimary))
        isChecked = on
        setPadding(0, dp(4), 0, dp(4))
        setOnCheckedChangeListener { _, checked ->
            onChange(checked)
            Scheduler.update(this@SettingsActivity)
            refresh()
        }
    }

    /** Calls [onChange] only when the user picks something different, then updates alerts and displays. */
    private fun spinnerBox(labels: List<String>, selected: Int, onChange: (Int) -> Unit): LinearLayout {
        val box = cardSurface(paddingH = 8, paddingV = 2, radiusDp = 12, fill = themeColor(R.attr.mhSurfaceAlt))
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
        box.addView(spinner)
        return box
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
