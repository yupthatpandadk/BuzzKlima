package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** Last values read from the car or typed in (battery, range, outside temp, town). */
data class CarStatus(
    val battery: Int = -1,
    val range: Int = -1,
    val outside: Double? = null,
    val place: String = "",
    val at: Long = 0,            // when the car had these values
    val entered: Boolean = false, // typed in by the user
    val placeAt: Long = 0,       // when the town was read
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
            entered = prefs.getBoolean("entered", false),
            placeAt = prefs.getLong("placeAt", 0),
        )
    }

    /** A new level without a range: the old range would make the drive to a charger look too easy. */
    internal fun scaledRange(o: CarStatus, battery: Int): Int =
        if (battery < 0 || o.range <= 0 || o.battery <= 0) o.range else o.range * battery / o.battery

    var listener: (() -> Unit)? = null

    /** Merge new readings; unknown values (-1 / null / blank) keep the previous ones. */
    @Synchronized
    fun update(battery: Int, range: Int, outside: Double?, place: String?, at: Long = System.currentTimeMillis(), entered: Boolean = false) {
        val o = _flow.value
        val n = CarStatus(
            battery = if (battery >= 0) battery else o.battery,
            range = if (range >= 0) range else scaledRange(o, battery),
            outside = outside ?: o.outside,
            place = place?.takeIf { it.isNotBlank() } ?: o.place,
            at = if (battery >= 0 || range >= 0 || outside != null) at else o.at,
            entered = if (battery >= 0) entered else o.entered,
            placeAt = if (place.isNullOrBlank()) o.placeAt else at,
        )
        _flow.value = n
        prefs.edit().putInt("battery", n.battery).putInt("range", n.range)
            .apply { if (n.outside != null) putFloat("outside", n.outside.toFloat()) }
            .putString("place", n.place).putLong("at", n.at).putBoolean("entered", n.entered).putLong("placeAt", n.placeAt).apply()
        try { listener?.invoke() } catch (_: Exception) {}
    }
}
