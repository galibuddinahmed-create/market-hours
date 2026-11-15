package com.gahmed.markethours

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

/** SesCompanion 1.10's calendar file (docs/SesCompanion.md, "Phone sync"), as the app reads it. */
class Mt5CalendarTest {

    private fun s(utc: String) = Instant.parse(utc).epochSecond

    private val sample = """
        {"v":1,"source":"MT5 calendar via SesCompanion 1.10","server":"FusionMarkets-Demo","generated":${s("2026-11-15T07:30:00Z")},
         "from":${s("2026-11-14T00:00:00Z")},"to":${s("2026-11-26T00:00:00Z")},"events":[
         {"id":1,"ccy":"MXN","country":"MX","name":"Inflation Rate y/y","imp":3,"t":${s("2026-11-24T12:00:00Z")},"mode":0,"actual":"","forecast":"3.6%","previous":"3.8%","revised":""},
         {"id":2,"ccy":"ZAR","country":"ZA","name":"CPI y/y","imp":1,"t":${s("2026-11-18T08:00:00Z")},"mode":0,"actual":"3.4%","forecast":"3.2%","previous":"3.1%","revised":"3.2%"},
         {"id":3,"ccy":"SGD","country":"SG","name":"Deepavali","imp":0,"t":${s("2026-11-08T16:00:00Z")},"mode":1,"actual":"","forecast":"","previous":"","revised":""},
         {"id":4,"ccy":"USD","country":"US","name":"Retail Sales m/m","imp":3,"t":${s("2026-11-17T13:30:00Z")},"mode":0,"actual":"","forecast":"0.3%","previous":"0.5%","revised":""},
         {"id":5,"ccy":"NOK","country":"NO","name":"Some All-Day Item","imp":1,"t":${s("2026-11-19T23:00:00Z")},"mode":1,"actual":"","forecast":"","previous":"","revised":""},
         {"id":6,"ccy":"SEK","country":"SE","name":"Riksbank Minutes","imp":2,"t":${s("2026-11-20T08:30:00Z")},"mode":3,"actual":"","forecast":"","previous":"","revised":""}]}
    """.trimIndent()

    @Test
    fun readsSesCompanionsFile() {
        val week = Mt5Feed.parse(sample)!!
        assertEquals(Instant.parse("2026-11-15T07:30:00Z"), week.generated)
        // Importance "none" and currencies ForexFactory covers are left out.
        assertEquals(listOf("MXN", "ZAR", "NOK", "SEK"), week.events.map { it.currency })
        val zar = week.events.single { it.currency == "ZAR" }
        assertEquals("3.4%", zar.actual)
        assertEquals("3.2%", zar.forecast)
        assertEquals("3.1%", zar.previous)
        assertEquals("3.2%", zar.revised)
        assertEquals(Impact.LOW, zar.impact)   // as MT5 rates it
        assertEquals(Source.MT5, zar.source)
        // All-day: no time, dated in Oslo (23:00 GMT on the 19th is the 20th there).
        val nok = week.events.single { it.currency == "NOK" }
        assertNull(nok.time)
        assertEquals(LocalDate.of(2026, 11, 20), nok.date)
        assertEquals("Riksbank Minutes (time tentative)", week.events.single { it.currency == "SEK" }.title)
    }

    @Test
    fun placeholderMeansNothingYet() {
        assertNull(Mt5Feed.parse("""{"v":1,"source":"placeholder","server":"","generated":0,"from":0,"to":0,"events":[]}"""))
    }

    @Test
    fun mt5ReplacesBuiltInsOnlyWhereItHasData() {
        val week = Mt5Feed.parse(sample)!!
        val merged = CalendarMerge.merge(emptyList(), LocalDate.of(2026, 11, 15), LocalDate.of(2026, 12, 31), week)
        fun has(currency: String, title: String) = merged.any { it.currency == currency && it.title == title }
        fun hasAt(currency: String, title: String, utc: String) =
            merged.any { it.currency == currency && it.title == title && it.time == Instant.parse(utc) }
        // Inside the file's span, MT5 replaces the typed-in dates for the currencies it carries...
        assertTrue(has("MXN", "Inflation Rate y/y"))
        assertFalse(hasAt("MXN", "CPI (first half of month)", "2026-11-24T12:00:00Z"))
        assertFalse(hasAt("ZAR", "CPI", "2026-11-18T08:00:00Z"))
        assertFalse(hasAt("ZAR", "SARB Interest Rate Decision", "2026-11-19T13:00:00Z"))
        // ...but after it, the typed-in dates still show.
        assertTrue(hasAt("MXN", "CPI (first half of month)", "2026-12-23T12:00:00Z"))
        assertTrue(hasAt("ZAR", "CPI", "2026-12-15T08:00:00Z"))
        // MT5 rates South Africa's CPI low; the typed-in release at that moment makes it high.
        val zarCpi = merged.single { it.currency == "ZAR" && it.title == "CPI y/y" }
        assertEquals(Impact.HIGH, zarCpi.impact)
        assertEquals("3.4%", zarCpi.actual)
        // SGD isn't in the file, so its typed-in CPI stays.
        assertTrue(has("SGD", "CPI"))
        // Holidays are still worked out by the app.
        assertTrue(merged.any { it.currency == "MXN" && it.impact == Impact.HOLIDAY })
    }
}
