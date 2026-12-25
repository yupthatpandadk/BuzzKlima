package dk.buzzklima.app.data

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.util.Locale
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.pow

/** Something with a pin on the map. [km] is an estimate of the drive. */
interface MapPoint { val name: String; val lat: Double; val lon: Double; val km: Int }

data class Place(
    override val name: String, override val lat: Double, override val lon: Double, override val km: Int,
    val kind: Kind, val has: Set<Has> = emptySet(), val hours: String = "",
) : MapPoint {
    enum class Kind { CAMP, MOTORHOME, WATER, TOILET, DUMP }
    enum class Has { FEE, FREE, POWER, WATER, TOILET, DUMP }
}

/** A rectangle on the map, in degrees. */
data class Area(val south: Double, val west: Double, val north: Double, val east: Double) {
    val lat get() = (south + north) / 2
    val lon get() = (west + east) / 2
    fun contains(o: Area) = o.south >= south && o.north <= north && o.west >= west && o.east <= east
    /** The middle part, [f] of the width and height. */
    fun inner(f: Double) = Area(lat - (north - south) / 2 * f, lon - (east - west) / 2 * f, lat + (north - south) / 2 * f, lon + (east - west) / 2 * f)
    /** The same middle, reaching at least [min] and at most [max] km to each side. */
    fun reach(min: Double, max: Double): Area {
        val perLon = KM * cos(lat * Math.PI / 180).coerceAtLeast(.05)
        val h = ((north - south) / 2 * KM).coerceIn(min, max) / KM; val w = ((east - west) / 2 * perLon).coerceIn(min, max) / perLon
        return Area(lat - h, lon - w, lat + h, lon + w)
    }
    override fun toString() = String.format(Locale.ROOT, "%.3f,%.3f,%.3f,%.3f", south, west, north, east)
    companion object {
        private const val KM = 111.2
        fun around(lat: Double, lon: Double, km: Double) = Area(lat, lon, lat, lon).reach(km, km)
    }
}

/** Campsites, motorhome parking, water, toilets and dump stations from OpenStreetMap. Same service and rules as [Chargers]. */
object Places {
    /** How far one search reaches to each side, at least and at most, in km. Rare things are searched for in a whole country at a time. Null is chargers. */
    private fun reach(k: Place.Kind?): Pair<Double, Double> = when (k) {
        Place.Kind.CAMP, Place.Kind.MOTORHOME, Place.Kind.DUMP -> 50.0 to 260.0
        Place.Kind.WATER, Place.Kind.TOILET -> 12.0 to 25.0
        null -> 25.0 to 60.0
    }

    /** The area to search for a view: some way past its edges, so there is something to move into. */
    fun searched(k: Place.Kind?, view: Area) = reach(k).let { (min, max) -> view.inner(1.6).reach(min, max) }

    /** What must have been searched already for a view to need nothing new. Always inside [searched]. */
    fun needed(k: Place.Kind?, view: Area) = reach(k).let { (min, max) -> view.reach(min * .3, max * .65) }

    /** One question for several kinds, each with its own area. */
    fun query(want: Map<Place.Kind, Area>): String = "[out:json][timeout:40];(" + want.entries.joinToString("") { (k, a) ->
        when (k) {
            Place.Kind.CAMP -> listOf("[\"tourism\"=\"camp_site\"]")
            Place.Kind.MOTORHOME -> listOf("[\"tourism\"=\"caravan_site\"]", "[\"motorhome\"=\"designated\"][\"amenity\"=\"parking\"]", "[\"motorhome\"=\"yes\"][\"amenity\"=\"parking\"]")
            Place.Kind.WATER -> listOf("[\"amenity\"=\"drinking_water\"]")
            Place.Kind.TOILET -> listOf("[\"amenity\"=\"toilets\"]")
            Place.Kind.DUMP -> listOf("[\"amenity\"=\"sanitary_dump_station\"]")
        }.joinToString("") { "nwr$it($a);" }
    } + ");out center tags 5000;"

    suspend fun find(want: Map<Place.Kind, Area>, fromLat: Double, fromLon: Double): List<Place> =
        withContext(Dispatchers.IO) { parse(Chargers.fetch(query(want)), fromLat, fromLon) }

    /** Nearest to the user first. */
    fun parse(json: String, fromLat: Double, fromLon: Double): List<Place> {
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
            if (t.optString("access") in setOf("private", "no") || t.optString("group_only") == "yes" || t.optString("backcountry") == "yes" || t.optString("disused") == "yes") return@mapNotNull null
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
        }.distinctBy { Triple(it.kind, it.lat, it.lon) }.sortedBy { it.km }
    }
}

/** Pins that would lie on top of each other, drawn as one. [x] and [y] are fractions of the world map, as in [Camera]. */
class Cluster(first: MapPoint, val x: Double, val y: Double) {
    val points = mutableListOf(first)

    companion object {
        /** Closer than this every pin is shown by itself. */
        const val ALL = 14.0
        fun of(points: List<MapPoint>, zoom: Double, tileDp: Double, gapDp: Double = 44.0): List<Cluster> {
            val gap = if (zoom >= ALL) 0.0 else gapDp / (tileDp * 2.0.pow(zoom))
            val out = ArrayList<Cluster>()
            points.forEach { p ->
                val x = Camera.x(p.lon); val y = Camera.y(p.lat)
                val near = if (gap == 0.0) null else out.firstOrNull { kotlin.math.abs(it.x - x) < gap && hypot(it.x - x, it.y - y) < gap }
                if (near != null) near.points += p else out += Cluster(p, x, y)
            }
            return out
        }
    }
}
