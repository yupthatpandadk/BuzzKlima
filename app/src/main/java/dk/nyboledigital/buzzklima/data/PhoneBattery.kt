package dk.nyboledigital.buzzklima.data

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager

/** The PHONE's own battery (not the car's). The night screen keeps the phone awake all night. */
data class PhonePower(val percent: Int, val charging: Boolean)

object PhoneBattery {
    const val ALARM_AT = 15     // ring the wake alarm if the phone gets this low without a charger
    const val WARN_AT = 25

    fun from(i: Intent?): PhonePower {
        if (i == null) return PhonePower(-1, false)
        val level = i.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val scale = i.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1)
        val plugged = i.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0
        return PhonePower(if (level >= 0) level * 100 / scale else -1, plugged)
    }

    /** Current state from the sticky battery broadcast (no receiver needed). */
    fun now(ctx: Context): PhonePower =
        from(ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED)))
}
