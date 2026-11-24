package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * A saved setup picked with one tap. Covers temperature and the safety features —
 * not start/end times, which change from night to night.
 */
data class Preset(
    val id: String,
    val name: String,
    val targetTemp: Double,
    val nightTempEnabled: Boolean,
    val nightDrop: Int,
    val batteryGuardEnabled: Boolean,
    val batteryLimit: Int,
    val animalMode: Boolean,
    val builtIn: Boolean = false,
) {
    fun matches(s: Settings) =
        s.targetTemp == targetTemp && s.nightTempEnabled == nightTempEnabled &&
            (!nightTempEnabled || s.nightDrop == nightDrop) &&
            s.batteryGuardEnabled == batteryGuardEnabled &&
            (!batteryGuardEnabled || s.batteryLimit == batteryLimit) &&
            s.animalMode == animalMode

    /** Animal mode turns the wake alarm on (Settings sanitize enforces that too). */
    fun applyTo(s: Settings) = s.copy(
        targetTemp = targetTemp, nightTempEnabled = nightTempEnabled, nightDrop = nightDrop,
        batteryGuardEnabled = batteryGuardEnabled, batteryLimit = batteryLimit,
        animalMode = animalMode, wakeAlarm = s.wakeAlarm || animalMode,
    )

    fun toJson() = JSONObject().apply {
        put("id", id); put("name", name); put("t", targetTemp); put("ne", nightTempEnabled); put("nd", nightDrop)
        put("be", batteryGuardEnabled); put("bl", batteryLimit); put("am", animalMode)
    }

    companion object {
        fun fromJson(o: JSONObject) = Preset(
            o.getString("id"), o.getString("name"), o.getDouble("t"), o.getBoolean("ne"), o.getInt("nd"),
            o.getBoolean("be"), o.getInt("bl"), o.getBoolean("am"),
        )

        fun from(s: Settings, name: String) = Preset(
            "u" + System.currentTimeMillis(), name.trim().take(24), s.targetTemp, s.nightTempEnabled, s.nightDrop,
            s.batteryGuardEnabled, s.batteryLimit, s.animalMode,
        )
    }
}

object PresetStore {
    private lateinit var prefs: SharedPreferences
    private val _custom = MutableStateFlow<List<Preset>>(emptyList())
    val custom: StateFlow<List<Preset>> get() = _custom

    /** Built-in presets; names are looked up per language in the UI by id. */
    val builtIns = listOf(
        Preset("night", "", 21.0, nightTempEnabled = true, nightDrop = 1, batteryGuardEnabled = true, batteryLimit = 30, animalMode = false, builtIn = true),
        Preset("cold", "", 22.5, nightTempEnabled = true, nightDrop = 1, batteryGuardEnabled = true, batteryLimit = 25, animalMode = false, builtIn = true),
        Preset("dog", "", 20.0, nightTempEnabled = false, nightDrop = 1, batteryGuardEnabled = true, batteryLimit = 35, animalMode = true, builtIn = true),
    )

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("presets", Context.MODE_PRIVATE)
        _custom.value = try {
            val a = JSONArray(prefs.getString("list", "[]"))
            (0 until a.length()).map { Preset.fromJson(a.getJSONObject(it)) }
        } catch (e: Exception) { emptyList() }
    }

    @Synchronized
    fun save(p: Preset) { write(_custom.value.filterNot { it.id == p.id } + p) }

    @Synchronized
    fun delete(id: String) { write(_custom.value.filterNot { it.id == id }) }

    private fun write(list: List<Preset>) {
        _custom.value = list.take(12)
        val a = JSONArray(); _custom.value.forEach { a.put(it.toJson()) }
        prefs.edit().putString("list", a.toString()).apply()
    }
}
