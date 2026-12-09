package com.gahmed.markethours

import android.content.Context
import android.content.SharedPreferences
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime

/** App colour theme. Defaults to Dark. */
enum class ThemeMode(val label: String) {
    DARK("Dark"),
    LIGHT("Light"),
    SYSTEM("Follow phone's dark mode"),
}

/** 🔕 nothing → 🔔 a notification → ⏰ an alarm. */
enum class AlertMode(val icon: String, val word: String) {
    OFF("🔕", "no alert"),
    NOTIFY("🔔", "notification"),
    ALARM("⏰", "alarm");

    fun next(): AlertMode = entries[(ordinal + 1) % entries.size]
}

/** The four alerts each index can have. */
enum class IndexAlert(val label: String, val cash: Boolean, val opening: Boolean) {
    CASH_OPEN("Cash open", true, true),
    CASH_CLOSE("Cash close", true, false),
    FUTURES_OPEN("Futures open", false, true),
    FUTURES_CLOSE("Futures close", false, false),
}

/** Everything the app remembers between launches. */
class Prefs(context: Context) : AlertConfig {

    val sp: SharedPreferences =
        context.applicationContext.getSharedPreferences("market_hours", Context.MODE_PRIVATE)

    private fun mode(key: String, default: AlertMode): AlertMode =
        AlertMode.entries.getOrElse(sp.getInt(key, default.ordinal)) { default }

    private fun setMode(key: String, mode: AlertMode) = sp.edit().putInt(key, mode.ordinal).apply()

    // --- Display --------------------------------------------------------------------------

    var themeMode: ThemeMode
        get() = ThemeMode.entries.getOrElse(sp.getInt("theme_mode", ThemeMode.DARK.ordinal)) { ThemeMode.DARK }
        set(value) = sp.edit().putInt("theme_mode", value.ordinal).apply()

    /** Show times on the MT5 broker clock (New York close) instead of the phone's. */
    var brokerClock: Boolean
        get() = sp.getBoolean("broker_clock", false)
        set(value) = sp.edit().putBoolean("broker_clock", value).apply()

    /** The Indices tab, and index lines in the widget, notification, calendar and summary. Off pauses index alerts. */
    override var indicesEnabled: Boolean
        get() = sp.getBoolean("indices_enabled", true)
        set(value) = sp.edit().putBoolean("indices_enabled", value).apply()

    var lastTab: Int
        get() = sp.getInt("last_tab", 0)
        set(value) = sp.edit().putInt("last_tab", value).apply()

    // --- Forex sessions -------------------------------------------------------------------

    fun sessionShown(session: FxSession): Boolean = sp.getBoolean("sess_show_${session.name}", true)
    fun setSessionShown(session: FxSession, shown: Boolean) = sp.edit().putBoolean("sess_show_${session.name}", shown).apply()

    fun sessionOpenMinute(session: FxSession): Int = sp.getInt("sess_open_${session.name}", session.defaultOpen)
    fun sessionCloseMinute(session: FxSession): Int = sp.getInt("sess_close_${session.name}", session.defaultClose)
    fun setSessionHours(session: FxSession, open: Int, close: Int) =
        sp.edit().putInt("sess_open_${session.name}", open).putInt("sess_close_${session.name}", close).apply()

    fun resetSessionHours(session: FxSession) =
        sp.edit().remove("sess_open_${session.name}").remove("sess_close_${session.name}").apply()

    override fun sessionVenue(session: FxSession): Venue = session.venue(sessionOpenMinute(session), sessionCloseMinute(session))

    override fun shownSessions(): List<FxSession> = FxSession.entries.filter { sessionShown(it) }

    override fun sessionAlert(session: FxSession, opening: Boolean): AlertMode {
        val default = if (opening && (session == FxSession.LONDON || session == FxSession.NEW_YORK)) AlertMode.NOTIFY else AlertMode.OFF
        return mode("sess_alert_${session.name}_${if (opening) "open" else "close"}", default)
    }

    fun setSessionAlert(session: FxSession, opening: Boolean, mode: AlertMode) =
        setMode("sess_alert_${session.name}_${if (opening) "open" else "close"}", mode)

    // --- Indices --------------------------------------------------------------------------

    override fun indexAlert(key: String, alert: IndexAlert): AlertMode = mode("idx_${key}_${alert.name}", AlertMode.OFF)
    fun setIndexAlert(key: String, alert: IndexAlert, mode: AlertMode) = setMode("idx_${key}_${alert.name}", mode)

    // --- Economic calendar ----------------------------------------------------------------

    fun impactAlert(impact: Impact): AlertMode =
        mode("impact_alert_${impact.name}", if (impact == Impact.HIGH) AlertMode.NOTIFY else AlertMode.OFF)

    fun setImpactAlert(impact: Impact, mode: AlertMode) = setMode("impact_alert_${impact.name}", mode)

    /** A bell set on one event replaces its impact level's default. */
    override fun eventAlert(event: EconEvent): AlertMode {
        val stored = sp.getInt("evt_${event.key}", -1)
        if (stored in AlertMode.entries.indices) return AlertMode.entries[stored]
        return when (event.impact) {
            Impact.HIGH, Impact.MEDIUM, Impact.LOW -> impactAlert(event.impact)
            else -> AlertMode.OFF
        }
    }

    fun hasEventOverride(event: EconEvent): Boolean = sp.contains("evt_${event.key}")

    fun setEventAlert(event: EconEvent, mode: AlertMode) = sp.edit().putInt("evt_${event.key}", mode.ordinal).apply()

    fun clearEventAlert(event: EconEvent) = sp.edit().remove("evt_${event.key}").apply()

    /** Forgets per-event bells for events more than a week old. */
    fun pruneEventAlerts(today: LocalDate) {
        val cutoff = today.minusDays(7)
        val editor = sp.edit()
        sp.all.keys.filter { it.startsWith("evt_") }.forEach { key ->
            val date = key.substringAfterLast('|')
            val parsed = try { LocalDate.parse(date) } catch (e: Exception) { null }
            if (parsed == null || parsed.isBefore(cutoff)) editor.remove(key)
        }
        editor.apply()
    }

    fun currencyShown(code: String): Boolean = sp.getBoolean("ccy_$code", true)
    fun setCurrencyShown(code: String, shown: Boolean) = sp.edit().putBoolean("ccy_$code", shown).apply()

    /** CNY and "All" (global) items from ForexFactory. */
    var showOther: Boolean
        get() = sp.getBoolean("show_other", false)
        set(value) = sp.edit().putBoolean("show_other", value).apply()

    fun impactShown(impact: Impact): Boolean = sp.getBoolean("impact_show_${impact.name}", impact != Impact.LOW && impact != Impact.NONE)
    fun setImpactShown(impact: Impact, shown: Boolean) = sp.edit().putBoolean("impact_show_${impact.name}", shown).apply()

    /** Whether an event passes the calendar's currency filter (alerts use the same filter). */
    override fun currencyPasses(event: EconEvent): Boolean =
        if (event.isTracked) currencyShown(event.currency) else showOther

    fun eventShown(event: EconEvent): Boolean = currencyPasses(event) && impactShown(event.impact)

    // --- Alert timing ---------------------------------------------------------------------

    /** Minutes before a session or index opens or closes. */
    override var marketLead: Int
        get() = sp.getInt("market_lead", 5)
        set(value) = sp.edit().putInt("market_lead", value).apply()

    /** Minutes before a news release. */
    override var newsLead: Int
        get() = sp.getInt("news_lead", 5)
        set(value) = sp.edit().putInt("news_lead", value).apply()

    var alarmsEnabled: Boolean
        get() = sp.getBoolean("alarms_enabled", true)
        set(value) = sp.edit().putBoolean("alarms_enabled", value).apply()

    var quietEnabled: Boolean
        get() = sp.getBoolean("quiet_enabled", true)
        set(value) = sp.edit().putBoolean("quiet_enabled", value).apply()

    /** Minutes after midnight, on the phone's clock. */
    var quietStart: Int
        get() = sp.getInt("quiet_start", 22 * 60)
        set(value) = sp.edit().putInt("quiet_start", value).apply()

    var quietEnd: Int
        get() = sp.getInt("quiet_end", 7 * 60)
        set(value) = sp.edit().putInt("quiet_end", value).apply()

    fun isQuietNow(now: LocalTime = LocalTime.now()): Boolean =
        quietEnabled && AlertPlan.inQuietHours(quietStart, quietEnd, now)

    // --- Morning summary ------------------------------------------------------------------

    override var briefEnabled: Boolean
        get() = sp.getBoolean("brief_enabled", true)
        set(value) = sp.edit().putBoolean("brief_enabled", value).apply()

    /** Minutes after midnight, on the phone's clock. */
    override var briefMinute: Int
        get() = sp.getInt("brief_minute", 7 * 60)
        set(value) = sp.edit().putInt("brief_minute", value).apply()

    var briefNews: Boolean
        get() = sp.getBoolean("brief_news", true)
        set(value) = sp.edit().putBoolean("brief_news", value).apply()

    // --- Displays outside the app ---------------------------------------------------------

    var ongoingEnabled: Boolean
        get() = sp.getBoolean("ongoing_enabled", true)
        set(value) = sp.edit().putBoolean("ongoing_enabled", value).apply()

    var setupDone: Boolean
        get() = sp.getBoolean("setup_done", false)
        set(value) = sp.edit().putBoolean("setup_done", value).apply()

    var notificationPermissionAsked: Boolean
        get() = sp.getBoolean("notification_permission_asked", false)
        set(value) = sp.edit().putBoolean("notification_permission_asked", value).apply()

    // --- Alerts already sent --------------------------------------------------------------

    private fun firedMap(): Map<String, Long> =
        sp.getStringSet("fired", emptySet()).orEmpty().mapNotNull { entry ->
            val cut = entry.lastIndexOf('@')
            if (cut <= 0) null else entry.substring(0, cut) to (entry.substring(cut + 1).toLongOrNull() ?: 0L)
        }.toMap()

    fun firedKeys(): Set<String> = firedMap().keys

    /** Written to disk before the notifications go out, so an alert never repeats. */
    fun markFired(keys: Collection<String>, now: Instant) {
        val keepAfter = now.minusSeconds(3 * 24 * 3600L).toEpochMilli()
        val map = firedMap().filterValues { it > keepAfter }.toMutableMap()
        keys.forEach { map[it] = now.toEpochMilli() }
        sp.edit().putStringSet("fired", map.map { "${it.key}@${it.value}" }.toSet()).commit()
    }

    companion object {
        val LEAD_MINUTES = listOf(0, 1, 2, 3, 5, 10, 15, 30, 60)
    }
}
