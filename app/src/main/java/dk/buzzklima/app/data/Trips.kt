package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.temporal.ChronoUnit

/** A trip with the van. [end] is 0 while it is going on. Spots and nights are found by their dates, not stored here. */
data class Trip(val id: Long, val name: String, val start: Long, val end: Long = 0, val note: String = "", val photos: List<String> = emptyList()) {
    private fun day(t: Long): LocalDate = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).toLocalDate()
    fun firstDay(): LocalDate = day(start)
    fun lastDay(now: Long): LocalDate = maxOf(day(if (end == 0L) now else end), firstDay())
    fun nights(now: Long): Int = ChronoUnit.DAYS.between(firstDay(), lastDay(now)).toInt()
    fun has(t: Long, now: Long) = day(t) in firstDay()..lastDay(now)

    fun spots(all: List<Spot>, now: Long) = all.filter { has(it.at, now) }.sortedBy { it.at }
    /** Battery used by the climate in the trip's nights: percent and number of nights, or null when none was measured. */
    fun used(all: List<SessionRecord>, now: Long): Pair<Int, Int>? =
        all.filter { it.usable && has(it.start, now) }.takeIf { it.isNotEmpty() }?.let { l -> l.sumOf { it.used } to l.size }

    /** Moves the first or last day; the last day never comes before the first, or after today. */
    fun shiftStart(days: Long, now: Long) = copy(start = move(start, days)).takeIf { it.firstDay() <= lastDay(now) } ?: this
    fun shiftEnd(days: Long, now: Long) = copy(end = move(end, days)).takeIf { end != 0L && day(it.end) in firstDay()..day(now) } ?: this
    private fun move(t: Long, days: Long) = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault()).plusDays(days).toInstant().toEpochMilli()
}

object TripStore {
    private lateinit var prefs: SharedPreferences
    lateinit var dir: File
        private set
    private val _flow = MutableStateFlow<List<Trip>>(emptyList())
    /** Newest first. */
    val flow: StateFlow<List<Trip>> get() = _flow

    fun init(ctx: Context) {
        dir = File(ctx.filesDir, "trips")
        prefs = ctx.getSharedPreferences("trips", Context.MODE_PRIVATE)
        _flow.value = try { parse(prefs.getString("items", "[]")!!) } catch (e: Exception) { emptyList() }
    }

    fun parse(json: String): List<Trip> = JSONArray(json).let { a ->
        (0 until minOf(a.length(), 200)).map { i -> a.getJSONObject(i).let { o ->
            val p = o.optJSONArray("p") ?: JSONArray()
            Trip(o.getLong("id"), o.getString("n").take(60), o.getLong("s"), o.optLong("e"), o.optString("no").take(1000),
                (0 until minOf(p.length(), MAX_PHOTOS)).map { p.optString(it) }.filter(Backup::photoName))
        } }
    }.distinctBy { it.id }

    fun write(l: List<Trip>): String = JSONArray().also { a -> l.forEach {
        a.put(JSONObject().put("id", it.id).put("n", it.name).put("s", it.start).put("e", it.end).put("no", it.note).put("p", JSONArray(it.photos)))
    } }.toString()

    @Synchronized
    fun update(block: (List<Trip>) -> List<Trip>) {
        val l = block(_flow.value).sortedByDescending { it.start }.take(200)
        _flow.value = l
        val used = l.flatMap { it.photos }.toSet()
        dir.listFiles()?.filter { it.name !in used && System.currentTimeMillis() - it.lastModified() > 60_000 }?.forEach { it.delete() }
        prefs.edit().putString("items", write(l)).apply()
    }

    /** Starts a trip today; one that was still going on ends. */
    fun begin(name: String, now: Long = System.currentTimeMillis()): Trip {
        val t = Trip(now, name.trim().take(60), now)
        update { l -> l.map { if (it.end == 0L) it.copy(end = now) else it } + t }
        return t
    }

    fun change(id: Long, block: (Trip) -> Trip) = update { l -> l.map { if (it.id == id) block(it) else it } }

    const val MAX_PHOTOS = 60
}
