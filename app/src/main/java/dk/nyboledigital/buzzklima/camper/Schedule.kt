package dk.nyboledigital.buzzklima.camper

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import dk.nyboledigital.buzzklima.data.Settings
import dk.nyboledigital.buzzklima.ui.NightActivity
import java.util.Calendar

object Schedule {
    const val ACTION_TICK = "dk.nyboledigital.buzzklima.TICK"
    const val ACTION_WATCHDOG = "dk.nyboledigital.buzzklima.WATCHDOG"
    const val ACTION_END = "dk.nyboledigital.buzzklima.END"
    private val CODES = mapOf(ACTION_TICK to 1, ACTION_WATCHDOG to 2, ACTION_END to 3)

    /** VW keeps climate on for about 30 minutes after each start. */
    const val CLIMATE_RUN_MS = 30 * 60_000L

    fun nextTime(hour: Int, minute: Int, after: Long): Long {
        val c = Calendar.getInstance().apply {
            timeInMillis = after
            set(Calendar.HOUR_OF_DAY, hour); set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }
        if (c.timeInMillis <= after) c.add(Calendar.DAY_OF_YEAR, 1)
        return c.timeInMillis
    }

    /**
     * A chosen date + clock time. If no date was chosen, or the chosen moment is already
     * past [after], it falls back to the next time the clock shows that time.
     */
    fun resolve(epochDay: Long, hour: Int, minute: Int, after: Long): Long {
        if (epochDay >= 0) {
            val t = java.time.LocalDate.ofEpochDay(epochDay).atTime(hour, minute)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (t > after) return t
        }
        return nextTime(hour, minute, after)
    }

    /** Shortest session the app accepts (start → end). */
    const val MIN_SESSION_MS = 15 * 60_000L

    fun plannedStart(s: Settings, now: Long = System.currentTimeMillis()): Long {
        if (!s.startLater) return now
        // A start time on the chosen day that passed less than 10 min ago means "now",
        // not "same time tomorrow".
        if (s.laterDate >= 0) {
            val t = java.time.LocalDate.ofEpochDay(s.laterDate).atTime(s.laterHour, s.laterMinute)
                .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            if (t <= now && now - t < 10 * 60_000L) return now
        }
        return resolve(s.laterDate, s.laterHour, s.laterMinute, now)
    }

    fun plannedEnd(s: Settings, start: Long) = resolve(s.endDate, s.endHour, s.endMinute, start)

    /** Night temperature: lower from 01:00 until one hour before the end time. */
    fun targetAt(s: Settings, time: Long, endAt: Long): Double {
        if (!s.nightTempEnabled) return s.targetTemp
        val c = Calendar.getInstance().apply { timeInMillis = time }
        val h = c.get(Calendar.HOUR_OF_DAY)
        val inNight = h in 1..11 && time < endAt - 60 * 60_000L
        return if (inNight) (s.targetTemp - s.nightDrop).coerceAtLeast(Settings.MIN_TEMP) else s.targetTemp
    }

    private fun pi(ctx: Context, action: String): PendingIntent =
        PendingIntent.getBroadcast(
            ctx, CODES.getValue(action),
            Intent(ctx, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    /** setAlarmClock = the most reliable timer Android has; it fires even in deep sleep (Doze). */
    fun set(ctx: Context, action: String, at: Long) {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val show = PendingIntent.getActivity(
            ctx, 10, Intent(ctx, NightActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        am.setAlarmClock(AlarmManager.AlarmClockInfo(at, show), pi(ctx, action))
    }

    fun cancel(ctx: Context, action: String) {
        ctx.getSystemService(AlarmManager::class.java).cancel(pi(ctx, action))
    }

    fun cancelAll(ctx: Context) = CODES.keys.forEach { cancel(ctx, it) }
}
