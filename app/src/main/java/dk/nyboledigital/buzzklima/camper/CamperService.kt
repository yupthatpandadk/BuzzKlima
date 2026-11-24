package dk.nyboledigital.buzzklima.camper

import android.app.KeyguardManager
import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dk.nyboledigital.buzzklima.BuzzApp
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.automation.VwAutomator
import dk.nyboledigital.buzzklima.data.Phase
import dk.nyboledigital.buzzklima.data.RunLog
import dk.nyboledigital.buzzklima.data.SessionRecord
import dk.nyboledigital.buzzklima.data.SessionStore
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.data.StatsStore
import dk.nyboledigital.buzzklima.data.CarStore
import dk.nyboledigital.buzzklima.data.Weather
import dk.nyboledigital.buzzklima.ui.AlarmActivity
import dk.nyboledigital.buzzklima.ui.NightActivity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.text.DateFormat
import java.util.Date

/**
 * Runs all night as a foreground service. Every restart is scheduled with an
 * exact alarm, every restart is verified, and a separate watchdog alarm rings
 * if the climate has not been confirmed running for too long.
 */
class CamperService : Service() {

    companion object {
        const val ACTION_START = "dk.nyboledigital.buzzklima.START"
        const val ACTION_STOP = "dk.nyboledigital.buzzklima.STOP"
        const val ACTION_RESUME = "dk.nyboledigital.buzzklima.RESUME"
        const val ACTION_ALARM_OFF = "dk.nyboledigital.buzzklima.ALARM_OFF"
        private const val NOTIF_ID = 1
        private const val ALARM_NOTIF_ID = 2
        private const val INFO_NOTIF_ID = 3
        private const val RETRY_MS = 60_000L
        private const val MAX_QUICK_RETRIES = 3

        fun send(ctx: Context, action: String) {
            ContextCompat.startForegroundService(ctx, Intent(ctx, CamperService::class.java).setAction(action))
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    // ---------- the PHONE's battery: the night screen keeps it awake all night ----------
    private var phoneLowAlarmed = false
    private var phoneLowWarned = false
    private val phoneBattery = object : android.content.BroadcastReceiver() {
        override fun onReceive(c: Context, i: Intent) {
            if (!SessionStore.value.active) return
            val p = dk.nyboledigital.buzzklima.data.PhoneBattery.from(i)
            if (p.percent < 0) return
            if (p.charging || p.percent > dk.nyboledigital.buzzklima.data.PhoneBattery.WARN_AT + 5) {
                phoneLowAlarmed = false; phoneLowWarned = false; return
            }
            if (p.percent <= dk.nyboledigital.buzzklima.data.PhoneBattery.ALARM_AT && !phoneLowAlarmed) {
                phoneLowAlarmed = true
                RunLog.add("Phone battery low: ${p.percent} %")
                raiseAlarm(getString(R.string.alarm_phone_low, p.percent))
            } else if (p.percent <= dk.nyboledigital.buzzklima.data.PhoneBattery.WARN_AT && !phoneLowWarned) {
                phoneLowWarned = true
                info(getString(R.string.warn_phone_low, p.percent))
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this, phoneBattery, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
    private val tickLock = Mutex()

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Must call startForeground right away on every start.
        ServiceCompat.startForeground(
            this, NOTIF_ID, buildNotification(),
            if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0,
        )
        when (intent?.action) {
            ACTION_START -> startSession()
            ACTION_STOP -> finishSession(getString(R.string.reason_stopped_by_you))
            ACTION_RESUME -> resume()
            ACTION_ALARM_OFF -> alarmOff()
            Schedule.ACTION_TICK -> scope.launch { tick() }
            Schedule.ACTION_WATCHDOG -> watchdog()
            Schedule.ACTION_END -> finishSession(getString(R.string.reason_end_time))
            null -> resume()   // restarted by the system after being killed
        }
        if (!SessionStore.value.active && WakeAlarm.ringing.value == null) stopSelfSafely()
        return START_STICKY
    }

    override fun onDestroy() {
        try { unregisterReceiver(phoneBattery) } catch (_: Exception) {}
        scope.cancel()
        super.onDestroy()
    }

    // ---------- session lifecycle ----------

    private fun startSession() {
        val s = SettingsStore.value
        val now = System.currentTimeMillis()
        val start = Schedule.plannedStart(s, now)
        val end = Schedule.plannedEnd(s, start)
        if (end - start < Schedule.MIN_SESSION_MS) {
            // The UI blocks this too; never start a session that would end before it begins.
            RunLog.add("Refused: only ${(end - start) / 60_000} min between start and end")
            SessionStore.update { it.copy(active = false, phase = Phase.FINISHED, stopReason = getString(R.string.reason_too_short)) }
            info(getString(R.string.reason_too_short))
            stopSelfSafely()
            return
        }
        scope.launch { Weather.refresh() }
        SessionStore.update {
            it.copy(
                active = true, phase = if (start > now) Phase.WAITING else Phase.RESTARTING,
                startAt = start, endAt = end, nextTickAt = start, lastConfirmedStartAt = 0,
                restarts = 0, failures = 0, consecutiveFailures = 0,
                startBattery = -1, lastBattery = -1, lastRange = -1,
                currentTarget = Schedule.targetAt(s, start, end), outsideTemp = Weather.outsideFor(start, end),
                message = "", stopReason = "",
            )
        }
        RunLog.add("Camper mode ON · ${fmt(start)} → ${fmt(end)} · every ${s.intervalMin} min")
        Schedule.set(this, Schedule.ACTION_END, end)
        // If climate is never confirmed, the watchdog rings this long after the planned start.
        Schedule.set(this, Schedule.ACTION_WATCHDOG, start + s.wakeAlarmDelayMin * 60_000L)
        if (start > now) Schedule.set(this, Schedule.ACTION_TICK, start) else scope.launch { tick() }
        refresh()
    }

    private fun resume() {
        val st = SessionStore.value
        if (!st.active) return
        val now = System.currentTimeMillis()
        if (now >= st.endAt) { finishSession(getString(R.string.reason_end_time)); return }
        Schedule.set(this, Schedule.ACTION_END, st.endAt)
        val dueWatch = if (st.lastConfirmedStartAt > 0)
            st.lastConfirmedStartAt + Schedule.CLIMATE_RUN_MS + SettingsStore.value.wakeAlarmDelayMin * 60_000L
        else st.startAt + SettingsStore.value.wakeAlarmDelayMin * 60_000L
        Schedule.set(this, Schedule.ACTION_WATCHDOG, maxOf(dueWatch, now + 5_000))
        if (st.nextTickAt <= now) scope.launch { tick() } else Schedule.set(this, Schedule.ACTION_TICK, st.nextTickAt)
        refresh()
    }

    private fun finishSession(reason: String) {
        val st = SessionStore.value
        Schedule.cancelAll(this)
        if (st.active) {
            if (st.startBattery >= 0 && st.lastBattery >= 0 && st.lastConfirmedStartAt > st.startAt) {
                StatsStore.add(
                    SessionRecord(
                        st.startAt, st.lastConfirmedStartAt, st.startBattery, st.lastBattery,
                        SettingsStore.value.targetTemp,
                        Weather.value.average(st.startAt, st.lastConfirmedStartAt) ?: st.outsideTemp,
                        st.restarts, st.failures,
                    )
                )
            }
            RunLog.add("Camper mode OFF: $reason")
        }
        SessionStore.update { it.copy(active = false, phase = Phase.FINISHED, stopReason = reason, nextTickAt = 0) }
        refresh()
        if (WakeAlarm.ringing.value == null) stopSelfSafely()
    }

    private fun stopSelfSafely() {
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    // ---------- the restart ----------

    private suspend fun tick() = tickLock.withLock {
        val st = SessionStore.value
        if (!st.active) return@withLock
        val s = SettingsStore.value
        val now = System.currentTimeMillis()
        if (now >= st.endAt - 2 * 60_000L) {
            finishSession(getString(if (st.restarts == 0) R.string.reason_end_before_start else R.string.reason_end_time))
            return@withLock
        }

        // Battery guard: stop BEFORE going below the user's limit.
        if (s.batteryGuardEnabled && st.lastBattery >= 0) {
            val outsideNext = Weather.outsideFor(now, now + s.intervalMin * 60_000L)
            val nextUse = StatsStore.model.perHour(st.currentTarget, outsideNext) * s.intervalMin / 60.0
            if (st.lastBattery - nextUse < s.batteryLimit) {
                val reason = getString(R.string.reason_battery, st.lastBattery, s.batteryLimit)
                finishSession(reason)
                if (s.animalMode) raiseAlarm(getString(R.string.alarm_battery_animal, st.lastBattery))
                else info(reason)
                return@withLock
            }
        }

        val pm = getSystemService(PowerManager::class.java)
        val wl = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BuzzKlima:tick").apply { acquire(5 * 60_000L) }
        try {
            val target = Schedule.targetAt(s, now, st.endAt)
            SessionStore.update { it.copy(phase = Phase.RESTARTING, currentTarget = target) }
            refresh()

            // Make sure the screen is on (the VW app can only be used on an unlocked, lit screen).
            showNightScreen()
            delay(1_500)
            val km = getSystemService(KeyguardManager::class.java)
            val result = if (km.isDeviceLocked) {
                RunLog.add("FAILED: phone is locked")
                // The climate WILL stop if nobody unlocks the phone, so wake the user straight away.
                if (s.wakeAlarm) raiseAlarm(getString(R.string.alarm_locked))
                dk.nyboledigital.buzzklima.automation.AutomationResult(false, getString(R.string.err_locked))
            } else {
                VwAutomator.restart(this@CamperService, target)
            }
            // Back to the night screen, verified (falls back to pressing Back in the VW app).
            dk.nyboledigital.buzzklima.automation.VwAccessibilityService.instance?.returnTo(NightActivity::class.java)
                ?: showNightScreen()
            CarStore.update(result.battery, result.range, result.outside, result.place)
            scope.launch { Weather.refresh() }

            val t = System.currentTimeMillis()
            if (result.ok) {
                val next = t + s.intervalMin * 60_000L
                SessionStore.update {
                    it.copy(
                        phase = Phase.RUNNING, lastConfirmedStartAt = t, nextTickAt = next,
                        restarts = it.restarts + 1, consecutiveFailures = 0,
                        lastBattery = if (result.battery >= 0) result.battery else it.lastBattery,
                        startBattery = if (it.startBattery < 0) result.battery else it.startBattery,
                        lastRange = if (result.range >= 0) result.range else it.lastRange,
                        outsideTemp = result.outside ?: it.outsideTemp,
                        message = "",
                    )
                }
                Schedule.set(this, Schedule.ACTION_TICK, next)
                Schedule.set(this, Schedule.ACTION_WATCHDOG,
                    t + Schedule.CLIMATE_RUN_MS + s.wakeAlarmDelayMin * 60_000L)
            } else {
                val updated = SessionStore.update {
                    it.copy(
                        phase = Phase.PROBLEM, failures = it.failures + 1,
                        consecutiveFailures = it.consecutiveFailures + 1, message = result.reason,
                        lastBattery = if (result.battery >= 0) result.battery else it.lastBattery,
                    )
                }
                // Retry quickly a few times; after that fall back to the normal interval.
                val retryIn = if (updated.consecutiveFailures < MAX_QUICK_RETRIES) RETRY_MS else 5 * 60_000L
                val next = t + retryIn
                SessionStore.update { it.copy(nextTickAt = next) }
                Schedule.set(this, Schedule.ACTION_TICK, next)
                // Animal mode does not wait for the watchdog: two failures in a row = alarm now.
                if (s.animalMode && updated.consecutiveFailures >= 2) {
                    raiseAlarm(getString(R.string.alarm_failed, result.reason))
                }
            }
        } finally {
            if (wl.isHeld) wl.release()
            refresh()
        }
    }

    /** Fires if the climate has not been confirmed running for (30 min + wake delay). */
    private fun watchdog() {
        val st = SessionStore.value
        val s = SettingsStore.value
        if (!st.active) return
        val now = System.currentTimeMillis()
        val dueAt = if (st.lastConfirmedStartAt > 0)
            st.lastConfirmedStartAt + Schedule.CLIMATE_RUN_MS + s.wakeAlarmDelayMin * 60_000L
        else st.startAt + s.wakeAlarmDelayMin * 60_000L
        if (now + 30_000 < dueAt) { Schedule.set(this, Schedule.ACTION_WATCHDOG, dueAt); return }
        RunLog.add("WATCHDOG: climate not confirmed for too long")
        val reason = if (st.message.isNotBlank()) st.message else getString(R.string.err_unknown)
        if (s.wakeAlarm) raiseAlarm(getString(R.string.alarm_failed, reason))
        else info(getString(R.string.alarm_failed, reason))
        // Check again later in case it keeps failing.
        Schedule.set(this, Schedule.ACTION_WATCHDOG, now + 10 * 60_000L)
    }

    // ---------- UI helpers ----------

    private fun showNightScreen() {
        val i = Intent(this, NightActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        try {
            val a11y = dk.nyboledigital.buzzklima.automation.VwAccessibilityService.instance
            if (a11y != null) a11y.startActivity(i) else startActivity(i)
        } catch (e: Exception) { RunLog.add("Could not show night screen: ${e.message}") }
    }

    private fun raiseAlarm(reason: String) {
        RunLog.add("ALARM: $reason")
        WakeAlarm.start(this, reason)
        val full = PendingIntent.getActivity(
            this, 20, Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val off = PendingIntent.getForegroundService(
            this, 21, Intent(this, CamperService::class.java).setAction(ACTION_ALARM_OFF),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(this, BuzzApp.CH_ALARM)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(getString(R.string.alarm_title))
            .setContentText(reason)
            .setStyle(NotificationCompat.BigTextStyle().bigText(reason))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_ALARM)
            .setFullScreenIntent(full, true)
            .setOngoing(true)
            .addAction(0, getString(R.string.alarm_stop), off)
            .build()
        notify(ALARM_NOTIF_ID, n)
        try { startActivity(Intent(this, AlarmActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } catch (_: Exception) {}
    }

    private fun alarmOff() {
        WakeAlarm.stop()
        NotificationManagerCompat.from(this).cancel(ALARM_NOTIF_ID)
        RunLog.add("Alarm stopped by user")
    }

    private fun info(text: String) {
        val n = NotificationCompat.Builder(this, BuzzApp.CH_INFO)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .build()
        notify(INFO_NOTIF_ID, n)
    }

    private fun refresh() = notify(NOTIF_ID, buildNotification())

    private fun notify(id: Int, n: Notification) {
        try { NotificationManagerCompat.from(this).notify(id, n) } catch (_: SecurityException) {}
    }

    private fun buildNotification(): Notification {
        val st = SessionStore.value
        val open = PendingIntent.getActivity(
            this, 30, Intent(this, NightActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val stop = PendingIntent.getForegroundService(
            this, 31, Intent(this, CamperService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val text = when (st.phase) {
            Phase.WAITING -> getString(R.string.n_waiting, fmt(st.startAt))
            Phase.RUNNING -> getString(R.string.n_running, fmt(st.nextTickAt), fmt(st.endAt))
            Phase.RESTARTING -> getString(R.string.n_restarting)
            Phase.PROBLEM -> getString(R.string.n_problem, st.message)
            else -> getString(R.string.n_idle)
        }
        return NotificationCompat.Builder(this, BuzzApp.CH_CAMPER)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(getString(R.string.n_title))
            .setContentText(text)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(open)
            .apply { if (st.active) addAction(0, getString(R.string.stop_camper), stop) }
            .build()
    }

    private fun fmt(t: Long) = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))
}
