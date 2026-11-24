package dk.nyboledigital.buzzklima.camper

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dk.nyboledigital.buzzklima.data.RunLog
import dk.nyboledigital.buzzklima.data.SessionStore

/** Alarm fired → hand the work to the foreground service. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val action = intent.action ?: return
        CamperService.send(ctx, action)
    }
}

/**
 * Phone restarted (or app updated) during a session: the scheduled alarms are gone.
 * Resume the session and warn loudly, because we can't know if the climate is still on.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val st = SessionStore.value
        if (!st.active) return
        RunLog.add("Phone restarted during a session — resuming")
        CamperService.send(ctx, CamperService.ACTION_RESUME)
    }
}
