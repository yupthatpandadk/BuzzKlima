package dk.buzzklima.app.camper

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
import dk.buzzklima.app.BuzzApp
import dk.buzzklima.app.R
import dk.buzzklima.app.automation.VwAutomator
import dk.buzzklima.app.data.Phase
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.SessionRecord
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.StatsStore
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.data.NightReport
import dk.buzzklima.app.data.TestResult
import dk.buzzklima.app.data.TestStore
import dk.buzzklima.app.ui.reportText
import dk.buzzklima.app.ui.AlarmActivity
import dk.buzzklima.app.ui.NightActivity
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
        const val ACTION_START = "dk.buzzklima.app.START"
        const val ACTION_STOP = "dk.buzzklima.app.STOP"
        const val ACTION_RESUME = "dk.buzzklima.app.RESUME"
        const val ACTION_ALARM_OFF = "dk.buzzklima.app.ALARM_OFF"
        const val ACTION_TEST = "dk.buzzklima.app.TEST"
        const val ACTION_TEST_ALARM = "dk.buzzklima.app.TEST_ALARM"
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
            val p = dk.buzzklima.app.data.PhoneBattery.from(i)
            if (p.percent < 0) return
            if (p.charging || p.percent > dk.buzzklima.app.data.PhoneBattery.WARN_AT + 5) {
                phoneLowAlarmed = false; phoneLowWarned = false; return
            }
            if (p.percent <= dk.buzzklima.app.data.PhoneBattery.ALARM_AT && !phoneLowAlarmed) {
                phoneLowAlarmed = true
                RunLog.add("Phone battery low: ${p.percent} %")
                raiseAlarm(getString(R.string.alarm_phone_low, p.percent))
            } else if (p.percent <= dk.buzzklima.app.data.PhoneBattery.WARN_AT && !phoneLowWarned) {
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
            ACTION_TEST -> if (!SessionStore.value.active) startSession(test = true)
            ACTION_TEST_ALARM -> raiseAlarm(getString(R.string.alarm_test))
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

    private fun startSession(test: Boolean = false) {
        val s = SettingsStore.value
        val now = System.currentTimeMillis()
        val start = if (test) now else Schedule.plannedStart(s, now)
        val end = if (test) now + TestResult.MAX_MS else Schedule.plannedEnd(s, start)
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
                test = test, endedAt = 0, summarySeen = false, warnedShort = false,
            )
        }
        RunLog.add("${if (test) "TEST NIGHT" else "Camper mode"} ON · ${fmt(start)} → ${fmt(end)} · every ${s.intervalMin} min")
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
            // A one-hour test uses too little battery to teach the forecast anything.
            if (!st.test && st.startBattery >= 0 && st.lastBattery >= 0 && st.lastConfirmedStartAt > st.startAt) {
                StatsStore.add(
                    SessionRecord(
                        st.startAt, st.lastConfirmedStartAt, st.startBattery, st.lastBattery,
                        SettingsStore.value.targetTemp,
                        Weather.value.average(st.startAt, st.lastConfirmedStartAt) ?: st.outsideTemp,
                        st.restarts, st.failures,
                    )
                )
            }
            if (st.test && reason != getString(R.string.reason_stopped_by_you)) {
                val passed = st.restarts >= TestResult.STARTS
                TestStore.save(TestResult(System.currentTimeMillis(), st.restarts, st.failures, st.lastBattery >= 0,
                    if (passed) "" else st.message.ifBlank { reason }))
            }
            RunLog.add("Camper mode OFF: $reason")
        }
        SessionStore.update { it.copy(active = false, phase = Phase.FINISHED, stopReason = reason, nextTickAt = 0,
            endedAt = if (st.active) System.currentTimeMillis() else it.endedAt) }
        // The night is over by itself: say how it went.
        if (st.active && reason != getString(R.string.reason_stopped_by_you)) {
            NightReport.from(SessionStore.value, SettingsStore.value.chargerKm)?.let { info(reportText(this, it)) }
        }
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
                dk.buzzklima.app.automation.AutomationResult(false, getString(R.string.err_locked))
            } else {
                VwAutomator.restart(this@CamperService, target)
            }
            // Back to the night screen, verified (falls back to pressing Back in the VW app).
            dk.buzzklima.app.automation.VwAccessibilityService.instance?.returnTo(NightActivity::class.java)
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
                if (SessionStore.value.let { it.test && it.restarts >= TestResult.STARTS }) {
                    finishSession(getString(R.string.reason_test_done))
                    return@withLock
                }
                warnIfShort(t)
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
            if (SessionStore.value.active) refresh()
        }
    }

    /** Once per night: the battery guard will stop the climate before the end time. Silent after the first hour, people are asleep. */
    private fun warnIfShort(now: Long) {
        val st = SessionStore.value; val s = SettingsStore.value
        if (st.test || st.warnedShort || !s.batteryGuardEnabled || st.lastBattery < 0) return
        val perHour = StatsStore.model.perHour(st.currentTarget, Weather.outsideFor(now, st.endAt))
        val hoursLeft = (st.endAt - now) / 3_600_000.0
        if (st.lastBattery - perHour * hoursLeft >= s.batteryLimit) return
        val stopAt = now + ((st.lastBattery - s.batteryLimit).coerceAtLeast(0) / perHour * 3_600_000).toLong()
        SessionStore.update { it.copy(warnedShort = true) }
        info(getString(R.string.warn_short, fmt(stopAt), s.batteryLimit), silent = now - st.startAt > 3_600_000L)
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
            val a11y = dk.buzzklima.app.automation.VwAccessibilityService.instance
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

    private fun info(text: String, silent: Boolean = false) {
        val n = NotificationCompat.Builder(this, BuzzApp.CH_INFO)
            .setSmallIcon(R.drawable.ic_moon)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setAutoCancel(true)
            .setSilent(silent)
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
