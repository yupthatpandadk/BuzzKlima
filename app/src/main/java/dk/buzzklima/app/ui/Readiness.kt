package dk.buzzklima.app.ui

import android.app.NotificationManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.core.app.NotificationManagerCompat
import dk.buzzklima.app.automation.VwAccessibilityService

data class VwApp(val label: String, val pkg: String)

/** Everything that must be OK before camper mode can be trusted. */
object Readiness {

    fun launcherApps(ctx: Context): List<VwApp> {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        return pm.queryIntentActivities(i, 0)
            .map { VwApp(it.loadLabel(pm).toString(), it.activityInfo.packageName) }
            .filter { it.pkg != ctx.packageName }
            .distinctBy { it.pkg }
            .sortedWith(compareByDescending<VwApp> { vwScore(it) }.thenBy { it.label.lowercase() })
    }

    /**
     * How likely an app is THE Volkswagen app with remote climate (formerly "We Connect ID.").
     * Other VW apps such as "MinVolkswagen" / "MyVolkswagen" rank lower, so they are never auto-picked
     * when the real one is installed.
     */
    fun vwScore(a: VwApp): Int {
        val l = a.label.trim()
        return when {
            l.equals("Volkswagen", true) -> 4
            l.contains("We Connect", true) -> 3
            l.replace(" ", "").contains("minvolkswagen", true) || l.replace(" ", "").contains("myvolkswagen", true) -> 1
            a.pkg.contains("volkswagen", true) || l.contains("volkswagen", true) -> 2
            else -> 0
        }
    }

    fun looksLikeVw(a: VwApp) = vwScore(a) > 0

    fun autoDetect(ctx: Context): String? =
        launcherApps(ctx).filter { vwScore(it) > 0 }.maxByOrNull { vwScore(it) }?.pkg

    fun isInstalled(ctx: Context, pkg: String) =
        pkg.isNotBlank() && ctx.packageManager.getLaunchIntentForPackage(pkg) != null

    /** Switched on in Android's accessibility settings (the service may still be connecting). */
    fun accessibilityEnabled(ctx: Context): Boolean {
        val me = ComponentName(ctx, VwAccessibilityService::class.java).flattenToString()
        val enabled = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) ?: ""
        return enabled.split(':').any { it.equals(me, true) }
    }

    /** Switched on AND connected — required before anything may be automated. */
    fun accessibilityOn(ctx: Context): Boolean = accessibilityEnabled(ctx) && VwAccessibilityService.instance != null

    fun notificationsOn(ctx: Context) = NotificationManagerCompat.from(ctx).areNotificationsEnabled()

    fun batteryUnrestricted(ctx: Context) =
        ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName)

    fun fullScreenAlarmOk(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 34) ctx.getSystemService(NotificationManager::class.java).canUseFullScreenIntent() else true

    /** How many setup steps are still missing (for the Start button). */
    fun missing(ctx: Context, vwPkg: String) = listOf(
        isInstalled(ctx, vwPkg), accessibilityOn(ctx), notificationsOn(ctx), fullScreenAlarmOk(ctx), batteryUnrestricted(ctx),
    ).count { !it }

    fun allOk(ctx: Context, vwPkg: String) =
        isInstalled(ctx, vwPkg) && accessibilityOn(ctx) && notificationsOn(ctx) &&
            batteryUnrestricted(ctx) && fullScreenAlarmOk(ctx)

    // ----- intents that open the right system screen -----

    fun accessibilitySettings() = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)

    @android.annotation.SuppressLint("BatteryLife")
    fun batterySettings(ctx: Context) =
        Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}"))

    fun notificationSettings(ctx: Context) =
        Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)

    fun fullScreenSettings(ctx: Context) =
        if (Build.VERSION.SDK_INT >= 34)
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, Uri.parse("package:${ctx.packageName}"))
        else notificationSettings(ctx)
}


/** All setup checks at one moment. */
data class ReadyState(
    val vw: Boolean, val a11y: Boolean, val notif: Boolean, val fullScreen: Boolean, val battery: Boolean,
    val a11yEnabled: Boolean = a11y,
) {
    /** Setup finished as far as the user is concerned (used by the setup gate, no flash on app start). */
    val setupDone: Boolean get() = vw && a11yEnabled && notif && fullScreen && battery

    val all: Boolean get() = vw && a11y && notif && fullScreen && battery
    val missing: Int get() = listOf(vw, a11y, notif, fullScreen, battery).count { !it }

    companion object {
        fun now(ctx: Context, pkg: String) = ReadyState(
            Readiness.isInstalled(ctx, pkg), Readiness.accessibilityOn(ctx), Readiness.notificationsOn(ctx),
            Readiness.fullScreenAlarmOk(ctx), Readiness.batteryUnrestricted(ctx), Readiness.accessibilityEnabled(ctx),
        )
    }
}

/**
 * Live setup state: updates the moment the accessibility service connects, and re-checks
 * every second while something is missing (permissions changed in system settings
 * don't notify the app). Once everything is ready it only checks every 5 seconds.
 */
@androidx.compose.runtime.Composable
fun rememberReady(pkg: String): ReadyState {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val connected by VwAccessibilityService.connected.collectAsState()
    var st by androidx.compose.runtime.remember(pkg) { androidx.compose.runtime.mutableStateOf(ReadyState.now(ctx, pkg)) }
    androidx.compose.runtime.LaunchedEffect(pkg, connected) {
        while (true) {
            st = ReadyState.now(ctx, pkg)
            kotlinx.coroutines.delay(if (st.all) 5_000 else 1_000)
        }
    }
    return st
}
