package dk.buzzklima.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil

/** Something with a pin on the map. [km] is an estimate of the drive. */
interface MapPoint { val name: String; val lat: Double; val lon: Double; val km: Int }

data class Place(
    override val name: String, override val lat: Double, override val lon: Double, override val km: Int,
    val kind: Kind, val has: Set<Has> = emptySet(), val hours: String = "",
) : MapPoint {
    enum class Kind { CAMP, MOTORHOME, WATER, TOILET, DUMP }
    enum class Has { FEE, FREE, POWER, WATER, TOILET, DUMP }
}

/** Campsites, motorhome parking, water, toilets and dump stations from OpenStreetMap. Same service and rules as [Chargers]. */
object Places {
    private const val EACH = 60

    fun query(lat: Double, lon: Double): String {
        fun near(m: Int) = String.format(Locale.ROOT, "nwr(around:%d,%.3f,%.3f)", m, lat, lon)
        return "[out:json][timeout:20];(" +
            near(30_000) + "[\"tourism\"~\"^(camp_site|caravan_site)$\"];" +
            near(30_000) + "[\"amenity\"=\"parking\"][\"motorhome\"~\"^(yes|designated)$\"];" +
            near(30_000) + "[\"amenity\"=\"sanitary_dump_station\"];" +
            near(10_000) + "[\"amenity\"~\"^(drinking_water|toilets)$\"];" +
            ");out center tags 800;"
    }

    suspend fun around(lat: Double, lon: Double, fromLat: Double, fromLon: Double): List<Place> =
        withContext(Dispatchers.IO) { parse(Chargers.fetch(query(lat, lon)), lat, lon, fromLat, fromLon) }

    /** The [EACH] of every kind nearest to the place searched, with distances from where the user is. */
    fun parse(json: String, lat: Double, lon: Double, fromLat: Double, fromLon: Double): List<Place> {
        val a = JSONObject(json).optJSONArray("elements") ?: return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val e = a.getJSONObject(i)
            val p = if (e.has("lat")) e else e.optJSONObject("center") ?: return@mapNotNull null
            val t = e.optJSONObject("tags") ?: return@mapNotNull null
            fun yes(k: String) = t.optString(k) in setOf("yes", "designated", "customers")
            val kind = when {
                t.optString("tourism") == "camp_site" -> Place.Kind.CAMP
                t.optString("tourism") == "caravan_site" || t.optString("amenity") == "parking" -> Place.Kind.MOTORHOME
                t.optString("amenity") == "drinking_water" -> Place.Kind.WATER
                t.optString("amenity") == "toilets" -> Place.Kind.TOILET
                t.optString("amenity") == "sanitary_dump_station" -> Place.Kind.DUMP
                else -> return@mapNotNull null
            }
            if (t.optString("access") in setOf("private", "no") || t.optString("group_only") == "yes" || t.optString("disused") == "yes") return@mapNotNull null
            // Toilets inside a café or a shop are no use from the road.
            if (kind == Place.Kind.TOILET && t.optString("access") == "customers") return@mapNotNull null
            if (kind == Place.Kind.CAMP && t.optString("caravans") == "no" && t.optString("motorhome") !in setOf("yes", "designated")) return@mapNotNull null
            val la = p.getDouble("lat"); val lo = p.getDouble("lon")
            Place(
                listOf("name", "operator").firstNotNullOfOrNull { t.optString(it).takeIf(String::isNotBlank) } ?: "", la, lo,
                ceil(Chargers.distanceKm(fromLat, fromLon, la, lo) * Chargers.DETOUR).toInt().coerceAtLeast(1), kind,
                buildSet {
                    if (t.optString("fee") == "no") add(Place.Has.FREE) else if (t.optString("fee").let { it.isNotEmpty() }) add(Place.Has.FEE)
                    if (yes("power_supply")) add(Place.Has.POWER)
                    if (kind != Place.Kind.WATER && yes("drinking_water")) add(Place.Has.WATER)
                    if (kind != Place.Kind.TOILET && yes("toilets")) add(Place.Has.TOILET)
                    if (kind != Place.Kind.DUMP && yes("sanitary_dump_station")) add(Place.Has.DUMP)
                },
                t.optString("opening_hours").takeIf { it.length <= 60 } ?: "",
            )
        }.groupBy { it.kind }.values.flatMap { l -> l.sortedBy { Chargers.distanceKm(lat, lon, it.lat, it.lon) }.take(EACH) }.sortedBy { it.km }
    }
}
