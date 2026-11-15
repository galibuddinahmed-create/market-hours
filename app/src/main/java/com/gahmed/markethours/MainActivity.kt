package com.gahmed.markethours

import android.app.Activity
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.style.ForegroundColorSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class MainActivity : Activity() {

    companion object {
        const val EXTRA_TAB = "tab"
        const val TAB_SESSIONS = 0
        const val TAB_INDICES = 1
        const val TAB_CALENDAR = 2
        private val TAB_NAMES = listOf("Sessions", "Indices", "Calendar")

        /** The whole forex week: Sunday 17:00 to Friday 17:00 New York. */
        private val forexWeek = Venue("Forex market", Zones.NEW_YORK, listOf(SegSpec(-1, LocalTime.of(17, 0), 0, LocalTime.of(17, 0))), ExchangeHolidays.none)
    }

    private lateinit var prefs: Prefs
    private lateinit var clockView: TextView
    private lateinit var otherClockView: TextView
    private lateinit var quietView: TextView
    private lateinit var warningView: TextView
    private lateinit var stopAlarmButton: Button
    private lateinit var scroll: ScrollView
    private lateinit var content: LinearLayout
    private val tabViews = mutableListOf<TextView>()
    private lateinit var swipe: GestureDetector
    /** Set by a horizontal fling: -1 = previous tab, +1 = next tab. */
    private var pendingSwipe = 0
    private var tab = TAB_SESSIONS
    private val expanded = mutableSetOf<String>()
    private var renderedMinute = -1L

    private val handler = Handler(Looper.getMainLooper())
    private val ticker = object : Runnable {
        override fun run() {
            tick()
            handler.postDelayed(this, 1000L - System.currentTimeMillis() % 1000L + 5L)
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        prefs = Prefs(this)
        tab = intent.getIntExtra(EXTRA_TAB, -1).takeIf { it in 0..2 } ?: prefs.lastTab
        buildScreen()
        swipe = GestureDetector(this, object : GestureDetector.SimpleOnGestureListener() {
            override fun onFling(e1: MotionEvent?, e2: MotionEvent, velocityX: Float, velocityY: Float): Boolean {
                if (e1 == null) return false
                val dx = e2.x - e1.x
                val dy = e2.y - e1.y
                if (abs(dx) < dp(70) || abs(dx) < abs(dy) * 1.5f || abs(velocityX) < 500f) return false
                pendingSwipe = if (dx < 0) 1 else -1
                return true
            }
        })
        if (!prefs.setupDone && savedInstanceState == null) {
            startActivity(Intent(this, SetupActivity::class.java))
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        intent.getIntExtra(EXTRA_TAB, -1).takeIf { it in 0..2 }?.let { selectTab(it) }
    }

    override fun onResume() {
        super.onResume()
        // Opening the app counts as "I've seen it".
        AlarmService.stop(this)
        prefs.pruneEventAlerts(LocalDate.now())
        Scheduler.update(this)
        CalendarStore.refreshAsync(this, CalendarStore.MAX_AGE_MS) { render() }
        Mt5Store.refreshAsync(this) { runOnUiThread { render() } }
        render()
        handler.post(ticker)
    }

    override fun onPause() {
        super.onPause()
        handler.removeCallbacks(ticker)
    }

    /**
     * Swipe left or right anywhere to move to the next or previous tab. The swipe's touch is
     * cancelled for the views underneath, so it doesn't also tap a bell or open an index.
     */
    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        val flung = swipe.onTouchEvent(ev)
        if (flung && pendingSwipe != 0 && ev.actionMasked == MotionEvent.ACTION_UP) {
            val cancel = MotionEvent.obtain(ev).apply { action = MotionEvent.ACTION_CANCEL }
            super.dispatchTouchEvent(cancel)
            cancel.recycle()
            val direction = pendingSwipe
            pendingSwipe = 0
            moveTab(direction)
            return true
        }
        if (ev.actionMasked == MotionEvent.ACTION_DOWN) pendingSwipe = 0
        return super.dispatchTouchEvent(ev)
    }

    /** The tabs shown: Indices only while that section is switched on. */
    private fun visibleTabs(): List<Int> =
        if (prefs.indicesEnabled) listOf(TAB_SESSIONS, TAB_INDICES, TAB_CALENDAR) else listOf(TAB_SESSIONS, TAB_CALENDAR)

    private fun moveTab(direction: Int) {
        val tabs = visibleTabs()
        val target = tabs.getOrNull(tabs.indexOf(tab) + direction) ?: return
        selectTab(target, direction)
    }

    // --- Layout ---------------------------------------------------------------------------

    private fun buildScreen() {
        val root = column()
        val header = column().apply { setPadding(dp(16), dp(12), dp(16), dp(4)) }

        val titleRow = row()
        titleRow.addWeighted(label(getString(R.string.app_name), 22f, bold = true))
        titleRow.addView(TextView(this).apply {
            text = "⚙"
            textSize = 26f
            gravity = Gravity.CENTER
            minWidth = dp(48)
            minHeight = dp(48)
            contentDescription = "Settings"
            setBackgroundResource(android.R.drawable.list_selector_background)
            setOnClickListener { startActivity(Intent(this@MainActivity, SettingsActivity::class.java)) }
        })
        header.addView(titleRow)
        clockView = label("", 18f).apply { fontFeatureSettings = "tnum" }
        otherClockView = label("", 13f, alpha = 0.7f)
        quietView = label("", 13f, alpha = 0.8f, top = 4)
        warningView = label("", 14f, color = getColor(R.color.problem), top = 6)
        stopAlarmButton = Button(this).apply {
            text = "Stop alarm"
            setOnClickListener { AlarmService.stop(this@MainActivity) }
        }
        listOf(clockView, otherClockView, quietView, warningView, stopAlarmButton).forEach { header.addView(it) }
        root.addView(header)

        val tabs = row().apply { setPadding(dp(8), 0, dp(8), 0) }
        TAB_NAMES.forEachIndexed { i, name ->
            val view = TextView(this).apply {
                text = name
                textSize = 16f
                gravity = Gravity.CENTER
                minHeight = dp(46)
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener { selectTab(i) }
            }
            tabViews += view
            tabs.addWeighted(view)
        }
        root.addView(tabs)
        root.addView(View(this).apply { setBackgroundColor(textColor()); alpha = 0.15f }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

        content = column().apply { setPadding(dp(16), dp(8), dp(16), dp(32)) }
        scroll = ScrollView(this).apply { addView(content) }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.padForSystemBars()
    }

    /** [direction] (from a swipe) slides the new tab in from that side. */
    private fun selectTab(index: Int, direction: Int = 0) {
        if (index != tab) {
            tab = index
            prefs.lastTab = index
            render()
            scroll.scrollTo(0, 0)
            if (direction != 0) {
                content.translationX = direction * scroll.width * 0.25f
                content.alpha = 0.4f
                content.animate().translationX(0f).alpha(1f).setDuration(180L).start()
            }
        }
    }

    /** Rebuilds the current tab, keeping the scroll position. */
    private fun render() {
        if (tab !in visibleTabs()) tab = TAB_SESSIONS
        tabViews[TAB_INDICES].visibility = if (prefs.indicesEnabled) View.VISIBLE else View.GONE
        tabViews.forEachIndexed { i, view ->
            val selected = i == tab
            view.setTypeface(null, if (selected) Typeface.BOLD else Typeface.NORMAL)
            view.setTextColor(if (selected) getColor(R.color.brand) else textColor())
            view.alpha = if (selected) 1f else 0.7f
        }
        val y = scroll.scrollY
        content.removeAllViews()
        val snapshot = Snapshot(this)
        when (tab) {
            TAB_SESSIONS -> renderSessions(snapshot)
            TAB_INDICES -> renderIndices(snapshot)
            else -> renderCalendar(snapshot)
        }
        renderWarnings()
        renderedMinute = snapshot.now.epochSecond / 60
        scroll.post { scroll.scrollTo(0, y) }
        tick()
    }

    private fun tick() {
        val now = Instant.now()
        val times = Times(this)
        clockView.text = "${times.clockWithSeconds(now)} · ${times.clockName}"
        otherClockView.text = if (prefs.brokerClock) {
            "Your phone: " + Times(this, broker = false).clockWithSeconds(now)
        } else {
            "MT5 broker: " + Times(this, broker = true).clockWithSeconds(now) + " (${BrokerClock.label(now)})"
        }
        if (prefs.isQuietNow()) {
            quietView.text = "🌙 Quiet hours until ${times.ofDay(prefs.quietEnd)} – alerts arrive silently"
            quietView.visibility = View.VISIBLE
        } else {
            quietView.visibility = View.GONE
        }
        stopAlarmButton.visibility = if (AlarmService.isRinging) View.VISIBLE else View.GONE
        // Countdowns are in whole minutes: redraw when the minute changes.
        if (now.epochSecond / 60 != renderedMinute && renderedMinute >= 0) render()
    }

    private fun renderWarnings() {
        val anyAlerts = FxSession.entries.any { prefs.sessionAlert(it, true) != AlertMode.OFF || prefs.sessionAlert(it, false) != AlertMode.OFF } ||
            (prefs.indicesEnabled && Markets.indices.any { i -> IndexAlert.entries.any { prefs.indexAlert(i.key, it) != AlertMode.OFF } }) ||
            Impact.entries.any { prefs.impactAlert(it) != AlertMode.OFF } || prefs.briefEnabled
        val warning = when {
            anyAlerts && !Notifier.notificationsAllowed(this) ->
                "Notifications are turned off, so alerts can't appear. Open ⚙ Settings → Phone setup guide."
            anyAlerts && !Scheduler.exactAlarmsAllowed(this) ->
                "Alerts may arrive late because exact alarms aren't allowed. Open ⚙ Settings → Phone setup guide."
            else -> null
        }
        warningView.text = warning.orEmpty()
        warningView.visibility = if (warning == null) View.GONE else View.VISIBLE
    }

    private fun section(text: String) = content.addView(label(text, 18f, bold = true, top = 18))

    private fun hint(text: String) = content.addView(label(text, 13f, alpha = 0.7f, top = 6))

    private fun coloured(vararg parts: Pair<String, Int?>): CharSequence {
        val b = SpannableStringBuilder()
        for ((text, color) in parts) {
            val start = b.length
            b.append(text)
            if (color != null) b.setSpan(ForegroundColorSpan(color), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    private fun card(): LinearLayout = column().apply {
        setPadding(0, dp(10), 0, dp(10))
    }

    private fun divider() = content.addView(View(this).apply { setBackgroundColor(textColor()); alpha = 0.1f },
        LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, dp(1)))

    private fun span(ms: Long) = Times.span(ms)

    // --- Sessions -------------------------------------------------------------------------

    private fun renderSessions(s: Snapshot) {
        val times = s.times
        val now = s.now
        val fx = forexWeek.state(now)
        content.addView(label(
            when {
                fx.open && fx.next != null -> "Forex market open · closes ${times.time(fx.next, now)} for the weekend"
                fx.next != null -> "Forex market closed for the weekend · opens ${times.time(fx.next, now)} (in ${span(fx.next.toEpochMilli() - now.toEpochMilli())})"
                else -> "Forex market"
            }, 14f, alpha = 0.85f, top = 4,
        ))

        // Today's timeline on the chosen clock.
        val dayStart = times.startOfDay(s.today)
        val dayEnd = dayStart.plus(Duration.ofHours(24))
        val dayMs = Duration.between(dayStart, dayEnd).toMillis().toFloat()
        fun fraction(t: Instant) = ((t.toEpochMilli() - dayStart.toEpochMilli()) / dayMs).coerceIn(0f, 1f)
        val todaySpans = s.sessions.associate { row ->
            row.session to row.venue.spansAround(now).filter { it.end.isAfter(dayStart) && it.start.isBefore(dayEnd) }
        }
        val timeline = TimelineView(this)
        timeline.bars = s.sessions.map { row ->
            TimelineView.Bar(row.session.label.substringBefore(" ("), row.session.colorHex.toInt(),
                todaySpans[row.session].orEmpty().map { fraction(it.start)..fraction(it.end) })
        }
        timeline.now = fraction(now)
        content.addView(label("Today, ${times.clockName}", 13f, alpha = 0.7f, top = 10))
        content.addView(timeline, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(4)
        })

        val overlaps = mutableListOf<String>()
        val rows = s.sessions
        for (i in rows.indices) for (j in i + 1 until rows.size) {
            for (a in todaySpans[rows[i].session].orEmpty()) for (b in todaySpans[rows[j].session].orEmpty()) {
                val start = maxOf(a.start, b.start)
                val end = minOf(a.end, b.end)
                if (start.isBefore(end)) {
                    overlaps += "${rows[i].session.label.substringBefore(" (")} + ${rows[j].session.label.substringBefore(" (")}: " +
                        "${times.clock(start)}–${times.clock(end)}"
                }
            }
        }
        if (overlaps.isNotEmpty()) hint("Overlaps today: " + overlaps.joinToString(" · "))

        section("Sessions")
        for (r in s.sessions) {
            divider()
            val box = card()
            val top = row()
            top.addView(label("■ ", 18f, color = r.session.colorHex.toInt()))
            top.addWeighted(label(r.session.label, 17f, bold = true))
            top.addView(bell("Open", prefs.sessionAlert(r.session, true)) { cycleSession(r.session, true) })
            top.addView(bell("Close", prefs.sessionAlert(r.session, false)) { cycleSession(r.session, false) })
            box.addView(top)
            box.addView(label(coloured(StateText.dot(r.state) + " " to StateText.color(r.state),
                StateText.describe(r.state, times, now).replaceFirstChar { it.uppercase() } to null), 15f))
            val open = prefs.sessionOpenMinute(r.session)
            val close = prefs.sessionCloseMinute(r.session)
            val localHours = "%02d:%02d–%02d:%02d %s time".format(open / 60, open % 60, close / 60, close % 60, r.session.zoneLabel())
            val todayLocal = todaySpans[r.session].orEmpty().firstOrNull()?.let { " = ${times.clock(it.start)}–${times.clock(it.end)} ${times.clockName}" }.orEmpty()
            box.addView(label(localHours + todayLocal, 13f, alpha = 0.7f))
            val sessionDay = now.atZone(r.session.zone).toLocalDate()
            BankHolidays.of(r.session.currency, sessionDay.year)[sessionDay]?.let {
                box.addView(label("🏖 ${r.session.currency} bank holiday today – $it (thin trading)", 13f, color = StateText.impactColor(Impact.HOLIDAY)))
            }
            content.addView(box)
        }
        hint("Tap a bell to choose what happens ${leadText(prefs.marketLead)} a session opens or closes: " +
            "🔕 nothing, 🔔 a notification, ⏰ an alarm. Hide sessions or change their hours in ⚙ Settings.")
    }

    private fun leadText(minutes: Int) = if (minutes == 0) "when" else "$minutes min before"

    private fun cycleSession(session: FxSession, opening: Boolean) {
        val mode = prefs.sessionAlert(session, opening).next()
        prefs.setSessionAlert(session, opening, mode)
        afterBellChange("${session.label} ${if (opening) "open" else "close"}", mode, prefs.marketLead)
    }

    private fun afterBellChange(what: String, mode: AlertMode, lead: Int) {
        render()
        Scheduler.update(this)
        if (mode != AlertMode.OFF && !Notifier.notificationsAllowed(this)) {
            toast("Notifications are turned off for this app. Please allow them first.")
            startActivity(Intent(this, SetupActivity::class.java))
            return
        }
        val whenText = if (lead == 0) "at the time" else "$lead min before"
        toast(when (mode) {
            AlertMode.OFF -> "$what: no alert"
            AlertMode.NOTIFY -> "$what: notification $whenText"
            AlertMode.ALARM -> if (prefs.alarmsEnabled) "$what: alarm $whenText" else
                "$what: alarm – but alarms are switched off in Settings, so you'll get a notification"
        })
    }

    // --- Indices --------------------------------------------------------------------------

    private fun renderIndices(s: Snapshot) {
        val times = s.times
        val now = s.now
        val cashOpen = s.indices.filter { it.cash.open }.map { it.index.key }
        val futuresOpen = s.indices.count { it.futures.open }
        content.addView(label("Cash open: " + cashOpen.joinToString(", ").ifEmpty { "none" }, 15f, bold = true, top = 4))
        content.addView(label("Futures trading: $futuresOpen of ${s.indices.size}", 15f))
        hint("● open   ◐ break   ○ shut. Futures are what your CFD's price follows outside cash hours. Tap an index for its hours and alerts.")

        for (r in s.indices) {
            divider()
            val index = r.index
            val box = card().apply {
                setBackgroundResource(android.R.drawable.list_selector_background)
                setOnClickListener {
                    if (!expanded.remove(index.key)) expanded += index.key
                    render()
                }
            }
            val top = row()
            top.addView(label(index.key, 17f, bold = true))
            top.addWeighted(label("  " + index.name, 13f, alpha = 0.7f))
            val modes = IndexAlert.entries.map { prefs.indexAlert(index.key, it) }
            val strongest = modes.maxOrNull() ?: AlertMode.OFF
            if (strongest != AlertMode.OFF) top.addView(label(strongest.icon, 16f))
            top.addView(label(if (index.key in expanded) "  ▲" else "  ▼", 13f, alpha = 0.5f))
            box.addView(top)
            box.addView(label(coloured(StateText.dot(r.cash) + " " to StateText.color(r.cash), "Cash " + StateText.describe(r.cash, times, now) to null), 14f))
            box.addView(label(coloured(StateText.dot(r.futures) + " " to StateText.color(r.futures), "Futures " + StateText.describe(r.futures, times, now) to null), 14f))

            // Holidays and early closes in the coming week.
            for (d in 0L..6L) {
                val day = s.today.plusDays(d)
                MarketNotes.forDay(day) { times.time(it, now) }.firstOrNull { it.index == index }?.let { note ->
                    val whenText = if (d == 0L) "Today" else if (d == 1L) "Tomorrow" else day.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() } + " " + day.dayOfMonth
                    box.addView(label("🏖 $whenText: ${note.text.substringAfter(": ")}", 13f, color = StateText.impactColor(Impact.HOLIDAY)))
                }
            }

            if (index.key in expanded) {
                box.addView(label("Cash market: ${index.cash.name}", 13f, bold = true, top = 8))
                box.addView(label(hoursLine(index.cash, now, times), 13f, alpha = 0.8f))
                box.addView(label("Futures: ${index.futures.name}", 13f, bold = true, top = 4))
                box.addView(label(hoursLine(index.futures, now, times), 13f, alpha = 0.8f))
                index.note?.let { box.addView(label(it, 13f, alpha = 0.7f, top = 4)) }
                box.addView(label("Alerts (${leadText(prefs.marketLead)}):", 13f, bold = true, top = 8))
                for (pair in IndexAlert.entries.chunked(2)) {
                    val line = row()
                    pair.forEach { alert ->
                        line.addWeighted(bell(alert.label, prefs.indexAlert(index.key, alert)) {
                            val mode = prefs.indexAlert(index.key, alert).next()
                            prefs.setIndexAlert(index.key, alert, mode)
                            afterBellChange("${index.key} ${alert.label.lowercase()}", mode, prefs.marketLead)
                        })
                    }
                    box.addView(line)
                }
            }
            content.addView(box)
        }
        hint("Hong Kong and Japan close for lunch. Holidays come from each exchange's published calendar; " +
            "Hong Kong's lunar holidays are built in to the end of 2027.")
    }

    /** "Today 14:30–21:00" – the sessions of the current (or next) trading day on the chosen clock. */
    private fun hoursLine(venue: Venue, now: Instant, times: Times): String {
        val day = venue.currentOrNextDay(now) ?: return "No sessions in the next two weeks"
        val spans = venue.sessionsFor(day)
        if (spans.isEmpty()) return "No sessions"
        val label = if (day == now.atZone(venue.zone).toLocalDate()) "Today" else day.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() }
        val ranges = spans.joinToString(", ") { "${times.time(it.start, now)}–${times.time(it.end, now)}" }
        val early = venue.special(day)?.takeIf { !it.closed }?.let { " (early close: ${it.name})" }.orEmpty()
        return "$label's session: $ranges ${times.clockName}$early"
    }

    // --- Calendar -------------------------------------------------------------------------

    private fun renderCalendar(s: Snapshot) {
        val times = s.times
        val now = s.now

        // Filters.
        val codes = Currency.entries.map { it.name }
        for (chunk in codes.chunked(5)) {
            val line = row()
            chunk.forEach { code -> line.addWeighted(toggle(code, prefs.currencyShown(code)) { prefs.setCurrencyShown(code, it) }) }
            content.addView(line)
        }
        val impacts = row()
        listOf(Impact.HIGH to "🔴 High", Impact.MEDIUM to "🟠 Med", Impact.LOW to "🟡 Low", Impact.HOLIDAY to "🏖 Hol").forEach { (impact, text) ->
            impacts.addWeighted(toggle(text, prefs.impactShown(impact)) { prefs.setImpactShown(impact, it) })
        }
        content.addView(impacts)
        content.addView(toggle("Also CNY and global items", prefs.showOther) { prefs.showOther = it })

        // Data status.
        val status = row().apply { setPadding(0, dp(6), 0, 0) }
        val fetched = CalendarStore.lastFetch(this)
        val error = CalendarStore.lastError(this)
        val statusText = when {
            CalendarStore.isRunning -> "Updating from ForexFactory…"
            fetched == 0L && error != null -> "Couldn't load ForexFactory's week: $error"
            fetched == 0L -> "Loading ForexFactory's week…"
            else -> "ForexFactory week updated ${times.time(Instant.ofEpochMilli(fetched), now)}" +
                (error?.let { "\nLast try failed: $it" } ?: "")
        }
        val mt5 = Mt5Store.week(this)
        val mt5Age = mt5?.let { now.toEpochMilli() - it.generated.toEpochMilli() }
        val mt5Text = when {
            mt5 == null -> "\nMT5 figures (NOK SEK SGD MXN ZAR): none received yet – open MT5 with SesCompanion on a chart"
            mt5Age!! > Mt5Store.STALE_MS -> "\nMT5 figures last saved ${times.time(mt5.generated, now)} – is MT5 open with SesCompanion?"
            else -> "\nMT5 figures (NOK SEK SGD MXN ZAR) saved ${times.time(mt5.generated, now)}"
        }
        status.addWeighted(label(statusText + mt5Text, 13f, alpha = 0.75f, color = if (error != null && fetched == 0L) getColor(R.color.problem) else null))
        status.addView(Button(this).apply {
            text = "Refresh"
            setOnClickListener {
                Mt5Store.refreshAsync(this@MainActivity, force = true) { runOnUiThread { render() } }
                val started = CalendarStore.refreshAsync(this@MainActivity, 0L) { err ->
                    toast(err ?: "Calendar updated")
                    render()
                }
                if (started) render() else toast("Updated a moment ago – try again in a couple of minutes")
            }
        })
        content.addView(status)

        val ffEvents = CalendarStore.ffEvents(this)
        val ffUntil = CalendarMerge.ffCoversUntil(ffEvents)
        val shown = s.calendar.filter { prefs.eventShown(it) }
        val byDay = shown.groupBy { e -> e.time?.let { times.date(it) } ?: e.date }
        var noDataHintShown = false
        for (d in 0L..13L) {
            val day = s.today.plusDays(d)
            val events = byDay[day].orEmpty()
            val notes = if (prefs.impactShown(Impact.HOLIDAY)) s.marketNotes(day) else emptyList()
            val beyondFf = ffUntil == null || day.isAfter(ffUntil)
            if (events.isEmpty() && notes.isEmpty() && !(d == 0L)) continue
            content.addView(label(times.dayHeader(day, now), 17f, bold = true, top = 16))
            if (beyondFf && !noDataHintShown && !Dates.isWeekend(day)) {
                noDataHintShown = true
                hint("ForexFactory publishes one week at a time (Sunday to Saturday). From here on only bank holidays, " +
                    "market closures and the built-in Norges Bank / Riksbank decisions are shown until the next week appears.")
            }
            notes.forEach { content.addView(label("🏛 ${it.text}", 13f, color = StateText.impactColor(Impact.HOLIDAY), top = 2)) }
            if (events.isEmpty() && notes.isEmpty()) hint("Nothing that passes your filters.")
            events.forEach { content.addView(eventRow(it, times, now)) }
        }
        hint("Times are ${times.clockName}. Tap a bell to set that release's alert (🔕 → 🔔 → ⏰); press and hold to go back " +
            "to the impact level's default in ⚙ Settings. ForexFactory doesn't cover NOK, SEK, SGD, MXN or ZAR, so their " +
            "main releases are built in from each official calendar (${BuiltInReleases.coverage()}), without forecasts or previous figures.")
    }

    private fun toggle(text: String, on: Boolean, onChange: (Boolean) -> Unit): TextView = TextView(this).apply {
        this.text = text
        textSize = 13f
        gravity = Gravity.CENTER
        minHeight = dp(40)
        setPadding(dp(4), 0, dp(4), 0)
        setTypeface(typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
        setTextColor(if (on) getColor(R.color.brand) else textColor())
        alpha = if (on) 1f else 0.45f
        setBackgroundResource(android.R.drawable.list_selector_background)
        setOnClickListener {
            onChange(!on)
            render()
            Scheduler.update(this@MainActivity)
        }
    }

    private fun eventRow(e: EconEvent, times: Times, now: Instant): View {
        val line = row().apply { setPadding(0, dp(4), 0, dp(4)) }
        val past = e.time != null && e.time.isBefore(now)
        line.addView(label(e.time?.let { times.clock(it) } ?: "All day", 13f).apply {
            minWidth = dp(64)
            fontFeatureSettings = "tnum"
        })
        line.addView(label("● ", 15f, color = StateText.impactColor(e.impact)))
        val middle = column()
        middle.addView(label(coloured("${e.currency}  " to null, e.title to null), 15f, bold = e.impact == Impact.HIGH))
        val numbers = listOfNotNull(
            e.actual.takeIf { it.isNotEmpty() }?.let { "Actual $it" },
            e.forecast.takeIf { it.isNotEmpty() }?.let { "Forecast $it" },
            e.previous.takeIf { it.isNotEmpty() }?.let { prev ->
                "Previous $prev" + (e.revised.takeIf { it.isNotEmpty() && it != prev }?.let { " (revised $it)" } ?: "")
            },
            when (e.source) {
                Source.CENTRAL_BANK -> "built in"
                Source.MT5 -> "MT5"
                else -> null
            },
        )
        if (numbers.isNotEmpty()) middle.addView(label(numbers.joinToString(" · "), 12f, alpha = 0.7f))
        line.addWeighted(middle)
        if (e.time != null && e.impact != Impact.HOLIDAY && !past) {
            val mode = prefs.eventAlert(e)
            line.addView(bell("", mode) {
                val nextMode = prefs.eventAlert(e).next()
                prefs.setEventAlert(e, nextMode)
                afterBellChange("${e.currency} ${e.title}", nextMode, prefs.newsLead)
            }.apply {
                if (!prefs.hasEventOverride(e)) alpha = if (mode == AlertMode.OFF) 0.3f else 0.6f
                setOnLongClickListener {
                    prefs.clearEventAlert(e)
                    render()
                    Scheduler.update(this@MainActivity)
                    toast("${e.currency} ${e.title}: back to the ${e.impact.label.lowercase()}-impact default (${prefs.eventAlert(e).word})")
                    true
                }
            })
        }
        if (past) line.alpha = 0.45f
        return line
    }
}
