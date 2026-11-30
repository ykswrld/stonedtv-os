package os.cube.launcher

import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Current weather from Open-Meteo (free, no key). Location comes from the projector's
 * public IP (ipwho.is) once a week, rounded to ~1 km before it leaves the device. Results
 * are cached; the network is touched at most every 30 minutes while home is open, and
 * failed attempts back off (5 → 15 → 30 min) instead of retrying every minute.
 */
object Weather {
    data class Now(val city: String, val temp: Int, val hi: Int, val lo: Int, val code: Int,
                   val tHi: Int? = null, val tLo: Int? = null, val tCode: Int? = null)

    private const val TTL = 30 * 60_000L
    private const val LOC_TTL = 7 * 24 * 60 * 60_000L
    private val BACKOFF = longArrayOf(5 * 60_000L, 15 * 60_000L, 30 * 60_000L)

    private fun prefs(c: Context) = c.getSharedPreferences("weather", Context.MODE_PRIVATE)

    fun cached(c: Context): Now? = prefs(c).getString("now", null)?.let(::decode)

    fun isFresh(c: Context) = System.currentTimeMillis() - prefs(c).getLong("at", 0) < TTL

    /** False while backing off after failed attempts. */
    fun mayTry(c: Context): Boolean {
        val p = prefs(c)
        val fails = p.getInt("fails", 0)
        if (fails == 0) return true
        return System.currentTimeMillis() - p.getLong("last_try", 0) >= BACKOFF[minOf(fails - 1, BACKOFF.lastIndex)]
    }

    /** Blocking; call off the main thread. Returns null when offline. */
    fun fetch(c: Context): Now? = try {
        val p = prefs(c)
        p.edit().putLong("last_try", System.currentTimeMillis()).apply()
        var lat = p.getFloat("lat", Float.NaN); var lon = p.getFloat("lon", Float.NaN)
        var city = p.getString("city", "") ?: ""
        if (lat.isNaN() || System.currentTimeMillis() - p.getLong("loc_at", 0) > LOC_TTL) {
            // a failed geo lookup keeps the cached location; only a first run without one fails
            runCatching {
                val g = JSONObject(get("https://ipwho.is/?fields=latitude,longitude,city&lang=ru"))
                lat = g.getDouble("latitude").toFloat(); lon = g.getDouble("longitude").toFloat()
                city = g.optString("city")
                p.edit().putFloat("lat", lat).putFloat("lon", lon).putString("city", city)
                    .putLong("loc_at", System.currentTimeMillis()).apply()
            }
            if (lat.isNaN()) throw IllegalStateException("no location")
        }
        val la = String.format(Locale.US, "%.2f", lat); val lo = String.format(Locale.US, "%.2f", lon)
        val w = JSONObject(get("https://api.open-meteo.com/v1/forecast?latitude=$la&longitude=$lo" +
            "&current=temperature_2m,weather_code&daily=temperature_2m_max,temperature_2m_min,weather_code" +
            "&timezone=auto&forecast_days=2"))
        val cur = w.getJSONObject("current"); val d = w.getJSONObject("daily")
        val mx = d.getJSONArray("temperature_2m_max"); val mn = d.getJSONArray("temperature_2m_min")
        val codes = d.optJSONArray("weather_code")
        val now = Now(city, cur.getDouble("temperature_2m").roundToInt(),
            mx.getDouble(0).roundToInt(), mn.getDouble(0).roundToInt(), cur.getInt("weather_code"),
            if (mx.length() > 1) mx.getDouble(1).roundToInt() else null,
            if (mn.length() > 1) mn.getDouble(1).roundToInt() else null,
            if (codes != null && codes.length() > 1) codes.getInt(1) else null)
        p.edit().putString("now", encode(now)).putLong("at", System.currentTimeMillis()).putInt("fails", 0).apply()
        now
    } catch (_: Exception) {
        prefs(c).let { it.edit().putInt("fails", it.getInt("fails", 0) + 1).apply() }
        null
    }

    /** WMO weather code → (pictogram key, Russian description). */
    fun describe(code: Int): Pair<String, String> = when (code) {
        0 -> "sun" to "Ясно"
        1 -> "sun" to "Ясно"
        2 -> "cloud" to "Облачно"
        3 -> "cloud" to "Пасмурно"
        45, 48 -> "fog" to "Туман"
        in 51..57 -> "rain" to "Морось"
        in 61..67, in 80..82 -> "rain" to "Дождь"
        in 71..77, 85, 86 -> "snow" to "Снег"
        in 95..99 -> "storm" to "Гроза"
        else -> "cloud" to "—"
    }

    fun ageMinutes(c: Context) = (System.currentTimeMillis() - prefs(c).getLong("at", 0)) / 60_000

    private fun get(url: String): String {
        val c = URL(url).openConnection() as HttpURLConnection
        try {
            c.connectTimeout = 4000; c.readTimeout = 4000
            c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android TV)")
            if (c.responseCode != 200) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }

    private fun signed(t: Int) = when { t > 0 -> "+$t°"; t < 0 -> "−${-t}°"; else -> "0°" }

    /** The two home lines, always in this order (never swapped by time of day): СЕГОДНЯ, ЗАВТРА. */
    fun lines(n: Now): Pair<String, String> =
        "СЕГОДНЯ ${signed(n.temp)}" to (n.tHi?.let { "ЗАВТРА ${signed(it)}" } ?: "")

    private fun encode(n: Now) = "${n.city}|${n.temp}|${n.hi}|${n.lo}|${n.code}|${n.tHi ?: ""}|${n.tLo ?: ""}|${n.tCode ?: ""}"
    private fun decode(s: String): Now? = runCatching {
        val it = s.split('|')
        when (it.size) {
            5 -> Now(it[0], it[1].toInt(), it[2].toInt(), it[3].toInt(), it[4].toInt())
            8 -> Now(it[0], it[1].toInt(), it[2].toInt(), it[3].toInt(), it[4].toInt(),
                it[5].toIntOrNull(), it[6].toIntOrNull(), it[7].toIntOrNull())
            else -> null
        }
    }.getOrNull()
}
