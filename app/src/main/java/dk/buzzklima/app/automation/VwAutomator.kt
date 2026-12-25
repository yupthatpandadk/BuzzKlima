package dk.buzzklima.app.automation

import android.content.Context
import android.content.Intent
import android.graphics.Rect
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dk.buzzklima.app.R
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.Settings
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.labels
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

data class AutomationResult(
    val ok: Boolean,
    val reason: String = "",
    val battery: Int = -1,
    val range: Int = -1,
    val outside: Double? = null,
    val place: String? = null,
    val tempSetTo: Double? = null,
)

private enum class ClimateState { RUNNING, OFF, UNKNOWN }

/** What we could read from the VW app's screens. */
private class Info(var battery: Int = -1, var range: Int = -1, var outside: Double? = null, var place: String? = null) {
    fun merge(o: Info) {
        if (o.battery >= 0) battery = o.battery
        if (o.range >= 0) range = o.range
        if (o.outside != null) outside = o.outside
        if (!o.place.isNullOrBlank()) place = o.place
    }
}

/**
 * Decides when the battery level on the VW app's front page can be trusted. The app first shows the level it remembers
 * and swaps it for a fresh one a moment later, so a level must stand still before it is used. One that is the same as
 * last time ([before], -1 if unknown) may be the remembered one and gets longer.
 */
internal class Settled(private val before: Int) {
    private var seen = -1 to -1
    private var since = 0L
    fun add(battery: Int, range: Int, now: Long): Boolean {
        if (battery < 0) return false
        if (battery to range != seen) { seen = battery to range; since = now }
        return now - since >= if (battery == before) SAME_MS else if (range < 0) NO_RANGE_MS else NEW_MS
    }
    companion object { const val NEW_MS = 700L; const val NO_RANGE_MS = 1_500L; const val SAME_MS = 2_500L }
}

/**
 * Restarts the climate in the Volkswagen app.
 *
 * Layout of the VW app (Danish, Nov 2026):
 *  - Home: tile "Fra / Klimaregulering" (off) or "29.5° / Aktiveret" (on), "130 km", "Batteri 45%".
 *  - Tapping the tile opens a sheet "Klimaregulering", "Ringsted: 0°C" (outside temperature),
 *    a horizontal temperature ruler (… 29° [29.5°] HI) and a "Start" or "Stop" button.
 *
 * Steps: open app → read battery/range → open climate sheet → (Stop if running, wait for
 * confirmation) → set temperature on the ruler → Start → wait until the VW app shows "Stop".
 * Nothing is assumed to have worked unless the VW app's own screen confirms it.
 */
object VwAutomator {

    private val mutex = Mutex()
    private const val MAX_RUN_MS = 4 * 60_000L

    private val batteryWords = listOf("batteri", "battery", "ladestand", "ladetilstand", "soc", "akku")
    private val tempRegex = Regex("^(\\d{2})(?:[.,](\\d))?\\s?(?:°\\s?c?)?$")
    private val pctRegex = Regex("(\\d{1,3})\\s?%")
    private val kmRegex = Regex("(\\d{1,4})\\s?km\\b")
    private val numberRegex = Regex("^\\d{1,4}$")
    /** "Ringsted: 0°C", "Outside: -3,5 °C" */
    private val outsideRegex = Regex("(-?\\d{1,2}(?:[.,]\\d)?)\\s?°\\s?c\\b")

    suspend fun restart(ctx: Context, target: Double?, onlyStart: Boolean = false): AutomationResult = mutex.withLock {
        app = ctx.applicationContext
        val svc = VwAccessibilityService.instance
            ?: return fail(R.string.err_a11y_off)
        val s = SettingsStore.value
        if (s.vwPackage.isBlank()) return fail(R.string.err_no_vw)
        val launch = ctx.packageManager.getLaunchIntentForPackage(s.vwPackage)
            ?: return fail(R.string.err_vw_missing)

        val info = Info()
        svc.arm(MAX_RUN_MS)
        try {
            RunLog.add("Opening Volkswagen app")
            open(svc, launch)
            waitFor(25_000, FAST) { svc.vwRoot() }
                ?: return fail(R.string.err_vw_not_open)
            delay(1_500)   // no hurry at night: the battery guard needs the fresh level, not the remembered one

            var state = findClimateScreen(svc, s, info)
            info.merge(readInfo(svc))
            if (state == ClimateState.UNKNOWN) return fail(R.string.err_no_buttons, info)
            RunLog.add("Climate is $state · battery ${info.battery}% · ${info.range} km · outside ${info.outside}°")

            if (state == ClimateState.RUNNING && !onlyStart) {
                val stop = find(svc.vwRoot(), s.labelsStop.labels(), s.labelsNever.labels())
                    ?: return fail(R.string.err_stop_gone, info)
                if (!svc.click(stop)) return fail(R.string.err_press_stop, info)
                RunLog.add("Pressed Stop, waiting for confirmation")
                state = waitState(svc, s, ClimateState.OFF, 75_000)
                if (state != ClimateState.OFF) return fail(R.string.err_stop_unconfirmed, info)
                delay(2_500)
            }

            var tempSet: Double? = null
            if (target != null && s.syncTemperature) tempSet = setTemperature(svc, target)

            if (state != ClimateState.RUNNING || !onlyStart) {
                val start = waitFor(10_000) { find(svc.vwRoot(), s.labelsStart.labels(), s.labelsNever.labels()) }
                    ?: return fail(R.string.err_start_missing, info)
                if (!svc.click(start)) return fail(R.string.err_press_start, info)
                RunLog.add("Pressed Start, waiting for confirmation")
                val confirmed = waitState(svc, s, ClimateState.RUNNING, 100_000)
                if (confirmed != ClimateState.RUNNING) return fail(R.string.err_start_unconfirmed, info)
            }

            info.merge(readInfo(svc))
            RunLog.add("Climate confirmed running")
            AutomationResult(true, battery = info.battery, range = info.range, outside = info.outside,
                place = info.place, tempSetTo = tempSet)
        } catch (e: Exception) {
            fail(R.string.err_generic, info, e.message ?: "?")
        } finally {
            svc.disarm()
        }
    }

    /**
     * Only the battery and range, from the VW app's front page: no climate sheet, so it takes a few seconds.
     * With [town] the sheet is opened afterwards for the outside temperature and the town the car is in.
     */
    suspend fun glance(ctx: Context, town: Boolean): AutomationResult = mutex.withLock {
        app = ctx.applicationContext
        val svc = VwAccessibilityService.instance ?: return fail(R.string.err_a11y_off)
        val s = SettingsStore.value
        val launch = ctx.packageManager.getLaunchIntentForPackage(s.vwPackage) ?: return fail(R.string.err_vw_missing)
        val info = Info()
        val began = SystemClock.elapsedRealtime()
        svc.arm(60_000)
        try {
            open(svc, launch)
            waitFor(25_000, FAST) { svc.vwRoot() } ?: return fail(R.string.err_vw_not_open)
            val car = CarStore.value
            // Checked just now: the same level again is no surprise.
            val settled = Settled(if (System.currentTimeMillis() - car.at < 5 * 60_000L) -1 else car.battery)
            val shown = SystemClock.elapsedRealtime()
            var back = false
            waitFor(20_000, FAST) {
                val now = SystemClock.elapsedRealtime()
                val r = readInfo(svc)
                info.merge(r)
                // The climate sheet from last time can still be open and hide the battery.
                if (r.battery < 0 && !back && now - shown > 1_500 && detect(svc.vwRoot(), s) != ClimateState.UNKNOWN) back = svc.back()
                true.takeIf { settled.add(r.battery, r.range, now) }
            }
            if (info.battery < 0) return fail(R.string.err_no_battery, info)
            RunLog.add("Battery ${info.battery}% · ${info.range} km, read in ${(SystemClock.elapsedRealtime() - began) / 100 / 10.0} s")
            if (town && findClimateScreen(svc, s, info, 10_000) != ClimateState.UNKNOWN) {
                waitFor(1_500, FAST) { info.merge(readInfo(svc)); info.outside }
            }
            AutomationResult(true, battery = info.battery, range = info.range, outside = info.outside, place = info.place)
        } finally { svc.disarm() }
    }

    /** Read-only status check (used by "Test" in setup). Opens the climate sheet but presses no Start/Stop. */
    suspend fun peek(ctx: Context): AutomationResult = mutex.withLock {
        app = ctx.applicationContext
        val svc = VwAccessibilityService.instance ?: return fail(R.string.err_a11y_off)
        val s = SettingsStore.value
        val launch = ctx.packageManager.getLaunchIntentForPackage(s.vwPackage) ?: return fail(R.string.err_vw_missing)
        val info = Info()
        svc.arm(60_000)
        try {
            open(svc, launch)
            waitFor(25_000, FAST) { svc.vwRoot() } ?: return fail(R.string.err_vw_not_open)
            val state = findClimateScreen(svc, s, info)
            if (state != ClimateState.UNKNOWN) waitFor(1_500, FAST) { info.merge(readInfo(svc)); info.outside }
            info.merge(readInfo(svc))
            if (state == ClimateState.UNKNOWN) return fail(R.string.err_no_buttons, info)
            val t = currentTemp(svc)?.value
            RunLog.add("Test OK: climate is $state · temp $t° · battery ${info.battery}% · ${info.range} km · outside ${info.outside}°")
            AutomationResult(true, reason = state.name, battery = info.battery, range = info.range,
                outside = info.outside, place = info.place, tempSetTo = t)
        } finally { svc.disarm() }
    }

    // ---------- helpers ----------

    /** How often to look at the VW app's screen while waiting for something to appear. */
    private const val FAST = 150L

    private fun open(svc: VwAccessibilityService, launch: Intent) {
        launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_ANIMATION)
        svc.startActivity(launch, android.app.ActivityOptions.makeCustomAnimation(svc, 0, 0).toBundle())
    }

    /** Application context, for translated error messages. */
    private lateinit var app: Context

    private fun fail(res: Int, info: Info = Info(), arg: String? = null): AutomationResult {
        val reason = if (arg != null) app.getString(res, arg) else app.getString(res)
        RunLog.add("FAILED: $reason")
        return AutomationResult(false, reason, info.battery, info.range, info.outside, info.place)
    }

    private suspend fun <T> waitFor(ms: Long, step: Long = 500, f: () -> T?): T? {
        val end = SystemClock.elapsedRealtime() + ms
        while (SystemClock.elapsedRealtime() < end) {
            f()?.let { return it }
            delay(step)
        }
        return null
    }

    private fun detect(root: AccessibilityNodeInfo?, s: Settings): ClimateState {
        if (root == null) return ClimateState.UNKNOWN
        val never = s.labelsNever.labels()
        val hasStop = find(root, s.labelsStop.labels(), never) != null
        val hasStart = find(root, s.labelsStart.labels(), never) != null
        return when {
            hasStop && !hasStart -> ClimateState.RUNNING
            hasStart && !hasStop -> ClimateState.OFF
            else -> ClimateState.UNKNOWN
        }
    }

    private suspend fun waitState(svc: VwAccessibilityService, s: Settings, want: ClimateState, ms: Long): ClimateState {
        return waitFor(ms, 1_000) { detect(svc.vwRoot(), s).takeIf { it == want } } ?: detect(svc.vwRoot(), s)
    }

    /**
     * Wait for the Start/Stop button; if not visible, tap the climate tile to open the sheet.
     * Battery and range are read from the home screen on the way (the sheet hides them).
     */
    private suspend fun findClimateScreen(svc: VwAccessibilityService, s: Settings, info: Info, ms: Long = 35_000): ClimateState {
        val begin = SystemClock.elapsedRealtime(); val end = begin + ms
        var lastEntryTap = 0L
        while (SystemClock.elapsedRealtime() < end) {
            val root = svc.vwRoot()
            val st = detect(root, s)
            if (st != ClimateState.UNKNOWN) return st
            info.merge(readInfo(svc))
            val now = SystemClock.elapsedRealtime()
            // The sheet hides the battery, so give the front page up to 2.5 seconds to show it first.
            if (root != null && now - lastEntryTap > 5_000 && (info.battery >= 0 || now - begin > 2_500)) {
                find(root, s.labelsEntry.labels(), s.labelsNever.labels())?.let {
                    if (svc.click(it)) RunLog.add("Opened climate screen")
                    lastEntryTap = now
                }
            }
            delay(FAST)
        }
        return ClimateState.UNKNOWN
    }

    private fun norm(c: CharSequence?): String =
        c?.toString()?.trim()?.lowercase()?.replace(Regex("\\s+"), " ") ?: ""

    private fun labelsOf(n: AccessibilityNodeInfo) = listOf(norm(n.text), norm(n.contentDescription)).filter { it.isNotEmpty() }

    private fun allNodes(root: AccessibilityNodeInfo?): List<AccessibilityNodeInfo> {
        val out = ArrayList<AccessibilityNodeInfo>()
        if (root == null) return out
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        stack.addLast(root)
        while (stack.isNotEmpty() && out.size < 4000) {
            val n = stack.removeLast()
            out.add(n)
            for (i in n.childCount - 1 downTo 0) n.getChild(i)?.let { stack.addLast(it) }
        }
        return out
    }

    private fun clickTarget(n: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var c: AccessibilityNodeInfo? = n
        var d = 0
        while (c != null && !c.isClickable && d < 6) { c = c.parent; d++ }
        return c?.takeIf { it.isClickable && it.isEnabled }
    }

    /**
     * Find a visible, enabled button whose text matches one of [wanted] (in priority order)
     * and that contains none of the [never] words — also checked on the clickable parent,
     * so e.g. "Stop" inside a "Stop charging" card is never pressed.
     */
    private fun find(root: AccessibilityNodeInfo?, wanted: List<String>, never: List<String>): AccessibilityNodeInfo? {
        val nodes = allNodes(root).filter { it.isVisibleToUser }
        val nev = never.map { it.lowercase() }
        for (w in wanted.map { it.lowercase() }) {
            for (n in nodes) {
                val ls = labelsOf(n)
                if (ls.none { it == w || it.startsWith("$w ") }) continue
                val target = clickTarget(n) ?: continue
                val all = ls + labelsOf(target)
                if (all.any { l -> nev.any { l.contains(it) } }) continue
                return n
            }
        }
        return null
    }

    /** Battery %, range (km) and outside temperature from every visible VW window. */
    private fun readInfo(svc: VwAccessibilityService): Info {
        val texts = svc.vwRoots().flatMap { allNodes(it) }.flatMap { labelsOf(it) }
        val info = Info()
        var batScore = 0
        texts.forEachIndexed { i, t ->
            pctRegex.find(t)?.let { m ->
                val v = m.groupValues[1].toInt()
                if (v in 0..100) {
                    val near = texts.subList((i - 2).coerceAtLeast(0), (i + 3).coerceAtMost(texts.size))
                    val score = when {
                        batteryWords.any { t.contains(it) } -> 3          // "Batteri 45%"
                        near.any { x -> batteryWords.any { x.contains(it) } } -> 2
                        else -> 0                                         // e.g. "charge to 80 %" banner: ignored
                    }
                    if (score > batScore) { info.battery = v; batScore = score }
                }
            }
            if (info.range < 0) {
                kmRegex.find(t)?.let { info.range = it.groupValues[1].toInt() }
                // "130" and "km" are separate texts in the VW app
                if (info.range < 0 && t == "km" && i > 0 && numberRegex.matches(texts[i - 1])) info.range = texts[i - 1].toInt()
            }
            if (info.outside == null && t.contains(':')) {
                outsideRegex.find(t)?.let { m ->
                    info.outside = m.groupValues[1].replace(',', '.').toDoubleOrNull()
                    // "ringsted: 0°c" → town "Ringsted" (used for the weather forecast)
                    info.place = t.substringBefore(':').trim()
                        .split(' ').joinToString(" ") { w -> w.replaceFirstChar { c -> c.titlecase() } }
                        .takeIf { it.length in 2..40 && it.none { c -> c.isDigit() } }
                }
            }
        }
        return info
    }

    // ---------- temperature ruler ----------

    private class TempNode(val value: Double, val node: AccessibilityNodeInfo, val bounds: Rect)

    private fun tempNodes(svc: VwAccessibilityService): List<TempNode> =
        allNodes(svc.vwRoot()).mapNotNull { n ->
            val t = norm(n.text).ifEmpty { return@mapNotNull null }
            val m = tempRegex.find(t) ?: return@mapNotNull null
            val v = m.groupValues[1].toDouble() + m.groupValues[2].ifEmpty { "0" }.toDouble() / 10
            if (v !in 15.0..30.0) return@mapNotNull null
            val r = Rect(); n.getBoundsInScreen(r)
            if (r.width() <= 0 || r.height() <= 0) null else TempNode(v, n, r)
        }

    /** The selected value is the biggest text on the ruler (the neighbours are small and faded). */
    private fun currentTemp(svc: VwAccessibilityService): TempNode? =
        tempNodes(svc).maxByOrNull { it.bounds.height() }

    /**
     * Move the VW temperature ruler to [target] one 0.5° step at a time, re-reading after each step.
     * Tries, in order: tap the neighbouring value, a slow drag of one step, a scroll action.
     * Best effort: if the ruler doesn't move, the restart still goes ahead at the current temperature.
     */
    private suspend fun setTemperature(svc: VwAccessibilityService, target: Double): Double? {
        var cur = currentTemp(svc) ?: run { RunLog.add("Temperature not visible, skipping"); return null }
        val start = cur.value
        var stuck = 0
        repeat(40) {
            val diff = target - cur.value
            if (abs(diff) < 0.25) {
                if (cur.value != start) RunLog.add("Temperature set to ${cur.value}°")
                return cur.value
            }
            val up = diff > 0
            val cx = cur.bounds.centerX()
            val cy = cur.bounds.centerY()
            val neighbour = tempNodes(svc)
                .filter { if (up) it.bounds.centerX() > cx else it.bounds.centerX() < cx }
                .minByOrNull { abs(it.bounds.centerX() - cx) }
            val stepPx = neighbour?.let { abs(it.bounds.centerX() - cx) } ?: (cur.bounds.width() * 1.2).toInt()

            // Higher values sit to the right, so dragging the ruler LEFT increases the temperature.
            suspend fun drag() = svc.drag(cx.toFloat(), cy.toFloat(), (if (up) cx - stepPx else cx + stepPx).toFloat(), cy.toFloat())
            fun scroll(): Boolean {
                var sc: AccessibilityNodeInfo? = cur.node
                var d = 0
                while (sc != null && !sc.isScrollable && d < 6) { sc = sc.parent; d++ }
                return sc?.let { svc.scroll(it, up) } ?: false
            }
            when (stuck) {
                0 -> { val tapped = neighbour?.node?.takeIf { it.isClickable }?.let { svc.click(it) } ?: false
                       if (!tapped) drag() }
                1, 2 -> drag()
                else -> if (!scroll()) drag()
            }
            delay(900)
            val now = currentTemp(svc) ?: return null
            if (now.value == cur.value) {
                if (++stuck >= 4) { RunLog.add("Temperature ruler did not move, keeping ${cur.value}°"); return cur.value }
            } else stuck = 0
            cur = now
        }
        return cur.value
    }
}
