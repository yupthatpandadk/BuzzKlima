package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.time.LocalDateTime
import java.time.ZoneId
import java.util.Locale

/** Hourly forecast for the car's town. */
data class WeatherData(
    val place: String = "",
    val fetchedAt: Long = 0,
    val current: Double? = null,
    val times: List<Long> = emptyList(),
    val temps: List<Double> = emptyList(),
    val rain: List<Int> = emptyList(),      // chance in percent, same hours as temps
    val gusts: List<Double> = emptyList(),  // m/s
    val lat: Double? = null,                // of the town, not of the phone
    val lon: Double? = null,
) {
    val valid: Boolean get() = times.isNotEmpty() && times.size == temps.size

    /** Forecast temperature at a time (nearest hour), null if outside the forecast. */
    fun at(t: Long): Double? {
        if (!valid || t < times.first() - 3_600_000 || t > times.last() + 3_600_000) return null
        return temps[times.indices.minBy { kotlin.math.abs(times[it] - t) }]
    }

    /** Average forecast temperature between two times. */
    fun average(from: Long, to: Long): Double? {
        if (!valid) return null
        val v = times.indices.filter { times[it] in from..to }.map { temps[it] }
        return if (v.isNotEmpty()) v.average() else at(from)
    }

    fun min(from: Long, to: Long): Double? =
        if (!valid) null else times.indices.filter { times[it] in from..to }.map { temps[it] }.minOrNull()
}

/**
 * Weather forecast from Open-Meteo (free, no account, no key).
 *
 * PRIVACY: this is the app's ONLY network use. The only thing sent is the town
 * name (e.g. "Ringsted", read from the VW app or typed in Settings) and then
 * that town's coordinates. No location, no VW data, nothing about the user.
 */
object Weather {
    private lateinit var prefs: SharedPreferences
    private val mutex = Mutex()
    private val _flow = MutableStateFlow(WeatherData())
    val flow: StateFlow<WeatherData> get() = _flow
    val value: WeatherData get() = _flow.value

    private const val MAX_AGE_MS = 2 * 60 * 60_000L

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("weather", Context.MODE_PRIVATE)
        _flow.value = try { parseCache(prefs.getString("data", null)) } catch (e: Exception) { WeatherData() }
    }

    /** The town to use: typed in Settings, otherwise the one the VW app shows. */
    fun place(): String = SettingsStore.value.weatherPlace.ifBlank { CarStore.value.place }

    /** Fetch if enabled, a town is known and the forecast is old (or [force]). Never throws. */
    suspend fun refresh(force: Boolean = false): Boolean = mutex.withLock {
        if (!SettingsStore.value.weatherEnabled) return false
        val place = place().trim()
        if (place.isBlank()) return false
        val cur = _flow.value
        if (!force && cur.place.equals(place, true) && System.currentTimeMillis() - cur.fetchedAt < MAX_AGE_MS && cur.lat != null) return true
        return try {
            val data = withContext(Dispatchers.IO) { fetch(place) }
            _flow.value = data
            prefs.edit().putString("data", toCache(data)).apply()
            RunLog.add("Weather for ${data.place}: now ${data.current}°")
            true
        } catch (e: Exception) {
            RunLog.add("Weather fetch failed: ${e.message}")
            false
        }
    }

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 8_000
        c.setRequestProperty("User-Agent", "BuzzKlima/1.0 (Android)")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }

    private fun fetch(place: String): WeatherData {
        val q = URLEncoder.encode(place, "UTF-8")
        val geo = get("https://geocoding-api.open-meteo.com/v1/search?name=$q&count=10&language=da&format=json")
        val results = geo.optJSONArray("results") ?: throw IllegalStateException("town not found: $place")
        // Prefer a match in the phone's own country (Ringsted, DK — not some other Ringsted).
        val country = Locale.getDefault().country.ifBlank { "DK" }
        val hit = (0 until results.length()).map { results.getJSONObject(it) }
            .firstOrNull { it.optString("country_code").equals(country, true) } ?: results.getJSONObject(0)
        val lat = hit.getDouble("latitude")
        val lon = hit.getDouble("longitude")

        val f = get(
            "https://api.open-meteo.com/v1/forecast?latitude=$lat&longitude=$lon" +
                "&hourly=temperature_2m,precipitation_probability,wind_gusts_10m&wind_speed_unit=ms&current=temperature_2m&timezone=auto&forecast_days=2"
        )
        val zone = runCatching { ZoneId.of(f.optString("timezone")) }.getOrDefault(ZoneId.systemDefault())
        val h = f.getJSONObject("hourly")
        val tArr = h.getJSONArray("time")
        val vArr = h.getJSONArray("temperature_2m")
        val rArr = h.optJSONArray("precipitation_probability")
        val gArr = h.optJSONArray("wind_gusts_10m")
        val times = ArrayList<Long>(); val temps = ArrayList<Double>()
        val rain = ArrayList<Int>(); val gusts = ArrayList<Double>()
        for (i in 0 until tArr.length()) {
            if (vArr.isNull(i)) continue
            times += LocalDateTime.parse(tArr.getString(i)).atZone(zone).toInstant().toEpochMilli()
            temps += vArr.getDouble(i)
            rain += rArr?.optInt(i, 0) ?: 0
            gusts += gArr?.optDouble(i, 0.0)?.takeIf { !it.isNaN() } ?: 0.0
        }
        val current = f.optJSONObject("current")?.let { if (it.has("temperature_2m")) it.getDouble("temperature_2m") else null }
        return WeatherData(hit.optString("name", place), System.currentTimeMillis(), current, times, temps, rain, gusts, lat, lon)
    }

    private fun toCache(d: WeatherData) = JSONObject().apply {
        put("place", d.place); put("fetchedAt", d.fetchedAt)
        d.current?.let { put("current", it) }
        put("times", JSONArray(d.times)); put("temps", JSONArray(d.temps))
        put("rain", JSONArray(d.rain)); put("gusts", JSONArray(d.gusts))
        d.lat?.let { put("lat", it) }; d.lon?.let { put("lon", it) }
    }.toString()

    private fun parseCache(s: String?): WeatherData {
        if (s.isNullOrBlank()) return WeatherData()
        val o = JSONObject(s)
        val t = o.getJSONArray("times"); val v = o.getJSONArray("temps")
        return WeatherData(
            o.optString("place"), o.optLong("fetchedAt"),
            if (o.has("current")) o.getDouble("current") else null,
            (0 until t.length()).map { t.getLong(it) },
            (0 until v.length()).map { v.getDouble(it) },
            o.optJSONArray("rain")?.let { a -> (0 until a.length()).map { a.optInt(it) } } ?: emptyList(),
            o.optJSONArray("gusts")?.let { a -> (0 until a.length()).map { a.optDouble(it) } } ?: emptyList(),
            if (o.has("lat")) o.getDouble("lat") else null, if (o.has("lon")) o.getDouble("lon") else null,
        )
    }

    /** Best outside temperature for a period: forecast average → VW reading → manual value. */
    fun outsideFor(from: Long, to: Long): Double =
        (if (SettingsStore.value.weatherEnabled) value.average(from, to) else null)
            ?: CarStore.value.outside
            ?: SettingsStore.value.outsideTemp
}
