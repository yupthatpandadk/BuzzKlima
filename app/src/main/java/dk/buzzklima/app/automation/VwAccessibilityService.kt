package dk.buzzklima.app.automation

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.SettingsStore
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Presses buttons in the Volkswagen app on the user's behalf.
 *
 * Safety rules enforced here (not just in the caller):
 *  - Only acts while "armed" by a restart this app started itself (max a few minutes).
 *  - Only clicks nodes that belong to the chosen Volkswagen app package.
 *  - Never reads or stores anything from other apps; events are ignored.
 */
class VwAccessibilityService : AccessibilityService() {

    companion object {
        @Volatile var instance: VwAccessibilityService? = null
            private set
        private val _connected = MutableStateFlow(false)
        val connected: StateFlow<Boolean> get() = _connected
    }

    @Volatile private var armedUntil = 0L

    override fun onServiceConnected() {
        instance = this
        _connected.value = true
        restrictTo(SettingsStore.value.vwPackage)
        RunLog.add("Accessibility service connected")
    }

    /** Narrow the service to the VW app (+ ourselves) so it never sees other apps. */
    fun restrictTo(vwPackage: String) {
        val info = serviceInfo ?: return
        info.packageNames = if (vwPackage.isBlank()) arrayOf(packageName) else arrayOf(vwPackage, packageName)
        serviceInfo = info
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) { /* we poll; nothing is recorded */ }
    override fun onInterrupt() {}

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        instance = null
        _connected.value = false
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        instance = null
        _connected.value = false
        super.onDestroy()
    }

    fun arm(ms: Long) { armedUntil = SystemClock.elapsedRealtime() + ms }
    fun disarm() { armedUntil = 0 }
    private fun armed() = SystemClock.elapsedRealtime() < armedUntil

    /** Root node of the VW app window, or null if it is not on screen. */
    fun vwRoot(): AccessibilityNodeInfo? {
        val pkg = SettingsStore.value.vwPackage
        if (pkg.isBlank()) return null
        rootInActiveWindow?.let { if (it.packageName?.toString() == pkg) return it }
        return try {
            windows.mapNotNull { it.root }.firstOrNull { it.packageName?.toString() == pkg }
        } catch (e: Exception) { null }
    }

    /** All on-screen windows of the VW app (home screen + the climate sheet on top of it). */
    fun vwRoots(): List<AccessibilityNodeInfo> {
        val pkg = SettingsStore.value.vwPackage
        if (pkg.isBlank()) return emptyList()
        val list = try {
            windows.mapNotNull { it.root }.filter { it.packageName?.toString() == pkg }
        } catch (e: Exception) { emptyList() }
        return list.ifEmpty { listOfNotNull(vwRoot()) }
    }

    /** True if the point is inside a VW app window (gestures never land anywhere else). */
    private fun insideVw(x: Float, y: Float): Boolean = vwRoots().any { r ->
        val b = android.graphics.Rect(); r.getBoundsInScreen(b); b.contains(x.toInt(), y.toInt())
    }

    /** Slow one-finger drag (no fling), used to turn the VW temperature ruler one step. */
    suspend fun drag(x1: Float, y1: Float, x2: Float, y2: Float, durationMs: Long = 600): Boolean {
        if (!armed()) { RunLog.add("Blocked gesture: not armed"); return false }
        if (!insideVw(x1, y1) || !insideVw(x2, y2)) { RunLog.add("Blocked gesture outside VW app"); return false }
        val path = android.graphics.Path().apply { moveTo(x1, y1); lineTo(x2, y2) }
        val gesture = android.accessibilityservice.GestureDescription.Builder()
            .addStroke(android.accessibilityservice.GestureDescription.StrokeDescription(path, 0, durationMs))
            .build()
        return kotlinx.coroutines.suspendCancellableCoroutine { cont ->
            val ok = dispatchGesture(gesture, object : GestureResultCallback() {
                override fun onCompleted(g: android.accessibilityservice.GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(true)) }
                override fun onCancelled(g: android.accessibilityservice.GestureDescription?) { if (cont.isActive) cont.resumeWith(Result.success(false)) }
            }, null)
            if (!ok && cont.isActive) cont.resumeWith(Result.success(false))
        }
    }

    /** Back, only inside the VW app and only while armed. */
    fun back(): Boolean = armed() && foregroundPackage() == SettingsStore.value.vwPackage && performGlobalAction(GLOBAL_ACTION_BACK)

    /** The phone refused to switch straight back last time, so don't wait long for it. */
    @Volatile private var launchBlocked = false

    private fun foregroundPackage(): String? = rootInActiveWindow?.packageName?.toString()

    /**
     * Bring Buzz Klima back to the front after working in the VW app, and CHECK that it worked.
     * 1) Launch our screen (with the Android 14+ background-start opt-in).
     * 2) If the VW app is still in front, press Back inside the VW app (max 3×) — that closes the
     *    climate sheet and returns to Buzz Klima, which opened the VW app.
     * 3) Launch once more.
     */
    suspend fun returnTo(cls: Class<*>): Boolean {
        val me = packageName
        val vw = SettingsStore.value.vwPackage
        val intent = android.content.Intent(this, cls).addFlags(
            android.content.Intent.FLAG_ACTIVITY_NEW_TASK or
                android.content.Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                android.content.Intent.FLAG_ACTIVITY_SINGLE_TOP or
                android.content.Intent.FLAG_ACTIVITY_NO_ANIMATION
        )
        fun launch() {
            try {
                val pi = android.app.PendingIntent.getActivity(
                    this, 40, intent,
                    android.app.PendingIntent.FLAG_IMMUTABLE or android.app.PendingIntent.FLAG_UPDATE_CURRENT,
                )
                val opts = android.app.ActivityOptions.makeCustomAnimation(this, 0, 0)
                if (android.os.Build.VERSION.SDK_INT >= 34) {
                    @Suppress("DEPRECATION")
                    opts.setPendingIntentBackgroundActivityStartMode(
                        android.app.ActivityOptions.MODE_BACKGROUND_ACTIVITY_START_ALLOWED
                    )
                }
                pi.send(this, 0, null, null, null, null, opts.toBundle())
            } catch (e: Exception) {
                try { startActivity(intent) } catch (_: Exception) {}
            }
        }
        suspend fun waitOurs(ms: Long): Boolean {
            val end = SystemClock.elapsedRealtime() + ms
            while (SystemClock.elapsedRealtime() < end) {
                if (foregroundPackage() == me) return true
                kotlinx.coroutines.delay(60)
            }
            return false
        }

        launch()
        if (waitOurs(if (launchBlocked) 900 else 2_500)) { launchBlocked = false; return true }
        launchBlocked = true

        RunLog.add("Return to app blocked by Android, using Back")
        repeat(3) {
            if (foregroundPackage() != vw) return@repeat          // only ever press Back inside the VW app
            performGlobalAction(GLOBAL_ACTION_BACK)
            if (waitOurs(1_200)) return true
        }
        launch()
        val ok = waitOurs(2_000)
        if (!ok) RunLog.add("Could not return to Buzz Klima (front app: ${foregroundPackage()})")
        return ok
    }

    /** Scroll a scrollable VW node one page forward/backward. */
    fun scroll(node: AccessibilityNodeInfo, forward: Boolean): Boolean {
        if (!armed() || node.packageName?.toString() != SettingsStore.value.vwPackage) return false
        return node.performAction(
            if (forward) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
        )
    }

    /** Click a node (or its nearest clickable parent) — only inside the VW app and only while armed. */
    fun click(node: AccessibilityNodeInfo): Boolean {
        if (!armed()) { RunLog.add("Blocked click: not armed"); return false }
        val pkg = SettingsStore.value.vwPackage
        if (node.packageName?.toString() != pkg) { RunLog.add("Blocked click outside VW app"); return false }
        var n: AccessibilityNodeInfo? = node
        var depth = 0
        while (n != null && !n.isClickable && depth < 6) { n = n.parent; depth++ }
        if (n == null || !n.isEnabled || !n.isClickable) return false
        return n.performAction(AccessibilityNodeInfo.ACTION_CLICK)
    }
}
