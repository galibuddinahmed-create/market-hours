package com.gahmed.markethours

import android.content.Context
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean

/**
 * MT5's economic calendar for the currencies ForexFactory lacks, saved by SesCompanion (an MT5
 * indicator in the mt5-indicators repo) and uploaded from the PC to a secret gist by
 * pc-sync/upload-calendar.ps1. It brings forecast, previous and actual figures.
 */
class Mt5Week(
    /** When SesCompanion wrote it. */
    val generated: Instant,
    /** The span it covers; built-in releases inside it give way to these. */
    val from: Instant,
    val to: Instant,
    val events: List<EconEvent>,
) {
    fun covers(event: EconEvent): Boolean {
        val t = event.time ?: event.date.atStartOfDay(CurrencyZones.of(event.currency)).toInstant()
        return !t.isBefore(from) && t.isBefore(to)
    }
}

object Mt5Feed {

    /** The currencies taken from MT5 (the user's choice); the rest stay on ForexFactory. */
    val CURRENCIES: Set<String> = setOf("NOK", "SEK", "SGD", "MXN", "ZAR")

    const val URL = "https://gist.githubusercontent.com/galibuddinahmed-create/5136ddd82ad37063ace4c2df5f9672da/raw/calendar.json"

    private const val MODE_ALL_DAY = 1
    private const val MODE_NO_TIME = 2
    private const val MODE_TENTATIVE = 3

    /** Null for the placeholder (nothing uploaded yet) or anything that isn't SesCompanion's format. */
    fun parse(json: String): Mt5Week? {
        val root = JSONObject(json.trim())
        if (root.optInt("v") != 1) return null
        val generated = root.optLong("generated")
        if (generated <= 0L) return null
        val array = root.optJSONArray("events") ?: return null
        val events = ArrayList<EconEvent>(array.length())
        for (i in 0 until array.length()) {
            val o = array.optJSONObject(i) ?: continue
            val currency = o.optString("ccy").trim()
            val title = o.optString("name").trim()
            if (currency !in CURRENCIES || title.isEmpty()) continue
            val moment = Instant.ofEpochSecond(o.optLong("t"))
            val mode = o.optInt("mode")
            val impact = when (o.optInt("imp")) {
                3 -> Impact.HIGH
                2 -> Impact.MEDIUM
                1 -> Impact.LOW
                else -> continue
            }
            val timed = mode != MODE_ALL_DAY && mode != MODE_NO_TIME
            events += EconEvent(
                title = title + if (mode == MODE_TENTATIVE) " (time tentative)" else "",
                currency = currency,
                time = if (timed) moment else null,
                date = moment.atZone(CurrencyZones.of(currency)).toLocalDate(),
                impact = impact,
                forecast = o.optString("forecast").trim(),
                previous = o.optString("previous").trim(),
                actual = o.optString("actual").trim(),
                revised = o.optString("revised").trim(),
                source = Source.MT5,
            )
        }
        return Mt5Week(
            Instant.ofEpochSecond(generated),
            Instant.ofEpochSecond(root.optLong("from")),
            Instant.ofEpochSecond(root.optLong("to")),
            events,
        )
    }
}

/** Keeps the latest MT5 calendar on the phone, downloaded from the gist every 30 minutes. */
object Mt5Store {

    private const val FILE = "mt5_calendar.json"
    private const val K_FETCHED = "mt5_fetched_at"
    private const val K_TRIED = "mt5_tried_at"
    private const val K_ERROR = "mt5_error"
    private const val K_ETAG = "mt5_etag"

    /** Download again when the copy is older than this. Unchanged files cost almost nothing (ETag). */
    const val MAX_AGE_MS = 30 * 60_000L

    /** SesCompanion's figures older than this are shown with a warning that MT5 or the PC may be off. */
    const val STALE_MS = 3 * 3600_000L

    @Volatile
    private var cached: Pair<Long, Mt5Week?>? = null
    private val running = AtomicBoolean(false)

    private fun file(context: Context) = File(context.filesDir, FILE)

    fun week(context: Context): Mt5Week? {
        val f = file(context)
        if (!f.exists()) return null
        val stamp = f.lastModified()
        cached?.let { if (it.first == stamp) return it.second }
        val week = try {
            Mt5Feed.parse(f.readText())
        } catch (e: Exception) {
            null
        }
        cached = stamp to week
        return week
    }

    fun lastError(context: Context): String? = Prefs(context).sp.getString(K_ERROR, null)

    fun nextFetchAt(context: Context): Long {
        val sp = Prefs(context).sp
        return maxOf(sp.getLong(K_FETCHED, 0L) + MAX_AGE_MS, sp.getLong(K_TRIED, 0L) + 10 * 60_000L)
    }

    fun isDue(context: Context, now: Long = System.currentTimeMillis()): Boolean = now >= nextFetchAt(context)

    /** Downloads the gist. Returns null when it worked (or hadn't changed). Blocks: not on the main thread. */
    fun download(context: Context): String? {
        val sp = Prefs(context).sp
        sp.edit().putLong(K_TRIED, System.currentTimeMillis()).apply()
        val error = try {
            val connection = URL(Mt5Feed.URL).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "MarketHours/1.0 (Android)")
            val etag = sp.getString(K_ETAG, null)
            if (etag != null && file(context).exists()) connection.setRequestProperty("If-None-Match", etag)
            try {
                when (val code = connection.responseCode) {
                    HttpURLConnection.HTTP_NOT_MODIFIED -> null
                    200 -> {
                        val text = connection.inputStream.bufferedReader().use { it.readText() }
                        val ok = try {
                            JSONObject(text.trim())
                            true
                        } catch (e: Exception) {
                            false
                        }
                        if (!ok) {
                            "The MT5 calendar file couldn't be read"
                        } else {
                            val tmp = File(context.filesDir, "$FILE.tmp")
                            tmp.writeText(text)
                            if (!tmp.renameTo(file(context))) {
                                file(context).writeText(text)
                                tmp.delete()
                            }
                            connection.getHeaderField("ETag")?.let { sp.edit().putString(K_ETAG, it).apply() }
                            null
                        }
                    }
                    else -> "GitHub answered with error $code"
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            "No connection to GitHub (${e.javaClass.simpleName})"
        }
        val editor = sp.edit()
        if (error == null) editor.putLong(K_FETCHED, System.currentTimeMillis()).remove(K_ERROR) else editor.putString(K_ERROR, error)
        editor.apply()
        return error
    }

    /** Downloads on a background thread when due; [done] runs on that thread afterwards. */
    fun refreshAsync(context: Context, force: Boolean = false, done: (() -> Unit)? = null) {
        val app = context.applicationContext
        if (!force && !isDue(app)) return
        if (!running.compareAndSet(false, true)) return
        Thread {
            try {
                download(app)
            } finally {
                running.set(false)
            }
            Scheduler.update(app)
            done?.invoke()
        }.start()
    }
}
