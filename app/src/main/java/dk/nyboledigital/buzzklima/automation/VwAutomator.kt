package dk.nyboledigital.buzzklima.automation

import android.content.Context
import android.content.Intent
import android.os.SystemClock
import android.view.accessibility.AccessibilityNodeInfo
import dk.nyboledigital.buzzklima.data.RunLog
import dk.nyboledigital.buzzklima.data.Settings
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.data.labels
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlin.math.abs

data class AutomationResult(
    val ok: Boolean,
    val reason: String = "",
    val battery: Int = -1,
    val range: Int = -1,
    val tempSetTo: Double? = null,
)

private enum class ClimateState { RUNNING, OFF, UNKNOWN }

/**
 * Restarts the climate in the Volkswagen app: open app → find climate →
 * (stop if running) → set temperature → start → VERIFY it is running.
 * Every step has a timeout; nothing is assumed to have worked unless the
 * VW app's own screen confirms it.
 */
object VwAutomator {

    private val mutex = Mutex()
    private const val MAX_RUN_MS = 4 * 60_000L

    private val batteryWords = listOf("batteri", "battery", "ladestand", "ladetilstand", "soc", "akku")
    private val plusWords = listOf("+", "increase", "øg", "hæv", "højere", "varmere", "erhöhen", "wärmer", "temperature up", "temperatur op")
    private val minusWords = listOf("-", "−", "decrease", "sænk", "lavere", "koldere", "verringern", "kälter", "temperature down", "temperatur ned")
    private val tempRegex = Regex("^(\\d{2})(?:[.,](\\d))?\\s?°\\s?c?$")
    private val pctRegex = Regex("(\\d{1,3})\\s?%")
    private val kmRegex = Regex("(\\d{1,4})\\s?km\\b")

    suspend fun restart(ctx: Context, target: Double?, onlyStart: Boolean = false): AutomationResult = mutex.withLock {
        val svc = VwAccessibilityService.instance
            ?: return fail("Accessibility service is off")
        val s = SettingsStore.value
        if (s.vwPackage.isBlank()) return fail("No Volkswagen app selected")

        val launch = ctx.packageManager.getLaunchIntentForPackage(s.vwPackage)
            ?: return fail("Volkswagen app not installed")

        svc.arm(MAX_RUN_MS)
        try {
            RunLog.add("Opening Volkswagen app")
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            svc.startActivity(launch)

            waitFor(25_000) { svc.vwRoot() }
                ?: return fail("Volkswagen app did not open (is the phone locked?)")

            var state = findClimateScreen(svc, s)
            val info = readInfo(svc)
            if (state == ClimateState.UNKNOWN) return fail("Could not find the climate buttons", info)
            RunLog.add("Climate is $state · battery ${info.first}% · ${info.second} km")

            if (state == ClimateState.RUNNING && !onlyStart) {
                val stop = find(svc.vwRoot(), s.labelsStop.labels(), s.labelsNever.labels())
                    ?: return fail("Stop button disappeared", info)
                if (!svc.click(stop)) return fail("Could not press Stop", info)
                RunLog.add("Pressed Stop, waiting for confirmation")
                state = waitState(svc, s, ClimateState.OFF, 75_000)
                if (state != ClimateState.OFF) return fail("VW app never confirmed Stop", info)
                delay(2_500)
            }

            var tempSet: Double? = null
            if (target != null && s.syncTemperature) tempSet = setTemperature(svc, target)

            if (state != ClimateState.RUNNING || !onlyStart) {
                val start = waitFor(10_000) { find(svc.vwRoot(), s.labelsStart.labels(), s.labelsNever.labels()) }
                    ?: return fail("Start button not found", info)
                if (!svc.click(start)) return fail("Could not press Start", info)
                RunLog.add("Pressed Start, waiting for confirmation")
                val confirmed = waitState(svc, s, ClimateState.RUNNING, 100_000)
                if (confirmed != ClimateState.RUNNING) return fail("VW app never confirmed Start", info)
            }

            val after = readInfo(svc)
            val bat = if (after.first >= 0) after.first else info.first
            val km = if (after.second >= 0) after.second else info.second
            RunLog.add("Climate confirmed running")
            AutomationResult(true, battery = bat, range = km, tempSetTo = tempSet)
        } catch (e: Exception) {
            fail("Error: ${e.message}")
        } finally {
            svc.disarm()
        }
    }

    /** Read-only status check (used by "Test" in setup). Presses nothing. */
    suspend fun peek(ctx: Context): AutomationResult = mutex.withLock {
        val svc = VwAccessibilityService.instance ?: return fail("Accessibility service is off")
        val s = SettingsStore.value
        val launch = ctx.packageManager.getLaunchIntentForPackage(s.vwPackage) ?: return fail("Volkswagen app not installed")
        svc.arm(60_000)
        try {
            launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            svc.startActivity(launch)
            waitFor(25_000) { svc.vwRoot() } ?: return fail("Volkswagen app did not open")
            val state = findClimateScreen(svc, s)
            val info = readInfo(svc)
            if (state == ClimateState.UNKNOWN) return fail("Could not find the climate buttons", info)
            RunLog.add("Test OK: climate is $state")
            AutomationResult(true, reason = state.name, battery = info.first, range = info.second)
        } finally { svc.disarm() }
    }

    // ---------- helpers ----------

    private fun fail(reason: String, info: Pair<Int, Int> = -1 to -1): AutomationResult {
        RunLog.add("FAILED: $reason")
        return AutomationResult(false, reason, info.first, info.second)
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

    /** Wait for the climate buttons; if not visible, tap the climate tile/menu to get there. */
    private suspend fun findClimateScreen(svc: VwAccessibilityService, s: Settings): ClimateState {
        val end = SystemClock.elapsedRealtime() + 35_000
        var lastEntryTap = 0L
        while (SystemClock.elapsedRealtime() < end) {
            val root = svc.vwRoot()
            val st = detect(root, s)
            if (st != ClimateState.UNKNOWN) return st
            val now = SystemClock.elapsedRealtime()
            if (root != null && now - lastEntryTap > 5_000) {
                find(root, s.labelsEntry.labels(), s.labelsNever.labels())?.let {
                    if (svc.click(it)) RunLog.add("Opened climate screen")
                }
                lastEntryTap = now
            }
            delay(700)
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

    /** Best-effort read of battery % and range (km) from the VW app screen. */
    private fun readInfo(svc: VwAccessibilityService): Pair<Int, Int> {
        val texts = allNodes(svc.vwRoot()).flatMap { labelsOf(it) }
        var bat = -1; var batScore = 0
        texts.forEachIndexed { i, t ->
            pctRegex.find(t)?.let { m ->
                val v = m.groupValues[1].toInt()
                if (v in 0..100) {
                    val near = texts.subList((i - 2).coerceAtLeast(0), (i + 3).coerceAtMost(texts.size))
                    val score = if (near.any { x -> batteryWords.any { x.contains(it) } }) 2 else 1
                    if (score > batScore) { bat = v; batScore = score }
                }
            }
        }
        val km = texts.firstNotNullOfOrNull { kmRegex.find(it)?.groupValues?.get(1)?.toIntOrNull() } ?: -1
        return bat to km
    }

    private fun readTemp(svc: VwAccessibilityService): Double? =
        allNodes(svc.vwRoot()).flatMap { labelsOf(it) }.firstNotNullOfOrNull { t ->
            tempRegex.find(t)?.let { m ->
                val whole = m.groupValues[1].toDouble()
                val dec = m.groupValues[2].ifEmpty { "0" }.toDouble() / 10
                (whole + dec).takeIf { it in 14.0..32.0 }
            }
        }

    private fun findStepButton(svc: VwAccessibilityService, words: List<String>): AccessibilityNodeInfo? =
        allNodes(svc.vwRoot()).firstOrNull { n ->
            n.isVisibleToUser && clickTarget(n) != null &&
                labelsOf(n).any { l -> words.any { w -> l == w || (w.length > 1 && l.contains(w)) } }
        }

    /** Step the VW temperature with its +/- buttons. Best effort: never fails the restart. */
    private suspend fun setTemperature(svc: VwAccessibilityService, target: Double): Double? {
        var current = readTemp(svc) ?: run { RunLog.add("Temperature not visible, skipping"); return null }
        var stuck = 0
        repeat(30) {
            val diff = target - current
            if (abs(diff) < 0.25) { RunLog.add("Temperature set to $current°"); return current }
            val btn = findStepButton(svc, if (diff > 0) plusWords else minusWords)
                ?: run { RunLog.add("Temperature buttons not found"); return null }
            svc.click(btn)
            delay(800)
            val now = readTemp(svc) ?: return null
            if (now == current) { if (++stuck >= 3) { RunLog.add("Temperature did not change"); return null } } else stuck = 0
            current = now
        }
        return current
    }
}
