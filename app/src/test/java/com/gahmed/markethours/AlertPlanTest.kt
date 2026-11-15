package com.gahmed.markethours

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneOffset

class AlertPlanTest {

    private class FakeConfig(
        override val marketLead: Int = 5,
        override val newsLead: Int = 5,
        override val briefEnabled: Boolean = false,
        override val briefMinute: Int = 7 * 60,
        override val indicesEnabled: Boolean = true,
        val sessionModes: Map<Pair<FxSession, Boolean>, AlertMode> = emptyMap(),
        val indexModes: Map<Pair<String, IndexAlert>, AlertMode> = emptyMap(),
        val highImpact: AlertMode = AlertMode.NOTIFY,
    ) : AlertConfig {
        override fun shownSessions() = FxSession.entries.toList()
        override fun sessionVenue(session: FxSession) = session.venue(session.defaultOpen, session.defaultClose)
        override fun sessionAlert(session: FxSession, opening: Boolean) = sessionModes[session to opening] ?: AlertMode.OFF
        override fun indexAlert(key: String, alert: IndexAlert) = indexModes[key to alert] ?: AlertMode.OFF
        override fun eventAlert(event: EconEvent) = if (event.impact == Impact.HIGH) highImpact else AlertMode.OFF
        override fun currencyPasses(event: EconEvent) = event.isTracked
    }

    private fun at(utc: String): Instant = Instant.parse("${utc}:00Z")

    private val cpi = EconEvent("CPI m/m", "USD", at("2026-09-16T12:30"), LocalDate.of(2026, 9, 16), Impact.HIGH, "0.3%", "0.4%", Source.FOREX_FACTORY)

    @Test
    fun sessionOpenAlertFiresBeforeTheOpen() {
        val config = FakeConfig(sessionModes = mapOf((FxSession.LONDON to true) to AlertMode.NOTIFY))
        val now = at("2026-09-16T06:50")
        val items = AlertPlan.items(config, emptyList(), now, ZoneOffset.UTC)
        val london = items.first { it.kind == AlertKind.SESSION }
        assertEquals(at("2026-09-16T07:00"), london.eventAt)
        assertEquals(at("2026-09-16T06:55"), london.fireAt)
        assertEquals(at("2026-09-16T06:55"), AlertPlan.next(items, emptySet(), now))
        assertTrue(AlertPlan.due(items, emptySet(), now).isEmpty())
        val later = at("2026-09-16T06:55").plusSeconds(1)
        val due = AlertPlan.due(items, emptySet(), later)
        assertEquals(listOf(london.key), due.map { it.key })
        // Once sent it isn't due again.
        assertTrue(AlertPlan.due(items, setOf(london.key), later).isEmpty())
        assertEquals("London session opens in 5 min", AlertPlan.group(due).single().title(later))
    }

    @Test
    fun dueAlertsHeldBackWakeTheAlarmAtOnce() {
        val config = FakeConfig(newsLead = 5)
        val now = at("2026-09-16T12:26")
        val items = AlertPlan.items(config, listOf(cpi), now, ZoneOffset.UTC)
        // The widget or the calendar download found the CPI alert due: the alert alarm goes off in a second.
        assertEquals(now.plusSeconds(1), AlertPlan.wakeAt(items, emptySet(), now, holdingDue = true))
        // Sent already (by the alert alarm): nothing until the next alert, if any.
        val sent = setOf(items.single { it.kind == AlertKind.NEWS }.key)
        assertNull(AlertPlan.wakeAt(items, sent, now, holdingDue = true))
        // Before it's due, the alarm is booked for the alert's own time either way.
        val early = at("2026-09-16T11:00")
        val earlyItems = AlertPlan.items(config, listOf(cpi), early, ZoneOffset.UTC)
        assertEquals(at("2026-09-16T12:25"), AlertPlan.wakeAt(earlyItems, emptySet(), early, holdingDue = true))
    }

    @Test
    fun newsAlertsUseTheNewsLead() {
        val config = FakeConfig(newsLead = 10)
        val items = AlertPlan.items(config, listOf(cpi), at("2026-09-16T10:00"), ZoneOffset.UTC)
        val news = items.single { it.kind == AlertKind.NEWS }
        assertEquals(at("2026-09-16T12:20"), news.fireAt)
        assertEquals("High impact · Forecast 0.3% · Previous 0.4%", news.detail)
        assertTrue(AlertPlan.items(FakeConfig(highImpact = AlertMode.OFF), listOf(cpi), at("2026-09-16T10:00"), ZoneOffset.UTC).none { it.kind == AlertKind.NEWS })
    }

    @Test
    fun indicesOpeningTogetherShareOneTitle() {
        val config = FakeConfig(indexModes = mapOf(
            ("US500" to IndexAlert.CASH_OPEN) to AlertMode.NOTIFY,
            ("NAS100" to IndexAlert.CASH_OPEN) to AlertMode.ALARM,
        ))
        val now = at("2026-09-16T13:26")
        val items = AlertPlan.items(config, emptyList(), now, ZoneOffset.UTC)
        val groups = AlertPlan.group(AlertPlan.due(items, emptySet(), now))
        val group = groups.single()
        assertEquals(AlertMode.ALARM, group.mode)
        assertEquals("US500, NAS100 cash open in 4 min", group.title(now))
    }

    @Test
    fun indexAlertsPauseWhileIndicesAreOff() {
        val modes = mapOf(("US500" to IndexAlert.CASH_OPEN) to AlertMode.ALARM)
        val now = at("2026-09-16T13:26")
        assertTrue(AlertPlan.items(FakeConfig(indexModes = modes), emptyList(), now, ZoneOffset.UTC).any { it.kind == AlertKind.INDEX })
        assertTrue(AlertPlan.items(FakeConfig(indexModes = modes, indicesEnabled = false), emptyList(), now, ZoneOffset.UTC).none { it.kind == AlertKind.INDEX })
    }

    @Test
    fun lateAlertsAreDropped() {
        val config = FakeConfig(sessionModes = mapOf((FxSession.LONDON to true) to AlertMode.NOTIFY))
        val items = AlertPlan.items(config, emptyList(), at("2026-09-16T07:05"), ZoneOffset.UTC)
        assertTrue(AlertPlan.due(items, emptySet(), at("2026-09-16T07:05")).isEmpty())
    }

    @Test
    fun morningSummaryIsDueUntilThreeHoursLate() {
        val config = FakeConfig(briefEnabled = true)
        val items = AlertPlan.items(config, emptyList(), at("2026-09-16T09:30"), ZoneOffset.UTC)
        val due = AlertPlan.due(items, emptySet(), at("2026-09-16T09:30"))
        assertEquals(listOf("brief|2026-09-16"), due.map { it.key })
        assertTrue(AlertPlan.group(due).isEmpty())
        val tooLate = AlertPlan.items(config, emptyList(), at("2026-09-16T10:30"), ZoneOffset.UTC)
        assertTrue(AlertPlan.due(tooLate, emptySet(), at("2026-09-16T10:30")).isEmpty())
    }

    @Test
    fun noAlertsMeansNoAlarm() {
        assertNull(AlertPlan.next(AlertPlan.items(FakeConfig(highImpact = AlertMode.OFF), emptyList(), at("2026-09-16T10:00"), ZoneOffset.UTC), emptySet(), at("2026-09-16T10:00")))
    }

    @Test
    fun quietHours() {
        assertTrue(AlertPlan.inQuietHours(22 * 60, 7 * 60, LocalTime.of(23, 30)))
        assertTrue(AlertPlan.inQuietHours(22 * 60, 7 * 60, LocalTime.of(6, 59)))
        assertFalse(AlertPlan.inQuietHours(22 * 60, 7 * 60, LocalTime.of(7, 0)))
        assertFalse(AlertPlan.inQuietHours(8 * 60, 8 * 60, LocalTime.of(8, 0)))
    }
}
