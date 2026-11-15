package com.gahmed.markethours

import android.content.Context
import android.os.Handler
import android.os.Looper
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.time.LocalDate
import java.util.concurrent.atomic.AtomicBoolean

/** Keeps ForexFactory's week on the phone and refreshes it now and then. */
object CalendarStore {

    private const val FILE = "ff_thisweek.json"
    private const val K_FETCHED = "ff_fetched_at"
    private const val K_ERROR = "ff_error"
    private const val K_TRIED = "ff_tried_at"

    /** Refresh in the background when the copy is older than this. */
    const val MAX_AGE_MS = 3 * 3600_000L

    /** Never ask ForexFactory more often than this, even when "Refresh" is tapped repeatedly. */
    private const val MIN_GAP_MS = 2 * 60_000L

    @Volatile
    private var cached: Pair<Long, List<EconEvent>>? = null
    private val running = AtomicBoolean(false)

    private fun file(context: Context) = File(context.filesDir, FILE)

    fun ffEvents(context: Context): List<EconEvent> {
        val f = file(context)
        if (!f.exists()) return emptyList()
        val stamp = f.lastModified()
        cached?.let { if (it.first == stamp) return it.second }
        val list = try {
            ForexFactory.parse(f.readText())
        } catch (e: Exception) {
            emptyList()
        }
        cached = stamp to list
        return list
    }

    /** The merged calendar from [from] to [to]. */
    fun events(context: Context, from: LocalDate, to: LocalDate): List<EconEvent> =
        CalendarMerge.merge(ffEvents(context), from, to, Mt5Store.week(context))

    fun lastFetch(context: Context): Long = Prefs(context).sp.getLong(K_FETCHED, 0L)

    fun lastError(context: Context): String? = Prefs(context).sp.getString(K_ERROR, null)

    val isRunning: Boolean get() = running.get()

    /** When the background download should next run: 3 hours after the last good one, at least 15 minutes after a try. */
    fun nextFetchAt(context: Context): Long {
        val sp = Prefs(context).sp
        return maxOf(sp.getLong(K_FETCHED, 0L) + MAX_AGE_MS, sp.getLong(K_TRIED, 0L) + 15 * 60_000L)
    }

    /** Downloads the week. Returns null when it worked, otherwise what went wrong. Blocks: not on the main thread. */
    fun download(context: Context): String? {
        val sp = Prefs(context).sp
        sp.edit().putLong(K_TRIED, System.currentTimeMillis()).apply()
        val error = try {
            val connection = URL(ForexFactory.URL).openConnection() as HttpURLConnection
            connection.connectTimeout = 15_000
            connection.readTimeout = 20_000
            connection.setRequestProperty("User-Agent", "MarketHours/1.0 (Android)")
            connection.setRequestProperty("Accept", "application/json")
            try {
                val code = connection.responseCode
                if (code != 200) {
                    "ForexFactory answered with error $code"
                } else {
                    val text = connection.inputStream.bufferedReader().use { it.readText() }
                    val parsed = try {
                        ForexFactory.parse(text)
                    } catch (e: Exception) {
                        null
                    }
                    when {
                        parsed == null -> "ForexFactory's reply couldn't be read (it may be busy) – try again later"
                        parsed.isEmpty() -> "ForexFactory sent an empty week"
                        else -> {
                            val tmp = File(context.filesDir, "$FILE.tmp")
                            tmp.writeText(text)
                            if (!tmp.renameTo(file(context))) {
                                file(context).writeText(text)
                                tmp.delete()
                            }
                            null
                        }
                    }
                }
            } finally {
                connection.disconnect()
            }
        } catch (e: Exception) {
            "No connection to ForexFactory (${e.javaClass.simpleName})"
        }
        val editor = sp.edit()
        if (error == null) editor.putLong(K_FETCHED, System.currentTimeMillis()).remove(K_ERROR) else editor.putString(K_ERROR, error)
        editor.apply()
        return error
    }

    /**
     * Downloads on a background thread when the copy is older than [maxAgeMs]. [done] runs on the
     * main thread afterwards (with null when it worked). Returns false (and never calls [done]) when
     * no download was started: the copy is fresh, the last try was moments ago, or one is running.
     */
    fun refreshAsync(context: Context, maxAgeMs: Long, done: ((String?) -> Unit)? = null): Boolean {
        val app = context.applicationContext
        val now = System.currentTimeMillis()
        if (now - lastFetch(app) < maxAgeMs) return false
        if (now - Prefs(app).sp.getLong(K_TRIED, 0L) < MIN_GAP_MS) return false
        if (!running.compareAndSet(false, true)) return false
        Thread {
            val error = try {
                download(app)
            } finally {
                running.set(false)
            }
            Scheduler.update(app)
            Handler(Looper.getMainLooper()).post { done?.invoke(error) }
        }.start()
        return true
    }
}
