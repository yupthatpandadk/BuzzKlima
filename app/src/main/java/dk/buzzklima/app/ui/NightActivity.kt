package dk.buzzklima.app.ui

import android.app.Activity
import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import dk.buzzklima.app.R
import dk.buzzklima.app.camper.CamperService
import dk.buzzklima.app.camper.WakeAlarm
import dk.buzzklima.app.data.Phase
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.theme.BuzzTheme
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/**
 * The bedside screen. It keeps the phone awake and unlocked-ready all night,
 * which is what lets the app operate the VW app at every restart.
 */
class NightActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        WindowCompat.setDecorFitsSystemWindows(window, false)
        WindowInsetsControllerCompat(window, window.decorView).apply {
            hide(WindowInsetsCompat.Type.systemBars())
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        }
        handleQuick(intent)
        setContent { BuzzTheme { NightScreen(askStop.value) { askStop.value = false } } }
    }

    /** Set when the quick tile or widget asked to stop camper mode. */
    private val askStop = androidx.compose.runtime.mutableStateOf(false)

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        handleQuick(intent)
    }

    /** Start/stop requests from the quick-settings tile and the widget (we are on screen now). */
    private fun handleQuick(i: android.content.Intent?) {
        when (i?.getStringExtra(dk.buzzklima.app.surfaces.QuickStart.EXTRA)) {
            dk.buzzklima.app.surfaces.QuickStart.START ->
                if (!SessionStore.value.active && dk.buzzklima.app.surfaces.QuickStart.canStart(this))
                    CamperService.send(this, CamperService.ACTION_START)
            dk.buzzklima.app.surfaces.QuickStart.STOP -> if (SessionStore.value.active) askStop.value = true
        }
        i?.removeExtra(dk.buzzklima.app.surfaces.QuickStart.EXTRA)
    }
}

private fun setBrightness(a: Activity, value: Float) {
    val lp = a.window.attributes
    lp.screenBrightness = value
    a.window.attributes = lp
}

@Composable
private fun NightScreen(askStop: Boolean = false, onAskStopShown: () -> Unit = {}) {
    val ctx = LocalContext.current
    val activity = ctx as Activity
    val st by SessionStore.flow.collectAsState()
    val s by SettingsStore.flow.collectAsState()
    val ringing by WakeAlarm.ringing.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var boostUntil by remember { mutableLongStateOf(0L) }
    var shift by remember { mutableStateOf(0 to 0) }
    var confirmStop by remember { mutableStateOf(false) }
    LaunchedEffect(askStop) { if (askStop) { confirmStop = true; onAskStopShown() } }

    LaunchedEffect(Unit) {
        var lastMinute = -1
        while (true) {
            now = System.currentTimeMillis()
            val m = Calendar.getInstance().get(Calendar.MINUTE)
            if (m != lastMinute) { lastMinute = m; shift = Random.nextInt(-10, 11) to Random.nextInt(-14, 15) } // OLED burn-in protection
            delay(1_000)
        }
    }

    // Brightness: animal mode never dims (people/animals may need to see it); tap = bright for 15 s.
    val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
    val nightHours = hour >= 21 || hour < 8
    val brightness = when {
        ringing != null -> 1f
        now < boostUntil -> 0.6f
        s.animalMode -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        s.autoDimAtNight && !nightHours -> WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE
        else -> s.nightBrightness / 100f
    }
    LaunchedEffect(brightness) { setBrightness(activity, brightness) }

    val clock = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dim = Color(0xFFB5AE9C)   // moonlight, dimmed for the dark

    Box(
        Modifier.fillMaxSize().background(Color.Black).pointerInput(Unit) {
            detectTapGestures(
                onTap = { boostUntil = System.currentTimeMillis() + 15_000 },
                onLongPress = { confirmStop = true },
            )
        },
        contentAlignment = Alignment.Center,
    ) {
        Column(
            Modifier.offset(shift.first.dp, shift.second.dp).padding(28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Text(clock.format(Date(now)), style = T.display.copy(fontSize = 112.sp, lineHeight = 116.sp, color = dim))
            Spacer(Modifier.height(8.dp))

            val (dotColor, status) = when {
                !st.active -> C.Muted to (dk.buzzklima.app.data.NightReport.from(st, s.chargerKm)?.let { reportText(ctx, it) }
                    ?: st.stopReason.ifBlank { stringResource(R.string.camper_off) })
                st.phase == Phase.WAITING -> C.Muted to stringResource(R.string.status_waiting, fmtTime(st.startAt))
                st.phase == Phase.RUNNING -> C.Accent to stringResource(R.string.status_running, fmtTime(st.lastConfirmedStartAt))
                st.phase == Phase.RESTARTING -> C.Accent to stringResource(R.string.status_restarting)
                else -> C.Red to stringResource(R.string.status_problem, st.message)
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dotColor))
                Spacer(Modifier.width(8.dp))
                Text(status, color = dim, fontSize = 16.sp)
            }
            Spacer(Modifier.height(28.dp))

            if (st.active) {
                Column(Modifier.width(320.dp)) {
                    NightStrip(
                        start = st.startAt, end = st.endAt, intervalMin = s.intervalMin,
                        night = nightBand(s, st.startAt, st.endAt), nightDrop = s.nightDrop,
                        batteryStart = null, batteryEnd = null, guardLimit = null,
                        now = if (st.phase == Phase.WAITING) null else maxOf(now, st.startAt), dim = 0.55f,
                    )
                    Spacer(Modifier.height(18.dp))
                    NightRow(stringResource(R.string.next_restart), if (st.nextTickAt > now) fmtTime(st.nextTickAt) else "–")
                    NightRow(stringResource(R.string.ends), fmtTime(st.endAt))
                    NightRow(stringResource(R.string.battery), batteryText(st.lastBattery, st.startBattery, ctx))
                    NightRow(stringResource(R.string.outside), "${Math.round(st.outsideTemp)}°")
                    NightRow(stringResource(R.string.range), if (st.lastRange >= 0) "${st.lastRange} km" else "–")
                }
                Spacer(Modifier.height(24.dp))
                Text(stringResource(R.string.night_hint), color = Color(0xFF4A535C), fontSize = 12.sp)
                Text(stringResource(R.string.night_no_power_button), color = Color(0xFF4A535C), fontSize = 12.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.padding(top = 4.dp))
            } else {
                TextButton({
                    ctx.startActivity(Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT))
                    activity.finish()
                }) { Text(stringResource(R.string.back_to_app), color = C.Accent) }
            }

            if (ringing != null) {
                Spacer(Modifier.height(20.dp))
                BigButton(stringResource(R.string.alarm_stop), color = C.Red) {
                    CamperService.send(ctx, CamperService.ACTION_ALARM_OFF)
                }
            }
        }
    }

    if (confirmStop && st.active) {
        AlertDialog(
            onDismissRequest = { confirmStop = false },
            title = { Text(stringResource(R.string.stop_confirm_title)) },
            text = { Text(stringResource(R.string.stop_confirm_text)) },
            confirmButton = { TextButton({ confirmStop = false; CamperService.send(ctx, CamperService.ACTION_STOP) }) {
                Text(stringResource(R.string.stop_camper), color = C.Red) } },
            dismissButton = { TextButton({ confirmStop = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

@Composable
private fun NightRow(label: String, value: String) {
    Column {
        Row(Modifier.fillMaxWidth().padding(vertical = 12.dp)) {
            Text(label, style = T.body.copy(color = Color(0xFF66738A)), modifier = Modifier.weight(1f))
            Text(value, style = T.numberSmall.copy(fontSize = 17.sp, color = Color(0xFFA9A291)))
        }
        Box(Modifier.fillMaxWidth().height(1.dp).background(Color(0xFF161E2C)))
    }
}
