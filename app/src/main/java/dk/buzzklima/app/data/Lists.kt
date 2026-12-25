package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import dk.buzzklima.app.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/** One thing to pack. Built-in things have an [id] so their name follows the phone's language. */
data class PackItem(val id: String, val name: String, val group: Int, val packed: Boolean)

/** A list of things to tick off, kept on the phone. */
abstract class ItemStore(private val file: String) {
    /** id to (group, name). */
    abstract val builtIn: Map<String, Pair<Int, Int>>
    /** Group for things the user adds. */
    abstract val extra: Int
    protected lateinit var prefs: SharedPreferences
    protected val _flow = MutableStateFlow<List<PackItem>>(emptyList())
    val flow: StateFlow<List<PackItem>> get() = _flow

    open fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences(file, Context.MODE_PRIVATE)
        _flow.value = try { parse(prefs.getString("items", null) ?: throw IllegalStateException()) }
        catch (e: Exception) { builtIn.map { (id, v) -> PackItem(id, "", v.first, false) } }
    }

    @Synchronized
    open fun update(block: (List<PackItem>) -> List<PackItem>) {
        val l = block(_flow.value).take(MAX)
        _flow.value = l
        prefs.edit().putString("items", write(l)).apply()
    }

    /**
     * Joins a list from someone else: things already here are ticked if the other person has packed them, new things
     * are added. Nothing is ever removed or unticked. Returns how many were added and ticked.
     */
    fun join(other: List<Pair<String, Boolean>>, label: (PackItem) -> String): Pair<Int, Int> {
        var added = 0; var ticked = 0
        update { old ->
            val l = old.toMutableList()
            other.forEachIndexed { n, (name, packed) ->
                val at = l.indexOfFirst { label(it).trim().equals(name, true) }
                if (at < 0) { if (l.size < MAX) { l += PackItem("u${System.currentTimeMillis()}_$n", name, extra, packed); added++ } }
                else if (packed && !l[at].packed) { l[at] = l[at].copy(packed = true); ticked++ }
            }
            l
        }
        return added to ticked
    }

    companion object {
        const val MAX = 200
        fun parse(json: String): List<PackItem> = JSONArray(json).let { a ->
            (0 until minOf(a.length(), MAX)).map { i -> a.getJSONObject(i).let { PackItem(it.optString("id").take(40), it.optString("n").take(60), it.optInt("g"), it.optBoolean("p")) } }
        }.filter { it.id.isNotEmpty() }.distinctBy { it.id }
        fun write(l: List<PackItem>): String = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("g", it.group).put("p", it.packed)) } }.toString()

        /** The list as text anyone can read, and that this app can read back. */
        fun toText(title: String, items: List<Pair<String, Boolean>>) =
            title + "\n\n" + items.joinToString("\n") { (n, p) -> (if (p) "☑ " else "☐ ") + n }

        private val line = Regex("""^\s*(☑|☐|✅|\[[xX ]?]|[-*•])\s*(.+?)\s*$""")
        fun fromText(text: String): List<Pair<String, Boolean>> = text.take(20_000).lines().mapNotNull { l ->
            line.find(l)?.let { it.groupValues[2].take(60) to (it.groupValues[1].lowercase() in setOf("☑", "✅", "[x]")) }
        }.distinctBy { it.first.lowercase() }.take(MAX)
    }
}

object PackStore : ItemStore("pack") {
    const val SLEEP = 0; const val POWER = 1; const val KITCHEN = 2; const val CARE = 3; const val EXTRA = 4
    override val extra = EXTRA
    override val builtIn = linkedMapOf(
        "bed" to (SLEEP to R.string.pk_bed), "bags" to (SLEEP to R.string.pk_bags), "covers" to (SLEEP to R.string.pk_covers),
        "socks" to (SLEEP to R.string.pk_socks), "blocks" to (SLEEP to R.string.pk_blocks),
        "charger" to (POWER to R.string.pk_charger), "cable" to (POWER to R.string.pk_cable), "cards" to (POWER to R.string.pk_cards), "torch" to (POWER to R.string.pk_torch),
        "water" to (KITCHEN to R.string.pk_water), "stove" to (KITCHEN to R.string.pk_stove), "coffee" to (KITCHEN to R.string.pk_coffee), "trash" to (KITCHEN to R.string.pk_trash),
        "aid" to (CARE to R.string.pk_aid), "paper" to (CARE to R.string.pk_paper),
    )
}

/** What to check before driving off. Used again at every stop, so old ticks disappear by themselves. */
object LeaveStore : ItemStore("leave") {
    const val OUTSIDE = 0; const val INSIDE = 1; const val EXTRA = 2
    private const val FORGET_MS = 6 * 3_600_000L
    override val extra = EXTRA
    override val builtIn = linkedMapOf(
        "lv_cable" to (OUTSIDE to R.string.lv_cable), "lv_blocks" to (OUTSIDE to R.string.lv_blocks), "lv_awning" to (OUTSIDE to R.string.lv_awning),
        "lv_bikes" to (OUTSIDE to R.string.lv_bikes), "lv_trash" to (OUTSIDE to R.string.lv_trash),
        "lv_gas" to (INSIDE to R.string.lv_gas), "lv_loose" to (INSIDE to R.string.lv_loose), "lv_covers" to (INSIDE to R.string.lv_covers),
        "lv_windows" to (INSIDE to R.string.lv_windows), "lv_seats" to (INSIDE to R.string.lv_seats),
    )

    override fun init(ctx: Context) { super.init(ctx); forget() }

    override fun update(block: (List<PackItem>) -> List<PackItem>) {
        super.update(block)
        prefs.edit().putLong("at", System.currentTimeMillis()).apply()
    }

    /** Yesterday's ticks say nothing about today. */
    fun forget(now: Long = System.currentTimeMillis()) {
        if (flow.value.any { it.packed } && now - prefs.getLong("at", 0) !in 0..FORGET_MS) update { l -> l.map { it.copy(packed = false) } }
    }
}

/** A smaller copy in [dir], without the position and other details cameras put in photo files. Null if it can't be read. */
fun importPhoto(ctx: Context, uri: android.net.Uri, dir: java.io.File): String? = try {
    val bmp = android.graphics.ImageDecoder.decodeBitmap(android.graphics.ImageDecoder.createSource(ctx.contentResolver, uri)) { d, info, _ ->
        val scale = 1280f / maxOf(info.size.width, info.size.height)
        if (scale < 1) d.setTargetSize((info.size.width * scale).toInt().coerceAtLeast(1), (info.size.height * scale).toInt().coerceAtLeast(1))
        d.allocator = android.graphics.ImageDecoder.ALLOCATOR_SOFTWARE
    }
    val name = "${System.currentTimeMillis()}_${(100..999).random()}.jpg"
    dir.mkdirs()
    java.io.File(dir, name).outputStream().use { bmp.compress(android.graphics.Bitmap.CompressFormat.JPEG, 82, it) }
    name
} catch (e: Exception) { null }

/** [photo] is a file name in the app's own folder, or empty. [stars] 0 means not rated. */
data class Spot(val name: String, val lat: Double, val lon: Double, val at: Long, val stars: Int = 0, val note: String = "", val photo: String = "")

/** Saved camp spots. Positions never leave the phone. */
object SpotStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow<List<Spot>>(emptyList())
    val flow: StateFlow<List<Spot>> get() = _flow

    lateinit var dir: java.io.File
        private set

    fun photo(s: Spot): java.io.File? = s.photo.takeIf { it.isNotEmpty() }?.let { java.io.File(dir, it) }?.takeIf { it.exists() }

    fun importPhoto(ctx: Context, uri: android.net.Uri): String? = importPhoto(ctx, uri, dir)

    fun init(ctx: Context) {
        dir = java.io.File(ctx.filesDir, "spots")
        prefs = ctx.getSharedPreferences("spots", Context.MODE_PRIVATE)
        _flow.value = try { parse(prefs.getString("items", "[]")!!) } catch (e: Exception) { emptyList() }
    }

    fun parse(json: String): List<Spot> = JSONArray(json).let { a ->
        (0 until minOf(a.length(), 200)).map { i -> a.getJSONObject(i).let { Spot(it.getString("n").take(60), it.getDouble("lat"), it.getDouble("lon"), it.getLong("at"),
            it.optInt("st").coerceIn(0, 5), it.optString("no").take(300), it.optString("ph").takeIf(Backup::photoName) ?: "") } }
    }.filter { it.lat in -90.0..90.0 && it.lon in -180.0..180.0 }

    fun write(l: List<Spot>): String = JSONArray().also { a -> l.forEach { a.put(JSONObject().put("n", it.name).put("lat", it.lat).put("lon", it.lon).put("at", it.at)
        .put("st", it.stars).put("no", it.note).put("ph", it.photo)) } }.toString()

    @Synchronized
    fun update(block: (List<Spot>) -> List<Spot>) {
        val l = block(_flow.value).take(200)
        _flow.value = l
        // Photos nobody points at any more.
        val used = l.map { it.photo }.toSet()
        dir.listFiles()?.filter { it.name !in used && System.currentTimeMillis() - it.lastModified() > 60_000 }?.forEach { it.delete() }
        prefs.edit().putString("items", write(l)).apply()
    }
}
