package dk.buzzklima.app.surfaces

import android.content.Context
import dk.buzzklima.app.camper.Schedule
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.Readiness

/** Shared rules for starting camper mode from outside the app (tile, widget). */
object QuickStart {
    const val EXTRA = "quick_action"
    const val START = "start"
    const val STOP = "stop"

    /**
     * Starting without opening the main screen is only allowed when everything is set up,
     * the times make sense, and animal mode is off (animal mode always asks for confirmation).
     */
    fun canStart(ctx: Context): Boolean {
        val s = SettingsStore.value
        if (s.animalMode) return false
        if (!Readiness.allOk(ctx, s.vwPackage)) return false
        val start = Schedule.plannedStart(s)
        return Schedule.plannedEnd(s, start) - start >= Schedule.MIN_SESSION_MS
    }
}
