package dk.nyboledigital.buzzklima.automation

import android.accessibilityservice.AccessibilityService
import android.os.SystemClock
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import dk.nyboledigital.buzzklima.data.RunLog
import dk.nyboledigital.buzzklima.data.SettingsStore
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
