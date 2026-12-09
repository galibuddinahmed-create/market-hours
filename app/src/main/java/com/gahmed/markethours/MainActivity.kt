package com.gahmed.markethours

import android.app.Activity
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.SpannableStringBuilder
import android.text.Spanned
import android.text.TextUtils
import android.text.style.ForegroundColorSpan
import android.text.style.StyleSpan
import android.view.GestureDetector
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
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
    private var appliedTheme: ThemeMode = ThemeMode.DARK
    private lateinit var clockView: TextView
    private lateinit var clockBadgeView: TextView
    private lateinit var otherClockView: TextView
    private lateinit var quietView: TextView
    private lateinit var warningView: TextView
    private lateinit var stopAlarmButton: TextView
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
        appliedTheme = applyAppTheme()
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
        if (prefs.themeMode != appliedTheme) {
            recreate()
            return
        }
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
        val root = column().apply {
            setBackgroundColor(themeColor(R.attr.mhBackground))
        }
        val header = column().apply {
            setBackgroundColor(themeColor(R.attr.mhSurface))
            setPadding(dp(16), dp(8), dp(16), dp(10))
            padSystemBarsTop()
        }

        val titleRow = row()
        titleRow.addWeighted(label(getString(R.string.app_name), 20f, bold = true))
        titleRow.addView(iconButton(R.drawable.ic_settings, "Settings") {
            startActivity(Intent(this@MainActivity, SettingsActivity::class.java))
        })
        header.addView(titleRow)

        val clockRow = row().apply { setPadding(0, dp(2), 0, 0) }
        clockView = label("", 24f, bold = true).apply {
            fontFeatureSettings = "tnum"
        }
        clockBadgeView = badge("", themeColor(R.attr.mhBrand), themeColor(R.attr.mhBrandSoft), themeColor(R.attr.mhBrandStroke), sizeSp = 11f)
        clockRow.addView(clockView)
        clockRow.addView(clockBadgeView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(8) })
        header.addView(clockRow)

        otherClockView = label("", 12.5f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
            fontFeatureSettings = "tnum"
        }
        header.addView(otherClockView)

        quietView = label("", 12.5f, color = themeColor(R.attr.mhTextSecondary)).apply {
            setPadding(dp(10), dp(7), dp(10), dp(7))
            background = roundedBg(themeColor(R.attr.mhSurfaceAlt), radiusDp = 10, strokeColor = themeColor(R.attr.mhBorder))
        }
        header.addView(quietView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        warningView = label("", 13f, color = themeColor(R.attr.mhProblem)).apply {
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rippleBg(themeColor(R.attr.mhProblemSoft), radiusDp = 10, strokeColor = themeColor(R.attr.mhProblemStroke))
            setOnClickListener { startActivity(Intent(this@MainActivity, SetupActivity::class.java)) }
        }
        header.addView(warningView, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        stopAlarmButton = pillButton("Stop alarm", danger = true) {
            AlarmService.stop(this@MainActivity)
        }
        header.addView(stopAlarmButton, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val tabsContainer = row().apply {
            setPadding(dp(3), dp(3), dp(3), dp(3))
            background = roundedBg(themeColor(R.attr.mhBackground), radiusDp = 12, strokeColor = themeColor(R.attr.mhBorder))
        }
        TAB_NAMES.forEachIndexed { i, name ->
            val view = TextView(this).apply {
                text = name
                textSize = 13.5f
                gravity = Gravity.CENTER
                minHeight = dp(38)
                setPadding(dp(8), dp(6), dp(8), dp(6))
                setOnClickListener { selectTab(i) }
            }
            tabViews += view
            tabsContainer.addWeighted(view)
        }
        header.addView(tabsContainer, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(10) })

        root.addView(header)
        root.addView(hairline())

        content = column().apply { setPadding(dp(16), dp(14), dp(16), dp(32)) }
        scroll = ScrollView(this).apply {
            clipToPadding = false
            padSystemBarsBottom()
            addView(content)
        }
        root.addView(scroll, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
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
            view.setTextColor(themeColor(if (selected) R.attr.mhBrand else R.attr.mhTextSecondary))
            view.background = if (selected) {
                roundedBg(themeColor(R.attr.mhSurface), radiusDp = 9, strokeColor = themeColor(R.attr.mhBorder))
            } else {
                rippleBg(Color.TRANSPARENT, radiusDp = 9)
            }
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
        clockView.text = times.clockWithSeconds(now)
        clockBadgeView.text = if (prefs.brokerClock) "Broker time" else "Your time"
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
                "Notifications are off, so alerts can't appear. Tap to open Phone setup."
            anyAlerts && !Scheduler.exactAlarmsAllowed(this) ->
                "Alerts may arrive late without exact alarm permission. Tap to open Phone setup."
            else -> null
        }
        warningView.text = warning.orEmpty()
        warningView.visibility = if (warning == null) View.GONE else View.VISIBLE
    }

    private fun hint(text: String) = content.addView(
        label(text, 12.5f, color = themeColor(R.attr.mhTextMuted), top = 8).apply {
            setLineSpacing(0f, 1.25f)
        }
    )

    private fun coloured(vararg parts: Pair<String, Int?>): CharSequence {
        val b = SpannableStringBuilder()
        for ((text, color) in parts) {
            val start = b.length
            b.append(text)
            if (color != null) b.setSpan(ForegroundColorSpan(color), start, b.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
        }
        return b
    }

    private fun flowChips(chips: List<View>): ViewGroup = object : ViewGroup(this) {
        private val hGap = dp(6)
        private val vGap = dp(6)

        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val maxWidth = (MeasureSpec.getSize(widthMeasureSpec) - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = 0
            var y = 0
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == GONE) continue
                measureChild(c, widthMeasureSpec, heightMeasureSpec)
                val cw = c.measuredWidth
                val ch = c.measuredHeight
                if (x > 0 && x + cw > maxWidth) {
                    x = 0
                    y += rowH + vGap
                    rowH = 0
                }
                x += cw + hGap
                rowH = maxOf(rowH, ch)
            }
            setMeasuredDimension(
                MeasureSpec.getSize(widthMeasureSpec),
                y + rowH + paddingTop + paddingBottom
            )
        }

        override fun onLayout(changed: Boolean, l: Int, t: Int, r: Int, b: Int) {
            val maxWidth = (r - l - paddingLeft - paddingRight).coerceAtLeast(0)
            var x = paddingLeft
            var y = paddingTop
            var rowH = 0
            for (i in 0 until childCount) {
                val c = getChildAt(i)
                if (c.visibility == GONE) continue
                val cw = c.measuredWidth
                val ch = c.measuredHeight
                if (x > paddingLeft && x - paddingLeft + cw > maxWidth) {
                    x = paddingLeft
                    y += rowH + vGap
                    rowH = 0
                }
                c.layout(x, y, x + cw, y + ch)
                x += cw + hGap
                rowH = maxOf(rowH, ch)
            }
        }
    }.apply {
        chips.forEach { addView(it) }
    }

    private fun span(ms: Long) = Times.span(ms)

    // --- Sessions -------------------------------------------------------------------------

    private fun renderSessions(s: Snapshot) {
        val times = s.times
        val now = s.now
        val fx = forexWeek.state(now)

        // Hero Market & Timeline Card.
        val hero = cardSurface(paddingH = 14, paddingV = 14)
        val heroTop = row()
        val fxBadge = if (fx.open) {
            badge("● FOREX OPEN", themeColor(R.attr.mhSuccess), themeColor(R.attr.mhSuccessSoft), themeColor(R.attr.mhSuccessStroke))
        } else {
            badge("○ WEEKEND CLOSE", themeColor(R.attr.mhWarning), themeColor(R.attr.mhWarningSoft), themeColor(R.attr.mhWarningStroke))
        }
        heroTop.addView(fxBadge)
        heroTop.addWeighted(label("Today · ${times.clockName}", 12f, color = themeColor(R.attr.mhTextMuted)).apply {
            gravity = Gravity.END
        })
        hero.addView(heroTop)

        val fxSummary = when {
            fx.open && fx.next != null -> "Closes ${times.time(fx.next, now)} for the weekend (in ${span(fx.next.toEpochMilli() - now.toEpochMilli())})"
            fx.next != null -> "Opens ${times.time(fx.next, now)} (in ${span(fx.next.toEpochMilli() - now.toEpochMilli())})"
            else -> "Sunday 17:00 – Friday 17:00 New York"
        }
        hero.addView(label(fxSummary, 13.5f, color = themeColor(R.attr.mhTextSecondary), top = 8).apply {
            fontFeatureSettings = "tnum"
        })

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
            TimelineView.Bar(
                row.session.label.substringBefore(" ("),
                row.session.colorHex.toInt(),
                todaySpans[row.session].orEmpty().map { fraction(it.start)..fraction(it.end) },
                open = row.state.open
            )
        }
        timeline.now = fraction(now)
        hero.addView(timeline, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { topMargin = dp(8) })

        val overlaps = mutableListOf<String>()
        val rows = s.sessions
        for (i in rows.indices) for (j in i + 1 until rows.size) {
            for (a in todaySpans[rows[i].session].orEmpty()) for (b in todaySpans[rows[j].session].orEmpty()) {
                val start = maxOf(a.start, b.start)
                val end = minOf(a.end, b.end)
                if (start.isBefore(end)) {
                    overlaps += "${rows[i].session.label.substringBefore(" (")} + ${rows[j].session.label.substringBefore(" (")} · " +
                        "${times.clock(start)}–${times.clock(end)}"
                }
            }
        }
        if (overlaps.isNotEmpty()) {
            hero.addView(hairline(verticalMarginDp = 10))
            hero.addView(label("OVERLAPS TODAY", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
                letterSpacing = 0.08f
                setPadding(0, 0, 0, dp(6))
            })
            val chips = overlaps.map { text ->
                label(text, 12f, color = themeColor(R.attr.mhTextSecondary)).apply {
                    fontFeatureSettings = "tnum"
                    setPadding(dp(10), dp(5), dp(10), dp(5))
                    background = roundedBg(themeColor(R.attr.mhSurfaceAlt), radiusDp = 8, strokeColor = themeColor(R.attr.mhBorder))
                }
            }
            hero.addView(flowChips(chips))
        }
        content.addView(hero)

        content.addView(sectionHeader("Sessions"))
        for (r in s.sessions) {
            val box = cardSurface(
                paddingH = 14,
                paddingV = 12,
                stroke = themeColor(if (r.state.open) R.attr.mhSuccessStroke else R.attr.mhBorder)
            )
            val container = row().apply { gravity = Gravity.TOP }
            val accentBar = View(this).apply {
                background = roundedBg(r.session.colorHex.toInt(), radiusDp = 4)
            }
            container.addView(accentBar, LinearLayout.LayoutParams(dp(4), LinearLayout.LayoutParams.MATCH_PARENT).apply {
                rightMargin = dp(12)
            })

            val body = column()
            val top = row()
            top.addWeighted(label(r.session.label, 16f, bold = true))
            val statusBadge = when {
                r.state.open -> badge("OPEN", themeColor(R.attr.mhSuccess), themeColor(R.attr.mhSuccessSoft), themeColor(R.attr.mhSuccessStroke))
                r.state.onBreak -> badge("BREAK", themeColor(R.attr.mhWarning), themeColor(R.attr.mhWarningSoft), themeColor(R.attr.mhWarningStroke))
                else -> badge("SHUT", themeColor(R.attr.mhTextMuted), themeColor(R.attr.mhSurfaceAlt), themeColor(R.attr.mhBorder))
            }
            top.addView(statusBadge)
            body.addView(top)

            body.addView(label(StateText.describe(r.state, times, now).replaceFirstChar { it.uppercase() }, 14f, top = 4).apply {
                fontFeatureSettings = "tnum"
            })

            val open = prefs.sessionOpenMinute(r.session)
            val close = prefs.sessionCloseMinute(r.session)
            val localHours = "%02d:%02d–%02d:%02d %s".format(open / 60, open % 60, close / 60, close % 60, r.session.zoneLabel())
            val todayLocal = todaySpans[r.session].orEmpty().firstOrNull()?.let { " · ${times.clock(it.start)}–${times.clock(it.end)} ${times.clockName}" }.orEmpty()
            body.addView(label(localHours + todayLocal, 12.5f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
                fontFeatureSettings = "tnum"
            })

            val sessionDay = now.atZone(r.session.zone).toLocalDate()
            BankHolidays.of(r.session.currency, sessionDay.year)[sessionDay]?.let {
                body.addView(label("🏖 ${r.session.currency} bank holiday today – $it (thin trading)", 12.5f, color = themeColor(R.attr.mhHoliday)).apply {
                    setPadding(dp(10), dp(6), dp(10), dp(6))
                    background = roundedBg(themeColor(R.attr.mhHolidaySoft), radiusDp = 10, strokeColor = themeColor(R.attr.mhHolidayStroke))
                }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    topMargin = dp(8)
                })
            }

            val bells = row()
            val openBell = bell("Open", prefs.sessionAlert(r.session, true)) { cycleSession(r.session, true) }
            val closeBell = bell("Close", prefs.sessionAlert(r.session, false)) { cycleSession(r.session, false) }
            bells.addView(openBell, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                rightMargin = dp(8)
            })
            bells.addWeighted(closeBell)
            body.addView(bells, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = dp(10)
            })

            container.addWeighted(body)
            box.addView(container)
            content.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(10)
            })
        }
        hint("Tap a bell to choose what happens ${leadText(prefs.marketLead)} a session opens or closes: " +
            "🔕 nothing, 🔔 notification, ⏰ alarm. Hide sessions or change their hours in Settings.")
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
        val futuresShut = s.indices.size - futuresOpen

        // 2-Card Summary Strip.
        val summaryRow = row().apply { gravity = Gravity.TOP }
        val cashCard = cardSurface(paddingH = 14, paddingV = 12)
        cashCard.addView(label("CASH OPEN", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
            letterSpacing = 0.08f
        })
        cashCard.addView(label("${cashOpen.size} / ${s.indices.size}", 22f, bold = true,
            color = themeColor(if (cashOpen.isNotEmpty()) R.attr.mhSuccess else R.attr.mhTextPrimary), top = 4).apply {
            fontFeatureSettings = "tnum"
        })
        cashCard.addView(label(cashOpen.joinToString(", ").ifEmpty { "None open" }, 12f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
            minLines = 2
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })

        val futuresCard = cardSurface(paddingH = 14, paddingV = 12)
        futuresCard.addView(label("FUTURES", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
            letterSpacing = 0.08f
        })
        futuresCard.addView(label("$futuresOpen / ${s.indices.size}", 22f, bold = true,
            color = themeColor(if (futuresOpen > 0) R.attr.mhBrand else R.attr.mhTextPrimary), top = 4).apply {
            fontFeatureSettings = "tnum"
        })
        futuresCard.addView(label(if (futuresShut == 0) "All markets trading" else "$futuresShut shut", 12f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
            minLines = 2
            maxLines = 2
        })

        summaryRow.addView(cashCard, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
            rightMargin = dp(10)
        })
        summaryRow.addWeighted(futuresCard)
        content.addView(summaryRow)

        hint("● Open   ◐ Break   ○ Shut · Futures drive CFD prices outside cash hours. Tap an index for hours & alerts.")
        content.addView(sectionHeader("Markets", topDp = 14))

        for (r in s.indices) {
            val index = r.index
            val isExpanded = index.key in expanded
            val box = cardSurface(
                paddingH = 14,
                paddingV = 12,
                stroke = themeColor(if (isExpanded) R.attr.mhBrandStroke else R.attr.mhBorder),
                clickable = true
            ).apply {
                setOnClickListener {
                    if (!expanded.remove(index.key)) expanded += index.key
                    render()
                }
            }
            val top = row()
            val tickerBadge = if (r.cash.open) {
                badge(index.key, themeColor(R.attr.mhSuccess), themeColor(R.attr.mhSuccessSoft), themeColor(R.attr.mhSuccessStroke), sizeSp = 12.5f)
            } else {
                badge(index.key, themeColor(R.attr.mhTextPrimary), themeColor(R.attr.mhSurfaceAlt), themeColor(R.attr.mhBorder), sizeSp = 12.5f)
            }
            top.addView(tickerBadge)
            top.addWeighted(label(index.name, 14f, color = themeColor(R.attr.mhTextSecondary)).apply {
                setPadding(dp(8), 0, dp(6), 0)
            })
            val modes = IndexAlert.entries.map { prefs.indexAlert(index.key, it) }
            val strongest = modes.maxOrNull() ?: AlertMode.OFF
            if (strongest != AlertMode.OFF) {
                top.addView(badge(
                    strongest.icon,
                    themeColor(if (strongest == AlertMode.ALARM) R.attr.mhWarning else R.attr.mhBrand),
                    themeColor(if (strongest == AlertMode.ALARM) R.attr.mhWarningSoft else R.attr.mhBrandSoft),
                    themeColor(if (strongest == AlertMode.ALARM) R.attr.mhWarningStroke else R.attr.mhBrandStroke),
                    sizeSp = 12f
                ), LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    rightMargin = dp(6)
                })
            }
            top.addView(ImageView(this).apply {
                setImageResource(if (isExpanded) R.drawable.ic_chevron_up else R.drawable.ic_chevron_down)
                imageTintList = ColorStateList.valueOf(themeColor(R.attr.mhTextMuted))
            }, LinearLayout.LayoutParams(dp(18), dp(18)))
            box.addView(top)

            box.addView(venueLine("CASH", r.cash, times, now), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) })
            box.addView(venueLine("FUTURES", r.futures, times, now), LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(4) })

            // Holidays and early closes in the coming week.
            for (d in 0L..6L) {
                val day = s.today.plusDays(d)
                MarketNotes.forDay(day) { times.time(it, now) }.firstOrNull { it.index == index }?.let { note ->
                    val whenText = if (d == 0L) "Today" else if (d == 1L) "Tomorrow" else day.dayOfWeek.name.take(3).lowercase().replaceFirstChar { it.uppercase() } + " " + day.dayOfMonth
                    box.addView(label("🏖 $whenText: ${note.text.substringAfter(": ")}", 12.5f, color = themeColor(R.attr.mhHoliday)).apply {
                        setPadding(dp(10), dp(6), dp(10), dp(6))
                        background = roundedBg(themeColor(R.attr.mhHolidaySoft), radiusDp = 10, strokeColor = themeColor(R.attr.mhHolidayStroke))
                    }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    })
                }
            }

            if (isExpanded) {
                box.addView(hairline(verticalMarginDp = 10))
                val infoBox = cardSurface(paddingH = 12, paddingV = 10, radiusDp = 12, fill = themeColor(R.attr.mhSurfaceAlt))
                infoBox.addView(label("Cash market · ${index.cash.name}", 12.5f, bold = true))
                infoBox.addView(label(hoursLine(index.cash, now, times), 12.5f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
                    fontFeatureSettings = "tnum"
                })
                infoBox.addView(label("Futures · ${index.futures.name}", 12.5f, bold = true, top = 8))
                infoBox.addView(label(hoursLine(index.futures, now, times), 12.5f, color = themeColor(R.attr.mhTextSecondary), top = 2).apply {
                    fontFeatureSettings = "tnum"
                })
                index.note?.let {
                    infoBox.addView(label(it, 12f, color = themeColor(R.attr.mhTextMuted), top = 6).apply {
                        setLineSpacing(0f, 1.2f)
                    })
                }
                box.addView(infoBox)

                box.addView(label("ALERTS (${leadText(prefs.marketLead).uppercase()})", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted), top = 10).apply {
                    letterSpacing = 0.08f
                })
                for (pair in IndexAlert.entries.chunked(2)) {
                    val line = row()
                    pair.forEachIndexed { idx, alert ->
                        val bellView = bell(alert.label, prefs.indexAlert(index.key, alert)) {
                            val mode = prefs.indexAlert(index.key, alert).next()
                            prefs.setIndexAlert(index.key, alert, mode)
                            afterBellChange("${index.key} ${alert.label.lowercase()}", mode, prefs.marketLead)
                        }
                        line.addView(bellView, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                            if (idx == 0 && pair.size > 1) rightMargin = dp(8)
                        })
                    }
                    box.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                        topMargin = dp(8)
                    })
                }
            }
            content.addView(box, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })
        }
        hint("Hong Kong and Japan close for lunch. Holidays come from each exchange's published calendar; " +
            "Hong Kong's lunar holidays are built in to the end of 2027.")
    }

    private fun venueLine(tag: String, state: VenueState, times: Times, now: Instant): View = row().apply {
        addView(label(tag, 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
            letterSpacing = 0.05f
            layoutParams = LinearLayout.LayoutParams(dp(60), LinearLayout.LayoutParams.WRAP_CONTENT)
        })
        addWeighted(label(coloured(
            StateText.dot(state) + "  " to StateText.color(state),
            StateText.describe(state, times, now).replaceFirstChar { it.uppercase() } to null
        ), 13.5f).apply {
            fontFeatureSettings = "tnum"
        })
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

        // Filters Card.
        val filterCard = cardSurface(paddingH = 14, paddingV = 12)
        filterCard.addView(label("CURRENCIES", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
            letterSpacing = 0.08f
            setPadding(0, 0, 0, dp(6))
        })
        val codes = Currency.entries.map { it.name }
        for (chunk in codes.chunked(5)) {
            val line = row()
            for (i in 0 until 5) {
                val code = chunk.getOrNull(i)
                val child = if (code != null) {
                    filterChip(code, prefs.currencyShown(code)) { prefs.setCurrencyShown(code, it) }
                } else {
                    View(this).apply { visibility = View.INVISIBLE }
                }
                line.addView(child, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (i < 4) rightMargin = dp(6)
                })
            }
            filterCard.addView(line, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(6)
            })
        }

        filterCard.addView(label("IMPACT", 10.5f, bold = true, color = themeColor(R.attr.mhTextMuted)).apply {
            letterSpacing = 0.08f
            setPadding(0, dp(4), 0, dp(6))
        })
        val impactsRow = row()
        val impactSpecs = listOf(
            Triple(Impact.HIGH, "● High", Triple(R.attr.mhProblem, R.attr.mhProblemSoft, R.attr.mhProblemStroke)),
            Triple(Impact.MEDIUM, "● Med", Triple(R.attr.mhWarning, R.attr.mhWarningSoft, R.attr.mhWarningStroke)),
            Triple(Impact.LOW, "● Low", Triple(R.attr.mhTextPrimary, R.attr.mhSurfaceAlt, R.attr.mhBorder)),
            Triple(Impact.HOLIDAY, "🏖 Hol", Triple(R.attr.mhHoliday, R.attr.mhHolidaySoft, R.attr.mhHolidayStroke)),
        )
        impactSpecs.forEachIndexed { idx, (impact, text, colors) ->
            val chip = filterChip(text, prefs.impactShown(impact), colors.first, colors.second, colors.third) {
                prefs.setImpactShown(impact, it)
            }
            impactsRow.addView(chip, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                if (idx < impactSpecs.lastIndex) rightMargin = dp(6)
            })
        }
        filterCard.addView(impactsRow)

        val otherChip = filterChip("Also CNY & global items", prefs.showOther) { prefs.showOther = it }
        filterCard.addView(otherChip, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(8)
        })
        content.addView(filterCard)

        // Sync Status Card.
        val statusCard = cardSurface(paddingH = 14, paddingV = 12)
        val status = row()
        val fetched = CalendarStore.lastFetch(this)
        val error = CalendarStore.lastError(this)
        val statusText = when {
            CalendarStore.isRunning -> "Updating from ForexFactory…"
            fetched == 0L && error != null -> "Couldn't load ForexFactory's week: $error"
            fetched == 0L -> "Loading ForexFactory's week…"
            else -> "ForexFactory updated ${times.time(Instant.ofEpochMilli(fetched), now)}" +
                (error?.let { "\nLast try failed: $it" } ?: "")
        }
        val mt5 = Mt5Store.week(this)
        val mt5Age = mt5?.let { now.toEpochMilli() - it.generated.toEpochMilli() }
        val mt5Text = when {
            mt5 == null -> "\nMT5 (NOK SEK SGD MXN ZAR): none yet – open MT5 with SesCompanion"
            mt5Age!! > Mt5Store.STALE_MS -> "\nMT5 saved ${times.time(mt5.generated, now)} – is MT5 open with SesCompanion?"
            else -> "\nMT5 (NOK SEK SGD MXN ZAR) saved ${times.time(mt5.generated, now)}"
        }
        status.addWeighted(label(statusText + mt5Text, 12.5f,
            color = themeColor(if (error != null && fetched == 0L) R.attr.mhProblem else R.attr.mhTextSecondary)).apply {
            setLineSpacing(0f, 1.2f)
        })
        val refreshBtn = pillButton("Refresh", compact = true, iconRes = R.drawable.ic_refresh) {
            Mt5Store.refreshAsync(this@MainActivity, force = true) { runOnUiThread { render() } }
            val started = CalendarStore.refreshAsync(this@MainActivity, 0L) { err ->
                toast(err ?: "Calendar updated")
                render()
            }
            if (started) render() else toast("Updated a moment ago – try again in a couple of minutes")
        }
        status.addView(refreshBtn, LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT
        ).apply { leftMargin = dp(10) })
        statusCard.addView(status)
        content.addView(statusCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(10)
        })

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
            if (events.isEmpty() && notes.isEmpty() && d != 0L) continue

            val dayRow = row().apply {
                setPadding(dp(4), dp(18), dp(4), dp(8))
            }
            dayRow.addWeighted(label(times.dayHeader(day, now), 15.5f, bold = true))
            val totalItems = events.size + notes.size
            if (totalItems > 0) {
                dayRow.addView(badge(
                    if (totalItems == 1) "1 item" else "$totalItems items",
                    themeColor(R.attr.mhTextMuted),
                    themeColor(R.attr.mhSurfaceAlt),
                    themeColor(R.attr.mhBorder)
                ))
            }
            content.addView(dayRow)

            if (beyondFf && !noDataHintShown && !Dates.isWeekend(day)) {
                noDataHintShown = true
                val ffBox = cardSurface(paddingH = 12, paddingV = 10, radiusDp = 12, fill = themeColor(R.attr.mhSurfaceAlt))
                ffBox.addView(label("ForexFactory publishes one week at a time (Sunday to Saturday). From here on only bank holidays, " +
                    "market closures and built-in central bank decisions are shown until the next week appears.", 12f, color = themeColor(R.attr.mhTextSecondary)).apply {
                    setLineSpacing(0f, 1.2f)
                })
                content.addView(ffBox, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                })
            }

            if (notes.isNotEmpty()) {
                val notesCard = cardSurface(paddingH = 12, paddingV = 10, radiusDp = 12,
                    fill = themeColor(R.attr.mhHolidaySoft), stroke = themeColor(R.attr.mhHolidayStroke))
                notes.forEachIndexed { idx, note ->
                    notesCard.addView(label("🏛 ${note.text}", 12.5f, color = themeColor(R.attr.mhHoliday), top = if (idx > 0) 4 else 0))
                }
                content.addView(notesCard, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                    bottomMargin = dp(8)
                })
            }

            if (events.isEmpty() && notes.isEmpty()) {
                val emptyCard = cardSurface(paddingH = 14, paddingV = 12)
                emptyCard.addView(label("Nothing that passes your filters.", 13.5f, color = themeColor(R.attr.mhTextMuted)))
                content.addView(emptyCard)
            } else if (events.isNotEmpty()) {
                val dayCard = cardSurface(paddingH = 14, paddingV = 4)
                events.forEachIndexed { idx, ev ->
                    if (idx > 0) dayCard.addView(hairline())
                    dayCard.addView(eventRow(ev, times, now))
                }
                content.addView(dayCard)
            }
        }
        hint("Times are ${times.clockName}. Tap a bell to set a release's alert (🔕 → 🔔 → ⏰); press and hold to return " +
            "to its impact default in Settings. Built-in releases cover NOK, SEK, SGD, MXN and ZAR (${BuiltInReleases.coverage()}).")
    }

    private fun filterChip(
        text: String,
        on: Boolean,
        activeFg: Int = R.attr.mhBrand,
        activeBg: Int = R.attr.mhBrandSoft,
        activeStroke: Int = R.attr.mhBrandStroke,
        onChange: (Boolean) -> Unit,
    ): TextView = TextView(this).apply {
        this.text = text
        textSize = 12.5f
        gravity = Gravity.CENTER
        minHeight = dp(34)
        setPadding(dp(6), dp(6), dp(6), dp(6))
        setTypeface(typeface, if (on) Typeface.BOLD else Typeface.NORMAL)
        if (on) {
            setTextColor(themeColor(activeFg))
            background = rippleBg(themeColor(activeBg), radiusDp = 10, strokeColor = themeColor(activeStroke))
        } else {
            setTextColor(themeColor(R.attr.mhTextMuted))
            background = rippleBg(themeColor(R.attr.mhSurfaceAlt), radiusDp = 10, strokeColor = themeColor(R.attr.mhBorder))
        }
        setOnClickListener {
            onChange(!on)
            render()
            Scheduler.update(this@MainActivity)
        }
    }

    private fun eventRow(e: EconEvent, times: Times, now: Instant): View {
        val line = row().apply { setPadding(0, dp(10), 0, dp(10)) }
        val past = e.time != null && e.time.isBefore(now)
        line.addView(label(e.time?.let { times.clock(it) } ?: "All day", 13f, bold = !past,
            color = themeColor(R.attr.mhTextSecondary)).apply {
            minWidth = dp(54)
            fontFeatureSettings = "tnum"
        })

        val impactBar = View(this).apply {
            background = roundedBg(StateText.impactColor(e.impact), radiusDp = 3)
        }
        line.addView(impactBar, LinearLayout.LayoutParams(dp(4), dp(32)).apply {
            rightMargin = dp(10)
        })

        val middle = column()
        val titleRow = row()
        titleRow.addView(badge(e.currency, themeColor(R.attr.mhTextPrimary), themeColor(R.attr.mhSurfaceAlt), themeColor(R.attr.mhBorder), sizeSp = 10.5f))
        titleRow.addWeighted(label(e.title, 14.5f, bold = e.impact == Impact.HIGH).apply {
            setPadding(dp(8), 0, dp(6), 0)
        })
        middle.addView(titleRow)

        val detailParts = mutableListOf<Pair<String, Int?>>()
        if (e.actual.isNotEmpty()) {
            detailParts += ("Actual ${e.actual}" to themeColor(R.attr.mhBrand))
        }
        if (e.forecast.isNotEmpty()) {
            if (detailParts.isNotEmpty()) detailParts += (" · " to themeColor(R.attr.mhTextMuted))
            detailParts += ("Forecast ${e.forecast}" to themeColor(R.attr.mhTextMuted))
        }
        if (e.previous.isNotEmpty()) {
            if (detailParts.isNotEmpty()) detailParts += (" · " to themeColor(R.attr.mhTextMuted))
            val prevText = "Prev ${e.previous}" + (e.revised.takeIf { it.isNotEmpty() && it != e.previous }?.let { " (rev $it)" } ?: "")
            detailParts += (prevText to themeColor(R.attr.mhTextMuted))
        }
        val sourceTag = when (e.source) {
            Source.CENTRAL_BANK -> "Built in"
            Source.MT5 -> "MT5"
            else -> null
        }
        if (sourceTag != null) {
            if (detailParts.isNotEmpty()) detailParts += (" · " to themeColor(R.attr.mhTextMuted))
            detailParts += (sourceTag to themeColor(R.attr.mhTextMuted))
        }
        if (detailParts.isNotEmpty()) {
            val detailBuilder = SpannableStringBuilder()
            detailParts.forEachIndexed { idx, (txt, col) ->
                val start = detailBuilder.length
                detailBuilder.append(txt)
                if (col != null) detailBuilder.setSpan(ForegroundColorSpan(col), start, detailBuilder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
                if (idx == 0 && e.actual.isNotEmpty()) detailBuilder.setSpan(StyleSpan(Typeface.BOLD), start, detailBuilder.length, Spanned.SPAN_EXCLUSIVE_EXCLUSIVE)
            }
            middle.addView(label(detailBuilder, 12f, top = 4).apply {
                fontFeatureSettings = "tnum"
            })
        }

        line.addWeighted(middle)
        if (e.time != null && e.impact != Impact.HOLIDAY && !past) {
            val mode = prefs.eventAlert(e)
            val inherited = !prefs.hasEventOverride(e)
            line.addView(bell("", mode, inherited = inherited) {
                val nextMode = prefs.eventAlert(e).next()
                prefs.setEventAlert(e, nextMode)
                afterBellChange("${e.currency} ${e.title}", nextMode, prefs.newsLead)
            }.apply {
                setOnLongClickListener {
                    prefs.clearEventAlert(e)
                    render()
                    Scheduler.update(this@MainActivity)
                    toast("${e.currency} ${e.title}: back to the ${e.impact.label.lowercase()}-impact default (${prefs.eventAlert(e).word})")
                    true
                }
            }, LinearLayout.LayoutParams(LinearLayout.LayoutParams.WRAP_CONTENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                leftMargin = dp(8)
            })
        }
        if (past) line.alpha = 0.45f
        return line
    }
}
