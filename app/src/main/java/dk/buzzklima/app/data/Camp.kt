package dk.buzzklima.app.data

import kotlin.math.asin
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt

/** Battery questions for a night in the van. No Android code here, so it can be tested. */
object Camp {
    /** Range per battery percent when the car hasn't told us: a loaded Buzz in winter. */
    const val KM_PER_PERCENT = 2.7
    const val SAFETY = 10

    enum class Verdict { GOOD, TIGHT, SHORT, GUARD }

    data class Night(
        val end: Double,        // expected battery at the end
        val floor: Int,         // lowest battery that is still fine
        val need: Int,          // battery needed to reach a charger
        val verdict: Verdict,
        val warmest: Double?,   // warmest setting that is safe, when the chosen one isn't
        val nights: Int,        // nights like this one before the floor is reached
    )

    /** Battery needed to drive [km], from the car's own range when known, plus a safety margin. */
    fun need(km: Int, battery: Int, range: Int): Int {
        val perPercent = if (battery >= 10 && range > 0) range.toDouble() / battery else KM_PER_PERCENT
        return (ceil(km / perPercent).toInt() + SAFETY).coerceAtMost(95)
    }

    /** How far off the forecast can reasonably be, in percentage points. */
    fun margin(model: UsageModel, forecast: Double) =
        if (model.sessions < 3) maxOf(1.0, forecast * 0.35) else maxOf(model.plusMinus, forecast * 0.15)

    fun night(battery: Int, hours: Double, target: Double, outside: Double, model: UsageModel, need: Int, guard: Int?): Night {
        val floor = maxOf(need, guard ?: 0)
        val use = model.forecast(hours, target, outside)
        val end = battery - use
        fun safeAt(t: Double): Boolean { val u = model.forecast(hours, t, outside); return battery - u - margin(model, u) >= floor }
        val verdict = when {
            guard != null && end < guard -> Verdict.GUARD
            end < need -> Verdict.SHORT
            end - margin(model, use) < need -> Verdict.TIGHT
            else -> Verdict.GOOD
        }
        val warmest = if (verdict == Verdict.GOOD) null
        else generateSequence(target - 0.5) { it - 0.5 }.takeWhile { it >= Settings.MIN_TEMP }.firstOrNull(::safeAt)
        val nights = if (end < floor) 0 else (1 + kotlin.math.floor((end - floor) / use.coerceAtLeast(0.1)).toInt()).coerceAtMost(7)
        return Night(end.coerceAtLeast(0.0), floor, need, verdict, warmest, nights)
    }
}

/** How a finished night went. */
data class NightReport(val used: Int, val left: Int, val need: Int, val starts: Int, val failures: Int) {
    val reaches: Boolean get() = left >= need

    companion object {
        /** Null when the battery wasn't read, or it was only a rehearsal or a false start. */
        fun from(st: SessionState, chargerKm: Int): NightReport? {
            if (st.active || st.test || st.endedAt == 0L || st.restarts < 2 || st.startBattery < 0 || st.lastBattery < 0) return null
            return NightReport((st.startBattery - st.lastBattery).coerceAtLeast(0), st.lastBattery,
                Camp.need(chargerKm, st.lastBattery, st.lastRange), st.restarts, st.failures)
        }
    }
}

/** Sun and moon, worked out on the phone. */
object Sky {
    private const val R = Math.PI / 180
    private const val MIN = 60_000L

    /** Height of the sun in degrees; rise and set times are good to about a minute. */
    fun sunHeight(lat: Double, lon: Double, t: Long): Double {
        val d = t / 86_400_000.0 - 10957.5
        val g = (357.529 + .98560028 * d) * R
        val l = (280.459 + .98564736 * d + 1.915 * sin(g) + .02 * sin(2 * g)) * R
        val e = (23.439 - 36e-8 * d) * R
        val ra = atan2(cos(e) * sin(l), cos(l))
        val dec = asin(sin(e) * sin(l))
        val h = (280.46062 + 360.98564737 * d + lon) * R - ra
        return asin(sin(lat * R) * sin(dec) + cos(lat * R) * cos(dec) * cos(h)) / R
    }

    /** First time after [from] the sun passes [deg] going down or up, or null within a day of none. */
    fun sunAt(lat: Double, lon: Double, from: Long, deg: Double, down: Boolean): Long? {
        var a = sunHeight(lat, lon, from)
        var t = from + MIN
        while (t < from + 24 * 60 * MIN) {
            val b = sunHeight(lat, lon, t)
            if (if (down) a >= deg && b < deg else a <= deg && b > deg) return t
            a = b; t += MIN
        }
        return null
    }

    /** 0 = new moon, 0.5 = full moon. */
    fun moonAge(t: Long): Double { val x = (t - 947_182_440_000L) / 86_400_000.0 / 29.530588853; return x - floor(x) }
    fun moonLit(age: Double): Int = ((1 - cos(age * 2 * Math.PI)) / 2 * 100).roundToInt()
}

/** How to level the van, from a phone lying flat with its top towards the front. */
data class Tilt(val side: Double, val pitch: Double, val lift: List<Int>) {   // lift: front left, front right, rear left, rear right, in cm
    val level: Boolean get() = kotlin.math.abs(side) < 0.6 && kotlin.math.abs(pitch) < 0.6
    val total: Double get() = sqrt(side * side + pitch * pitch)
    val most: Int get() = lift.indexOf(lift.max())

    companion object {
        const val TRACK = 1.60
        fun wheelbase(long: Boolean) = if (long) 3.24 else 2.99

        /** [x] > 0: the right side is higher. [y] > 0: the front is higher. */
        fun from(x: Double, y: Double, z: Double, zeroX: Double, zeroY: Double, wheelbase: Double): Tilt {
            val n = sqrt(x * x + y * y + z * z).takeIf { it > 0 } ?: 1.0
            val sx = (x / n - zeroX).coerceIn(-1.0, 1.0)
            val sy = (y / n - zeroY).coerceIn(-1.0, 1.0)
            val h = listOf(-1 to 1, 1 to 1, -1 to -1, 1 to -1).map { (s, f) -> s * sx * TRACK / 2 + f * sy * wheelbase / 2 }
            val top = h.max()
            return Tilt(asin(sx) / R, asin(sy) / R, h.map { ((top - it) * 100).roundToInt() })
        }
        private const val R = Math.PI / 180
    }
}
