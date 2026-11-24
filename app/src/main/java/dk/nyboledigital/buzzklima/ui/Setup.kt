package dk.nyboledigital.buzzklima.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.automation.VwAccessibilityService
import dk.nyboledigital.buzzklima.automation.VwAutomator
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
fun SetupChecklist(tick: Int, showTest: Boolean = true) {
    val ctx = LocalContext.current
    val s by SettingsStore.flow.collectAsState()

    var showPicker by remember { mutableStateOf(false) }
    var showDisclosure by remember { mutableStateOf(false) }
    var testText by remember { mutableStateOf<String?>(null) }
    var testing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()

    val notifLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (!granted) ctx.startActivity(Readiness.notificationSettings(ctx))
    }

    val vwOk = Readiness.isInstalled(ctx, s.vwPackage)
    val a11yOk = Readiness.accessibilityOn(ctx)
    val notifOk = Readiness.notificationsOn(ctx)
    val battOk = Readiness.batteryUnrestricted(ctx)
    val fsOk = Readiness.fullScreenAlarmOk(ctx)

    SectionCard {
        Text(stringResource(R.string.setup_title), color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
        Hint(stringResource(R.string.setup_sub), Modifier.padding(top = 4.dp, bottom = 8.dp))

        val vwLabel = if (vwOk) Readiness.launcherApps(ctx).firstOrNull { it.pkg == s.vwPackage }?.label ?: s.vwPackage
        else stringResource(R.string.setup_vw_missing)
        CheckRow(stringResource(R.string.setup_vw), vwLabel, vwOk, stringResource(R.string.choose),
            okAction = stringResource(R.string.change)) { showPicker = true }
        CheckRow(stringResource(R.string.setup_a11y), stringResource(R.string.setup_a11y_sub), a11yOk, stringResource(R.string.open)) {
            showDisclosure = true
        }
        CheckRow(stringResource(R.string.setup_notif), stringResource(R.string.setup_notif_sub), notifOk, stringResource(R.string.allow)) {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else ctx.startActivity(Readiness.notificationSettings(ctx))
        }
        CheckRow(stringResource(R.string.setup_alarm), stringResource(R.string.setup_alarm_sub), fsOk, stringResource(R.string.allow)) {
            ctx.startActivity(Readiness.fullScreenSettings(ctx))
        }
        CheckRow(stringResource(R.string.setup_battery), stringResource(R.string.setup_battery_sub), battOk, stringResource(R.string.allow)) {
            ctx.startActivity(Readiness.batterySettings(ctx))
        }

        if (showTest && vwOk && a11yOk) {
            Divider()
            Hint(stringResource(R.string.test_sub))
            Spacer(Modifier.padding(4.dp))
            OutlineButton(if (testing) stringResource(R.string.testing) else stringResource(R.string.test_button), Modifier.fillMaxWidth()) {
                if (testing) return@OutlineButton
                testing = true
                scope.launch {
                    val r = withContext(Dispatchers.Default) { VwAutomator.peek(ctx) }
                    dk.nyboledigital.buzzklima.data.CarStore.update(r.battery, r.range, r.outside, r.place)
                    dk.nyboledigital.buzzklima.data.Weather.refresh()
                    bringBack(ctx)
                    testText = if (r.ok) ctx.getString(
                        R.string.test_ok,
                        if (r.reason == "RUNNING") ctx.getString(R.string.test_running) else ctx.getString(R.string.test_off),
                        if (r.battery >= 0) "${r.battery} %" else "?",
                        if (r.range >= 0) "${r.range} km" else "?",
                        r.tempSetTo?.let { String.format(java.util.Locale.getDefault(), "%.1f°", it) } ?: "?",
                        r.outside?.let { "${Math.round(it)}°" } ?: "?",
                    ) else ctx.getString(R.string.test_fail, r.reason)
                    testing = false
                }
            }
            testText?.let { Hint(it, Modifier.padding(top = 8.dp), if (it.startsWith("✓")) C.Green else C.Red) }
        }
    }

    if (showPicker) VwPicker(ctx) { showPicker = false }

    if (showDisclosure) {
        AlertDialog(
            onDismissRequest = { showDisclosure = false },
            title = { Text(stringResource(R.string.disclosure_title)) },
            text = {
                Column(Modifier.heightIn(max = 480.dp).verticalScroll(rememberScrollState())) {
                    Text(stringResource(R.string.disclosure_text))
                    Spacer(Modifier.height(16.dp))
                    Text(stringResource(R.string.restricted_title), fontWeight = FontWeight.SemiBold, color = C.Text)
                    Spacer(Modifier.height(4.dp))
                    Text(stringResource(R.string.restricted_steps), color = C.Muted, fontSize = 14.sp)
                    TextButton({
                        ctx.startActivity(
                            Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                android.net.Uri.parse("package:${ctx.packageName}"))
                        )
                    }) { Text(stringResource(R.string.open_app_info), color = C.Accent) }
                }
            },
            confirmButton = {
                TextButton({ showDisclosure = false; ctx.startActivity(Readiness.accessibilitySettings()) }) {
                    Text(stringResource(R.string.disclosure_ok), color = C.Accent)
                }
            },
            dismissButton = { TextButton({ showDisclosure = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

/** Return to our app after the VW app has been opened for a test. */
suspend fun bringBack(ctx: Context) {
    val svc = VwAccessibilityService.instance
    if (svc != null) { svc.returnTo(MainActivity::class.java); return }
    val i = Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
    try { ctx.startActivity(i) } catch (_: Exception) {}
}

@Composable
private fun CheckRow(title: String, sub: String, ok: Boolean, action: String, okAction: String? = null, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(if (ok) "✓" else "!", color = if (ok) C.Green else C.Accent, fontSize = 18.sp,
            fontWeight = FontWeight.Bold, modifier = Modifier.width(28.dp))
        Column(Modifier.weight(1f)) {
            Text(title, color = C.Text, fontWeight = FontWeight.Medium)
            Hint(sub)
        }
        if (!ok) TextButton(onClick) { Text(action, color = C.Accent) }
        else if (okAction != null) TextButton(onClick) { Text(okAction, color = C.Muted) }
    }
}

@Composable
fun VwPicker(ctx: Context, onClose: () -> Unit) {
    val apps = remember { Readiness.launcherApps(ctx) }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.pick_vw)) },
        text = {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(apps) { a ->
                    Column(
                        Modifier.fillMaxWidth().clickable {
                            SettingsStore.update { it.copy(vwPackage = a.pkg, vwPackageManual = true) }
                            VwAccessibilityService.instance?.restrictTo(a.pkg)
                            onClose()
                        }.padding(vertical = 10.dp)
                    ) {
                        Text(a.label, color = if (Readiness.looksLikeVw(a)) C.Accent else C.Text, fontWeight = FontWeight.Medium)
                        Hint(a.pkg)
                    }
                }
            }
        },
        confirmButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        containerColor = C.Card,
    )
}
