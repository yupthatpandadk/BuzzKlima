package dk.buzzklima.app.ui

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxSize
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
import dk.buzzklima.app.R
import dk.buzzklima.app.automation.VwAccessibilityService
import dk.buzzklima.app.automation.VwAutomator
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.theme.C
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

    val ready = rememberReady(s.vwPackage)
    val vwOk = ready.vw
    val a11yOk = ready.a11y
    val notifOk = ready.notif
    val battOk = ready.battery
    val fsOk = ready.fullScreen

    val vwLabel = if (vwOk) Readiness.launcherApps(ctx).firstOrNull { it.pkg == s.vwPackage }?.label ?: s.vwPackage
    else stringResource(R.string.setup_vw_missing)
    val steps = listOf(
        SetupStep(stringResource(R.string.setup_vw), stringResource(R.string.setup_vw_sub), vwOk,
            stringResource(R.string.choose), doneDetail = vwLabel, doneAction = stringResource(R.string.change)) { showPicker = true },
        SetupStep(stringResource(R.string.setup_a11y), stringResource(R.string.setup_a11y_sub), a11yOk,
            stringResource(R.string.turn_on)) { showDisclosure = true },
        SetupStep(stringResource(R.string.setup_notif), stringResource(R.string.setup_notif_sub), notifOk,
            stringResource(R.string.allow)) {
            if (Build.VERSION.SDK_INT >= 33) notifLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            else ctx.startActivity(Readiness.notificationSettings(ctx))
        },
        SetupStep(stringResource(R.string.setup_alarm), stringResource(R.string.setup_alarm_sub), fsOk,
            stringResource(R.string.allow)) { ctx.startActivity(Readiness.fullScreenSettings(ctx)) },
        SetupStep(stringResource(R.string.setup_battery), stringResource(R.string.setup_battery_sub), battOk,
            stringResource(R.string.allow)) { ctx.startActivity(Readiness.batterySettings(ctx)) },
    )
    val doneCount = steps.count { it.done }
    val current = steps.indexOfFirst { !it.done }

    SectionCard {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(stringResource(R.string.setup_title), style = dk.buzzklima.app.ui.theme.T.heading, modifier = Modifier.weight(1f))
            Text(stringResource(R.string.setup_progress, doneCount, steps.size),
                style = dk.buzzklima.app.ui.theme.T.small.copy(color = if (current < 0) C.Green else C.Muted))
        }
        if (current >= 0) Hint(stringResource(R.string.setup_sub), Modifier.padding(top = 2.dp))
        Spacer(Modifier.height(12.dp))
        // Segmented progress: one segment per step.
        Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            steps.forEach { st ->
                Box(Modifier.weight(1f).height(4.dp).clip(RoundedCornerShape(2.dp))
                    .background(if (st.done) C.Green else C.Inner))
            }
        }
        Spacer(Modifier.height(8.dp))
        steps.forEachIndexed { i, st -> StepRow(i + 1, st, isCurrent = i == current) }

        if (showTest && vwOk && a11yOk) {
            Divider()
            Hint(stringResource(R.string.test_sub))
            Spacer(Modifier.padding(4.dp))
            OutlineButton(if (testing) stringResource(R.string.testing) else stringResource(R.string.test_button), Modifier.fillMaxWidth()) {
                if (testing) return@OutlineButton
                testing = true
                scope.launch {
                    val r = withContext(Dispatchers.Default) { VwAutomator.peek(ctx) }
                    dk.buzzklima.app.data.CarStore.update(r.battery, r.range, r.outside, r.place)
                    dk.buzzklima.app.data.Weather.refresh()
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

private class SetupStep(
    val title: String, val sub: String, val done: Boolean, val action: String,
    val doneDetail: String? = null, val doneAction: String? = null, val onClick: () -> Unit,
)

/**
 * One setup step. Done: a quiet line with a green tick. The next step to do: expanded with
 * its explanation and one clear button. Later steps: just the number and the title.
 */
@Composable
private fun StepRow(n: Int, st: SetupStep, isCurrent: Boolean) {
    Row(
        Modifier.fillMaxWidth().padding(vertical = if (isCurrent) 12.dp else 8.dp),
        verticalAlignment = if (isCurrent) Alignment.Top else Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(28.dp).clip(CircleShape)
                .background(if (st.done) C.Green.copy(alpha = 0.15f) else if (isCurrent) C.Accent.copy(alpha = 0.15f) else C.Inner),
            contentAlignment = Alignment.Center,
        ) {
            Text(if (st.done) "✓" else "$n", fontSize = 13.sp, fontWeight = FontWeight.Bold,
                color = if (st.done) C.Green else if (isCurrent) C.Accent else C.Muted)
        }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(st.title, fontWeight = if (isCurrent) FontWeight.SemiBold else FontWeight.Normal,
                color = if (st.done) C.Muted else C.Text, fontSize = if (isCurrent) 17.sp else 15.sp)
            if (st.done && st.doneDetail != null) Hint(st.doneDetail)
            if (isCurrent) {
                Spacer(Modifier.height(4.dp))
                Hint(st.sub)
                Spacer(Modifier.height(12.dp))
                BigButton(st.action, onClick = st.onClick)
            }
        }
        if (st.done && st.doneAction != null) TextButton(st.onClick) { Text(st.doneAction, color = C.Muted) }
        if (!st.done && !isCurrent) TextButton(st.onClick) { Text(st.action, color = C.Muted) }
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


/**
 * First screen until setup is finished: nothing else in the app is reachable before every
 * safety step is done. Opens the normal app by itself when the last step gets its tick.
 */
@Composable
fun SetupGate(tick: Int) {
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
    ) {
        Spacer(Modifier.height(36.dp))
        Text("☾", fontSize = 40.sp, color = C.Accent)
        Spacer(Modifier.height(10.dp))
        Text(stringResource(R.string.welcome_title), style = dk.buzzklima.app.ui.theme.T.title)
        Spacer(Modifier.height(6.dp))
        Text(stringResource(R.string.welcome_sub), style = dk.buzzklima.app.ui.theme.T.body.copy(color = C.Muted))
        Spacer(Modifier.height(22.dp))
        SetupChecklist(tick)
        Spacer(Modifier.height(16.dp))
        Hint(stringResource(R.string.welcome_footer), Modifier.padding(horizontal = 6.dp))
        Spacer(Modifier.height(28.dp))
    }
}
