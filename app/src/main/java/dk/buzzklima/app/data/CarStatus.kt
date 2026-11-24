package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Last values read from the Volkswagen app (battery, range, outside temp, town). */
data class CarStatus(
    val battery: Int = -1,
    val range: Int = -1,
    val outside: Double? = null,
    val place: String = "",
    val at: Long = 0,
)

object CarStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow(CarStatus())
    val flow: StateFlow<CarStatus> get() = _flow
    val value: CarStatus get() = _flow.value

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("car", Context.MODE_PRIVATE)
        _flow.value = CarStatus(
            battery = prefs.getInt("battery", -1),
            range = prefs.getInt("range", -1),
            outside = if (prefs.contains("outside")) prefs.getFloat("outside", 0f).toDouble() else null,
            place = prefs.getString("place", "") ?: "",
            at = prefs.getLong("at", 0),
        )
    }

    var listener: (() -> Unit)? = null

    /** Merge new readings; unknown values (-1 / null / blank) keep the previous ones. */
    @Synchronized
    fun update(battery: Int, range: Int, outside: Double?, place: String?) {
        val o = _flow.value
        val n = CarStatus(
            battery = if (battery >= 0) battery else o.battery,
            range = if (range >= 0) range else o.range,
            outside = outside ?: o.outside,
            place = place?.takeIf { it.isNotBlank() } ?: o.place,
            at = if (battery >= 0 || range >= 0 || outside != null) System.currentTimeMillis() else o.at,
        )
        _flow.value = n
        prefs.edit().putInt("battery", n.battery).putInt("range", n.range)
            .apply { if (n.outside != null) putFloat("outside", n.outside.toFloat()) }
            .putString("place", n.place).putLong("at", n.at).apply()
        try { listener?.invoke() } catch (_: Exception) {}
    }
}
