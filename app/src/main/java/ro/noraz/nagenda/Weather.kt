package ro.noraz.nagenda

import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

data class Wx(val temp: Int, val sym: String, val max: Int, val min: Int)
data class Hour(val label: String, val temp: Int, val sym: String)
data class Place(val name: String, val detail: String, val lat: Double, val lon: Double)

/** Weather from yr.no / MET Norway (free, no account, no ads). City search: Open-Meteo geocoding. */
object Weather {
    private const val STALE = 25 * 60 * 1000L
    @Volatile private var busy = false

    fun hasPlace(c: Context) = Prefs.placeName(c).isNotEmpty()

    /** One forecast step. The raw series is stored, so what's shown stays right for "now" even without network. */
    private class Pt(val at: Long, val temp: Double, val sym: String)

    private fun points(c: Context): List<Pt> = (Prefs.sp(c).getString("wx_series", "") ?: "").split(';').mapNotNull { p ->
        val f = p.split('|')
        if (f.size != 3) null else Pt(f[0].toLongOrNull() ?: return@mapNotNull null, f[1].toDoubleOrNull() ?: return@mapNotNull null, f[2])
    }

    private fun unit(c: Context, v: Double) = (if (Prefs.units(c) == "f") v * 9 / 5 + 32 else v).roundToInt()

    fun cached(c: Context): Wx? {
        val pts = points(c)
        val now = Instant.now().epochSecond
        val cur = pts.lastOrNull { it.at <= now } ?: pts.firstOrNull() ?: return null
        if (now - cur.at > 2 * 3600) return null // forecast ran out
        val today = LocalDate.now()
        val zone = ZoneId.systemDefault()
        val temps = pts.filter { Instant.ofEpochSecond(it.at).atZone(zone).toLocalDate() == today }.map { it.temp }.toMutableList()
        temps += cur.temp
        val sp = Prefs.sp(c)
        if (sp.getString("wx_day", "") == today.toString()) {
            temps += sp.getFloat("wx_rmax", cur.temp.toFloat()).toDouble()
            temps += sp.getFloat("wx_rmin", cur.temp.toFloat()).toDouble()
        }
        return Wx(unit(c, cur.temp), cur.sym, unit(c, temps.max()), unit(c, temps.min()))
    }

    /** Next hours: every 2 h, 5 slots. */
    fun hours(c: Context): List<Hour> {
        val now = Instant.now().epochSecond
        val fmt = DateTimeFormatter.ofPattern(if (android.text.format.DateFormat.is24HourFormat(c)) "HH:mm" else "h a", Loc.locale(c))
        return points(c).filter { it.at > now }.filterIndexed { i, _ -> i % 2 == 0 }.take(5)
            .map { Hour(fmt.format(Instant.ofEpochSecond(it.at).atZone(ZoneId.systemDefault())), unit(c, it.temp), it.sym) }
    }

    fun clear(c: Context) {
        Prefs.sp(c).edit().remove("wx_at").remove("wx_day").remove("wx_series").apply()
    }

    /** Blocking — call off the main thread. */
    fun fetch(c: Context): Boolean {
        if (!hasPlace(c)) return false
        val key = Prefs.placeKey(c)
        // MET terms: max 4 decimals, identifying User-Agent
        val lat = String.format(java.util.Locale.US, "%.4f", Prefs.lat(c))
        val lon = String.format(java.util.Locale.US, "%.4f", Prefs.lon(c))
        return try {
            val series = JSONObject(get("https://api.met.no/weatherapi/locationforecast/2.0/compact?lat=$lat&lon=$lon"))
                .getJSONObject("properties").getJSONArray("timeseries")
            val pts = (0 until minOf(series.length(), 48)).map { i ->
                val e = series.getJSONObject(i)
                val d = e.getJSONObject("data")
                val sym = listOf("next_1_hours", "next_6_hours").firstNotNullOfOrNull {
                    d.optJSONObject(it)?.optJSONObject("summary")?.optString("symbol_code")?.takeIf(String::isNotEmpty)
                } ?: "cloudy"
                Pt(Instant.parse(e.getString("time")).epochSecond,
                    d.getJSONObject("instant").getJSONObject("details").getDouble("air_temperature"), sym)
            }
            if (pts.isEmpty() || key != Prefs.placeKey(c)) return false // place changed meanwhile
            // keep the day's extremes across refreshes (the forecast only covers "from now on")
            val zone = ZoneId.systemDefault()
            val today = LocalDate.now(zone)
            val temps = pts.filter { Instant.ofEpochSecond(it.at).atZone(zone).toLocalDate() == today }.map { it.temp.toFloat() }
                .ifEmpty { listOf(pts.first().temp.toFloat()) }
            var max = temps.max(); var min = temps.min()
            val sp = Prefs.sp(c)
            if (sp.getString("wx_day", "") == today.toString()) {
                max = maxOf(max, sp.getFloat("wx_rmax", max)); min = minOf(min, sp.getFloat("wx_rmin", min))
            }
            sp.edit().putString("wx_day", today.toString()).putFloat("wx_rmax", max).putFloat("wx_rmin", min)
                .putString("wx_series", pts.joinToString(";") { "${it.at}|${it.temp}|${it.sym}" })
                .putLong("wx_at", System.currentTimeMillis()).apply()
            true
        } catch (e: Exception) {
            android.util.Log.w("ageNda", "weather", e); false
        }
    }

    /** Refresh in the background if the cache is old, then redraw widgets. */
    fun refreshIfStale(c: Context, force: Boolean = false) {
        if (!hasPlace(c) || busy) return
        val sp = Prefs.sp(c)
        if (!force && sp.contains("wx_series") && System.currentTimeMillis() - sp.getLong("wx_at", 0) < STALE) return
        busy = true
        val app = c.applicationContext
        Thread {
            try {
                do { val key = Prefs.placeKey(app); fetch(app) } while (key != Prefs.placeKey(app))
            } finally { busy = false }
            if (sp.contains("wx_series")) AgendaWidget.updateAll(app, weather = false)
        }.start()
    }

    fun search(query: String, lang: String): List<Place> = try {
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        val j = JSONObject(get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=8&language=$lang&format=json"))
        val arr = j.optJSONArray("results")
        (0 until (arr?.length() ?: 0)).map { i ->
            val o = arr!!.getJSONObject(i)
            Place(
                o.getString("name"),
                listOfNotNull(o.optString("admin1").takeIf { it.isNotEmpty() }, o.optString("country").takeIf { it.isNotEmpty() })
                    .joinToString(", "),
                o.getDouble("latitude"), o.getDouble("longitude"),
            )
        }
    } catch (e: Exception) { emptyList() }

    private fun get(url: String): String {
        val con = URL(url).openConnection() as HttpURLConnection
        con.connectTimeout = 10_000; con.readTimeout = 10_000
        con.setRequestProperty("User-Agent", "ageNda/1.0 github.com/razvannicu15/ageNda")
        return con.inputStream.bufferedReader().use { it.readText() }.also { con.disconnect() }
    }

    // ---- MET symbol codes → icon + text  (e.g. "partlycloudy_day", "lightrainshowers_night", "heavyrainandthunder")
    fun icon(sym: String): Int {
        val night = sym.endsWith("_night")
        val b = sym.substringBefore('_')
        return when {
            "thunder" in b -> R.drawable.wx_storm
            "snow" in b || "sleet" in b -> R.drawable.wx_snow
            "rain" in b -> R.drawable.wx_rain
            b == "fog" -> R.drawable.wx_fog
            b == "cloudy" -> R.drawable.wx_cloudy
            b == "partlycloudy" || b == "fair" -> if (night) R.drawable.wx_partly_night else R.drawable.wx_partly_day
            b == "clearsky" -> if (night) R.drawable.wx_clear_night else R.drawable.wx_clear_day
            else -> R.drawable.wx_cloudy
        }
    }

    fun text(sym: String): Int {
        val b = sym.substringBefore('_')
        return when {
            "thunder" in b -> R.string.wx_storm
            "sleet" in b -> R.string.wx_sleet
            "snowshowers" in b -> R.string.wx_snow_showers
            "snow" in b -> R.string.wx_snow
            "rainshowers" in b -> R.string.wx_showers
            b.startsWith("light") && "rain" in b -> R.string.wx_light_rain
            b.startsWith("heavy") && "rain" in b -> R.string.wx_heavy_rain
            "rain" in b -> R.string.wx_rain
            b == "fog" -> R.string.wx_fog
            b == "cloudy" -> R.string.wx_cloudy
            b == "partlycloudy" -> R.string.wx_partly
            b == "fair" -> R.string.wx_mostly_clear
            b == "clearsky" -> R.string.wx_clear
            else -> R.string.wx_cloudy
        }
    }
}

/** Periodic weather refresh (every ~30 min when online). */
class WeatherJob : JobService() {
    override fun onStartJob(params: JobParameters): Boolean {
        Thread {
            Weather.fetch(applicationContext)
            AgendaWidget.updateAll(applicationContext, weather = false)
            jobFinished(params, false)
        }.start()
        return true
    }

    override fun onStopJob(params: JobParameters) = true

    companion object {
        private const val ID = 4712

        fun ensure(c: Context) {
            val js = c.getSystemService(JobScheduler::class.java)
            if (js.getPendingJob(ID) != null) return
            try {
                js.schedule(
                    JobInfo.Builder(ID, ComponentName(c, WeatherJob::class.java))
                        .setPeriodic(30 * 60 * 1000L)
                        .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                        .setPersisted(true)
                        .build(),
                )
            } catch (e: Exception) { android.util.Log.w("ageNda", "wxjob", e) }
        }

        fun cancel(c: Context) = c.getSystemService(JobScheduler::class.java).cancel(ID)
    }
}
