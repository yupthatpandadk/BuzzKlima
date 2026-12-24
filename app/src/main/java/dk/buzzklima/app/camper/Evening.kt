package dk.buzzklima.app.camper

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import dk.buzzklima.app.BuzzApp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.Camp
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.StatsStore
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.ui.MainActivity
import dk.buzzklima.app.ui.fmtTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.roundToInt

/** Every day at 18:00, if switched on: a notification when tonight looks too cold for the battery. */
object Evening {
    private const val HOUR = 18
    private const val NOTIF_ID = 4
    /** A battery reading older than this says little about tonight. */
    private const val MAX_READING_AGE = 24 * 3_600_000L

    private fun pi(ctx: Context) = PendingIntent.getBroadcast(
        ctx, 70, Intent(ctx, EveningReceiver::class.java), PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
    )

    /** Sets or clears tomorrow's (or today's) check. A few minutes late doesn't matter, so no exact alarm. */
    fun schedule(ctx: Context) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        if (!SettingsStore.value.eveningCheck) { am.cancel(pi(ctx)); return }
        am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Schedule.nextTime(HOUR, 0, System.currentTimeMillis()), pi(ctx))
    }

    suspend fun check(ctx: Context) {
        val s = SettingsStore.value; val car = CarStore.value
        val now = System.currentTimeMillis()
        if (!s.eveningCheck || SessionStore.value.active || car.battery < 0 || now - car.at > MAX_READING_AGE) return
        Weather.refresh(force = true)
        // "Start now" at 18:00 would mean a very long night, so assume bedtime at 22:00.
        val start = if (s.startLater) Schedule.plannedStart(s, now) else Schedule.nextTime(22, 0, now)
        val end = Schedule.plannedEnd(s, start)
        val outside = Weather.outsideFor(start, end)
        val n = Camp.night(car.battery, (end - start) / 3_600_000.0, s.targetTemp, outside, StatsStore.model,
            Camp.need(s.chargerKm, car.battery, car.range), if (s.batteryGuardEnabled) s.batteryLimit else null)
        RunLog.add("Evening check: ${n.verdict}, ${outside.roundToInt()}° outside, ${n.end.roundToInt()} % by morning")
        if (n.verdict == Camp.Verdict.GOOD) return
        val low = Weather.value.min(start, end) ?: outside
        val text = ctx.getString(R.string.evening_text, low.roundToInt(), n.end.roundToInt(), car.battery, fmtTime(car.at)) + " " +
            (n.warmest?.let { ctx.getString(R.string.v_better, String.format(java.util.Locale.getDefault(), "%.1f°", it)) } ?: ctx.getString(R.string.v_charge))
        val open = PendingIntent.getActivity(ctx, 71, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            NotificationManagerCompat.from(ctx).notify(NOTIF_ID, NotificationCompat.Builder(ctx, BuzzApp.CH_INFO)
                .setSmallIcon(R.drawable.ic_moon).setContentTitle(ctx.getString(R.string.evening_title))
                .setContentText(text).setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(open).setAutoCancel(true).build())
        } catch (_: SecurityException) {}
    }
}

class EveningReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        val app = ctx.applicationContext
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            // Android gives a receiver about 10 seconds.
            try { withTimeoutOrNull(9_000) { Evening.check(app) } } finally { Evening.schedule(app); done.finish() }
        }
    }
}
