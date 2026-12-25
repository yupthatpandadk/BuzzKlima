package dk.buzzklima.app.data

import dk.buzzklima.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.Locale
import kotlin.math.asin
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/** [km] is an estimate of the drive, not a route. [kw] is 0 when the map doesn't say. */
data class Charger(override val name: String, override val lat: Double, override val lon: Double, override val km: Int, val kw: Int, val ccs: Boolean) : MapPoint

/**
 * Chargers from OpenStreetMap, through the public Overpass service.
 *
 * PRIVACY: only runs when the user taps a search button, and sends the position rounded to about 100 m.
 * FAIR USE: the public service is meant for small apps (roughly 100 searches a day for all users
 * together). A widely used version of this app needs its own server or a paid service.
 */
object Chargers {
    private const val URL_API = "https://overpass-api.de/api/interpreter"
    /** Roads are longer than the straight line. */
    const val DETOUR = 1.3

    fun query(lat: Double, lon: Double, radiusKm: Int): String = String.format(
        Locale.ROOT,
        "[out:json][timeout:20];nwr(around:%d,%.3f,%.3f)[\"amenity\"=\"charging_station\"];out center tags 300;",
        radiusKm * 1000, lat, lon,
    )

    /** Nearest first. Throws when the service can't be reached. */
    suspend fun near(lat: Double, lon: Double): List<Charger> = withContext(Dispatchers.IO) {
        parse(fetch(query(lat, lon, 15)), lat, lon).ifEmpty { parse(fetch(query(lat, lon, 50)), lat, lon) }
    }

    /** Everything in a part of the map; distances are from where the user is. */
    suspend fun find(a: Area, fromLat: Double, fromLon: Double): List<Charger> = withContext(Dispatchers.IO) {
        parse(fetch("[out:json][timeout:40];nwr[\"amenity\"=\"charging_station\"]($a);out center tags 4000;"), fromLat, fromLon, 4000)
    }

    internal fun fetch(q: String): String {
        val c = URL(URL_API).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000; c.readTimeout = 45_000
        c.requestMethod = "POST"; c.doOutput = true
        c.setRequestProperty("User-Agent", "BuzzKlima/${BuildConfig.VERSION_NAME} (Android; github.com/yupthatpandadk/BuzzKlima-releases)")
        c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
        try {
            c.outputStream.use { it.write(("data=" + URLEncoder.encode(q, "UTF-8")).toByteArray()) }
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().readText()
        } finally { c.disconnect() }
    }

    fun distanceKm(aLat: Double, aLon: Double, bLat: Double, bLon: Double): Double {
        val r = Math.PI / 180
        val h = sin((bLat - aLat) * r / 2).let { it * it } + cos(aLat * r) * cos(bLat * r) * sin((bLon - aLon) * r / 2).let { it * it }
        return 2 * 6371 * asin(sqrt(h))
    }

    private val number = Regex("\\d+(?:[.,]\\d+)?")

    /** Highest power on any "…output" tag. Values look like "150 kW", "22kW", "11000 W" or "50". */
    private fun power(tags: Map<String, String>): Int = tags.filterKeys { it.endsWith("output") }.values.flatMap { it.split(';') }.mapNotNull { v ->
        val n = number.find(v)?.value?.replace(',', '.')?.toDoubleOrNull() ?: return@mapNotNull null
        val watts = v.contains("w", true) && !v.contains("kw", true) && !v.contains("mw", true)
        (if (watts || n > 1000) n / 1000 else n).toInt()
    }.filter { it in 1..1000 }.maxOrNull() ?: 0

    fun parse(json: String, lat: Double, lon: Double, max: Int = 80): List<Charger> {
        val a = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        val all = (0 until a.length()).mapNotNull { i ->
            val e = a.getJSONObject(i)
            val p = if (e.has("lat")) e else e.optJSONObject("center") ?: return@mapNotNull null
            val o = e.optJSONObject("tags") ?: JSONObject()
            val t = o.keys().asSequence().associateWith { o.optString(it) }
            if (t["access"] in setOf("private", "no") || t["motorcar"] == "no") return@mapNotNull null
            // Many e-bike chargers share the same tag.
            val sockets = t.keys.any { it.startsWith("socket:type2") || it.startsWith("socket:tesla") || it.startsWith("socket:chademo") }
            if (t["bicycle"] in setOf("yes", "designated") && t["motorcar"] != "yes" && !sockets) return@mapNotNull null
            val la = p.getDouble("lat"); val lo = p.getDouble("lon")
            Charger(
                listOf("name", "brand", "operator", "network").firstNotNullOfOrNull { t[it]?.takeIf(String::isNotBlank) } ?: "",
                la, lo, ceil(distanceKm(lat, lon, la, lo) * DETOUR).toInt().coerceAtLeast(1),
                power(t), t.any { (k, v) -> k.startsWith("socket:type2_combo") && v != "no" && v != "0" },
            )
        }.sortedWith(compareBy({ it.km }, { -it.kw }))
        // One line per place: the same site is often mapped as several chargers.
        return all.distinctBy { c -> Triple(c.name, (c.lat * 500).toInt(), (c.lon * 500).toInt()) }.take(max)
    }
}
