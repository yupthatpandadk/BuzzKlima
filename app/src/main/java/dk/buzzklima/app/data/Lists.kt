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

object PackStore {
    const val SLEEP = 0; const val POWER = 1; const val KITCHEN = 2; const val CARE = 3; const val EXTRA = 4
    val builtIn = linkedMapOf(
        "bed" to (SLEEP to R.string.pk_bed), "bags" to (SLEEP to R.string.pk_bags), "covers" to (SLEEP to R.string.pk_covers),
        "socks" to (SLEEP to R.string.pk_socks), "blocks" to (SLEEP to R.string.pk_blocks),
        "charger" to (POWER to R.string.pk_charger), "cable" to (POWER to R.string.pk_cable), "cards" to (POWER to R.string.pk_cards), "torch" to (POWER to R.string.pk_torch),
        "water" to (KITCHEN to R.string.pk_water), "stove" to (KITCHEN to R.string.pk_stove), "coffee" to (KITCHEN to R.string.pk_coffee), "trash" to (KITCHEN to R.string.pk_trash),
        "aid" to (CARE to R.string.pk_aid), "paper" to (CARE to R.string.pk_paper),
    )
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow<List<PackItem>>(emptyList())
    val flow: StateFlow<List<PackItem>> get() = _flow

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("pack", Context.MODE_PRIVATE)
        _flow.value = try {
            val a = JSONArray(prefs.getString("items", null) ?: throw IllegalStateException())
            (0 until a.length()).map { i -> a.getJSONObject(i).let { PackItem(it.optString("id"), it.optString("n"), it.optInt("g"), it.optBoolean("p")) } }
        } catch (e: Exception) { builtIn.map { (id, v) -> PackItem(id, "", v.first, false) } }
    }

    @Synchronized
    fun update(block: (List<PackItem>) -> List<PackItem>) {
        val l = block(_flow.value).take(200)
        _flow.value = l
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("id", it.id).put("n", it.name).put("g", it.group).put("p", it.packed)) }
        prefs.edit().putString("items", a.toString()).apply()
    }
}

data class Spot(val name: String, val lat: Double, val lon: Double, val at: Long)

/** Saved camp spots. Positions never leave the phone. */
object SpotStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow<List<Spot>>(emptyList())
    val flow: StateFlow<List<Spot>> get() = _flow

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("spots", Context.MODE_PRIVATE)
        _flow.value = try {
            val a = JSONArray(prefs.getString("items", "[]"))
            (0 until a.length()).map { i -> a.getJSONObject(i).let { Spot(it.getString("n"), it.getDouble("lat"), it.getDouble("lon"), it.getLong("at")) } }
        } catch (e: Exception) { emptyList() }
    }

    @Synchronized
    fun update(block: (List<Spot>) -> List<Spot>) {
        val l = block(_flow.value).take(200)
        _flow.value = l
        val a = JSONArray(); l.forEach { a.put(JSONObject().put("n", it.name).put("lat", it.lat).put("lon", it.lon).put("at", it.at)) }
        prefs.edit().putString("items", a.toString()).apply()
    }
}
