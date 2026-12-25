package dk.buzzklima.app.data

import android.content.Context
import dk.buzzklima.app.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream

/**
 * Everything the user made, in one zip file: spots, trips and their photos, lists, presets, nights and ordinary settings.
 *
 * Left out on purpose, both when saving and when loading: the Volkswagen sign-in, which app the climate control may press
 * buttons in, the button words, and animal mode. A file from somewhere else must not be able to change those.
 */
object Backup {
    private const val DATA = "backup.json"
    private const val APP = "BuzzKlima"
    private const val MAX_JSON = 5_000_000
    private const val MAX_PHOTO = 10_000_000
    private const val MAX_TOTAL = 1_500_000_000L

    /** Setting to its type: b(oolean), i(nt), f(loat), s(tring). Dates are left out; they are soon in the past. */
    private val settings = mapOf(
        "carName" to 's', "targetTemp" to 'f', "startLater" to 'b', "laterHour" to 'i', "laterMinute" to 'i', "endHour" to 'i', "endMinute" to 'i',
        "intervalMin" to 'i', "nightTempEnabled" to 'b', "nightDrop" to 'i', "batteryGuardEnabled" to 'b', "batteryLimit" to 'i',
        "wakeAlarm" to 'b', "wakeAlarmDelayMin" to 'i', "nightBrightness" to 'i', "autoDimAtNight" to 'b', "syncTemperature" to 'b',
        "outsideTemp" to 'f', "weatherEnabled" to 'b', "weatherPlace" to 's', "chargerKm" to 'i', "eveningCheck" to 'b',
        "longVan" to 'b', "levelX" to 'f', "levelY" to 'f',
    )
    private val photo = Regex("[0-9]{1,20}(_[0-9]{1,4})?\\.jpg")
    fun photoName(s: String) = photo.matches(s)

    data class Content(val spots: List<Spot>, val trips: List<Trip>, val pack: List<PackItem>?, val leave: List<PackItem>?,
        val nights: List<SessionRecord>, val presets: List<Preset>, val settings: Map<String, Any>)

    // ---- saving

    fun save(ctx: Context, out: OutputStream) {
        val prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).all
        val c = Content(SpotStore.flow.value, TripStore.flow.value, PackStore.flow.value, LeaveStore.flow.value, StatsStore.flow.value,
            PresetStore.custom.value, prefs.filterKeys { it in settings }.mapNotNull { (k, v) -> v?.let { k to it } }.toMap())
        pack(c, out, SpotStore.dir, TripStore.dir)
    }

    fun pack(c: Content, out: OutputStream, spotDir: File, tripDir: File) = ZipOutputStream(out.buffered()).use { z ->
        z.putNextEntry(ZipEntry(DATA)); z.write(toJson(c).toByteArray()); z.closeEntry()
        fun photos(folder: String, dir: File, names: List<String>) = names.filter(::photoName).distinct().forEach { n ->
            val f = File(dir, n)
            if (f.exists()) { z.putNextEntry(ZipEntry("$folder/$n")); f.inputStream().use { it.copyTo(z) }; z.closeEntry() }
        }
        photos("spots", spotDir, c.spots.map { it.photo }); photos("trips", tripDir, c.trips.flatMap { it.photos })
    }

    fun toJson(c: Content): String = JSONObject().put("app", APP).put("version", 1)
        .put("spots", JSONArray(SpotStore.write(c.spots))).put("trips", JSONArray(TripStore.write(c.trips)))
        .put("pack", c.pack?.let { JSONArray(ItemStore.write(it)) }).put("leave", c.leave?.let { JSONArray(ItemStore.write(it)) })
        .put("nights", JSONArray().also { a -> c.nights.forEach { a.put(it.toJson()) } })
        .put("presets", JSONArray().also { a -> c.presets.forEach { a.put(it.toJson()) } })
        .put("settings", JSONObject().also { o -> c.settings.forEach { (k, v) -> o.put(k, if (v is Float) v.toDouble() else v) } })
        .toString()

    // ---- loading

    /** Throws if this isn't a backup. */
    fun fromJson(text: String): Content {
        val o = JSONObject(text)
        if (o.optString("app") != APP) throw IOException("not a backup from this app")
        if (o.optInt("version") != 1) throw IOException("made by a newer version")
        fun <T> list(key: String, read: (JSONObject) -> T): List<T> = o.optJSONArray(key)?.let { a -> (0 until minOf(a.length(), 200)).map { read(a.getJSONObject(it)) } } ?: emptyList()
        val s = o.optJSONObject("settings") ?: JSONObject()
        return Content(
            SpotStore.parse((o.optJSONArray("spots") ?: JSONArray()).toString()), TripStore.parse((o.optJSONArray("trips") ?: JSONArray()).toString()),
            o.optJSONArray("pack")?.let { ItemStore.parse(it.toString()) }, o.optJSONArray("leave")?.let { ItemStore.parse(it.toString()) },
            list("nights") { SessionRecord.fromJson(it) }, list("presets") { Preset.fromJson(it) },
            settings.mapNotNull { (k, type) ->
                val v = s.opt(k)
                when {
                    type == 'b' && v is Boolean -> v
                    type == 'i' && v is Number -> v.toInt()
                    type == 'f' && v is Number && v.toDouble().isFinite() -> v.toFloat()
                    type == 's' && v is String -> v.take(60)
                    else -> null
                }?.let { k to it }
            }.toMap(),
        )
    }

    /** Unpacks photos to [temp]/spots and [temp]/trips and returns the rest. Only names the app itself could have made are used. */
    fun unpack(input: InputStream, temp: File): Content {
        var json: String? = null
        var total = 0L
        ZipInputStream(input.buffered()).use { z ->
            while (true) {
                val e = z.nextEntry ?: break
                val (folder, name) = e.name.split('/').let { if (it.size == 2) it[0] to it[1] else "" to e.name }
                val out: File? = if (folder in setOf("spots", "trips") && photoName(name)) File(temp, folder).apply { mkdirs() }.resolve(name) else null
                if (e.name == DATA) json = String(read(z, MAX_JSON))
                else if (out != null) { val b = read(z, MAX_PHOTO); total += b.size; if (total > MAX_TOTAL) throw IOException("too big"); out.writeBytes(b) }
            }
        }
        return fromJson(json ?: throw IOException("not a backup"))
    }

    private fun read(z: InputStream, max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream(); val b = ByteArray(16_384)
        while (true) { val n = z.read(b); if (n < 0) return out.toByteArray(); out.write(b, 0, n); if (out.size() > max) throw IOException("too big") }
    }

    /**
     * Spots, trips, presets and nights are added to what is here. The two lists and the settings are replaced.
     * Nothing changes unless the whole file could be read. Returns how many spots and trips were new.
     */
    fun load(ctx: Context, input: InputStream): Pair<Int, Int> {
        val temp = File(ctx.cacheDir, "restore").apply { deleteRecursively(); mkdirs() }
        try {
            val c = unpack(input, temp)
            for ((folder, dir) in listOf("spots" to SpotStore.dir, "trips" to TripStore.dir)) {
                dir.mkdirs()
                File(temp, folder).listFiles()?.forEach { f -> File(dir, f.name).let { if (!it.exists()) { f.copyTo(it); it.setLastModified(System.currentTimeMillis()) } } }
            }
            val spots = c.spots.filter { n -> SpotStore.flow.value.none { it.at == n.at && it.name == n.name } }
            val trips = c.trips.filter { n -> TripStore.flow.value.none { it.id == n.id } }
            if (spots.isNotEmpty()) SpotStore.update { (it + spots).sortedByDescending { s -> s.at } }
            if (trips.isNotEmpty()) TripStore.update { old -> old + (if (old.any { it.end == 0L }) trips.map { if (it.end == 0L) it.copy(end = System.currentTimeMillis()) else it } else trips) }
            c.pack?.let { l -> PackStore.update { l } }; c.leave?.let { l -> LeaveStore.update { l } }
            StatsStore.merge(c.nights); c.presets.forEach { PresetStore.save(it) }
            if (c.settings.isNotEmpty()) {
                ctx.getSharedPreferences("settings", Context.MODE_PRIVATE).edit().apply {
                    c.settings.forEach { (k, v) -> when (v) { is Boolean -> putBoolean(k, v); is Int -> putInt(k, v); is Float -> putFloat(k, v); is String -> putString(k, v) } }
                }.commit()
                SettingsStore.init(ctx)
                if (BuildConfig.CLIMATE) dk.buzzklima.app.camper.Evening.schedule(ctx)
            }
            return spots.size to trips.size
        } finally { temp.deleteRecursively() }
    }
}
