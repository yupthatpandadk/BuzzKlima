package dk.buzzklima.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.abs
import kotlin.math.sqrt

/** One finished night. */
data class SessionRecord(
    val start: Long,
    val end: Long,
    val startBattery: Int,
    val endBattery: Int,
    val insideTemp: Double,
    val outsideTemp: Double,
    val restarts: Int,
    val failures: Int,
) {
    val hours: Double get() = (end - start) / 3_600_000.0
    val used: Int get() = startBattery - endBattery
    /** Charging during the night (or unknown battery) makes the record useless for the model. */
    val usable: Boolean get() = startBattery >= 0 && endBattery >= 0 && used >= 0 && hours >= 0.5
    val charged: Boolean get() = startBattery >= 0 && endBattery > startBattery
    val perHour: Double get() = if (hours > 0) used / hours else 0.0
    val tempDiff: Double get() = abs(insideTemp - outsideTemp)

    fun toJson() = JSONObject().apply {
        put("start", start); put("end", end); put("sb", startBattery); put("eb", endBattery)
        put("in", insideTemp); put("out", outsideTemp); put("r", restarts); put("f", failures)
    }

    companion object {
        fun fromJson(o: JSONObject) = SessionRecord(
            o.getLong("start"), o.getLong("end"), o.getInt("sb"), o.getInt("eb"),
            o.getDouble("in"), o.getDouble("out"), o.optInt("r"), o.optInt("f"),
        )
    }
}

/** Battery use model: %/hour = a + b * |inside - outside|. */
data class UsageModel(val a: Double, val b: Double, val sessions: Int, val plusMinus: Double) {
    fun perHour(inside: Double, outside: Double) = (a + b * abs(inside - outside)).coerceAtLeast(0.1)
    fun forecast(hours: Double, inside: Double, outside: Double) = perHour(inside, outside) * hours

    companion object {
        val DEFAULT = UsageModel(0.43, 0.09, 0, 1.0)

        fun fit(records: List<SessionRecord>): UsageModel {
            val r = records.filter { it.usable }
            if (r.isEmpty()) return DEFAULT
            val n = r.size
            val xs = r.map { it.tempDiff }
            val ys = r.map { it.perHour }
            val mx = xs.average()
            val sxx = xs.sumOf { (it - mx) * (it - mx) }

            val model = if (n >= 3 && sxx > 4.0) {
                // Real linear regression once there is spread in the temperatures.
                val my = ys.average()
                val b = (xs.zip(ys).sumOf { (x, y) -> (x - mx) * (y - my) } / sxx).coerceIn(0.0, 1.0)
                UsageModel((my - b * mx).coerceAtLeast(0.0), b, n, 0.0)
            } else {
                // Few nights: keep the default shape, scale it to what was measured.
                val k = (r.sumOf { it.perHour } / r.sumOf { DEFAULT.perHour(it.insideTemp, it.outsideTemp) })
                    .coerceIn(0.3, 4.0)
                UsageModel(DEFAULT.a * k, DEFAULT.b * k, n, 0.0)
            }
            val rms = sqrt(r.sumOf { val e = it.used - model.forecast(it.hours, it.insideTemp, it.outsideTemp); e * e } / n)
            return model.copy(plusMinus = rms.coerceAtLeast(1.0))
        }
    }
}

object StatsStore {
    private lateinit var file: File
    private val _flow = MutableStateFlow<List<SessionRecord>>(emptyList())
    val flow: StateFlow<List<SessionRecord>> get() = _flow
    val model: UsageModel get() = UsageModel.fit(_flow.value)

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "sessions.json")
        _flow.value = try {
            val arr = JSONArray(file.readText())
            (0 until arr.length()).map { SessionRecord.fromJson(arr.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
    }

    fun add(r: SessionRecord) = merge(listOf(r))

    /** Adds nights that aren't here yet. */
    @Synchronized
    fun merge(more: List<SessionRecord>) {
        val list = (more + _flow.value).distinctBy { it.start }.sortedByDescending { it.start }.take(200)
        _flow.value = list
        val arr = JSONArray(); list.forEach { arr.put(it.toJson()) }
        file.writeText(arr.toString())
    }

    @Synchronized
    fun clear() { _flow.value = emptyList(); file.delete() }
}
