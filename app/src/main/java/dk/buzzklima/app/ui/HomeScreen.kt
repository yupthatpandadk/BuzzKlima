package dk.buzzklima.app.ui

import android.content.Intent
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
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
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.automation.VwAutomator
import dk.buzzklima.app.camper.CamperService
import dk.buzzklima.app.camper.Schedule
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.Phase
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.Settings
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.StatsStore
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt

fun fmtTime(t: Long): String = DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(t))

@Composable
fun HomeScreen(tick: Int) {
    val ctx = LocalContext.current
    val s by SettingsStore.flow.collectAsState()
    val st by SessionStore.flow.collectAsState()
    val car by CarStore.flow.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(30_000); now = System.currentTimeMillis() } }
    LaunchedEffect(s.weatherEnabled, s.weatherPlace, car.place) { Weather.refresh() }
    LaunchedEffect(Unit) { dk.buzzklima.app.data.Updates.check(ctx) }

    val ready = remember(tick, s.vwPackage) { Readiness.allOk(ctx, s.vwPackage) }
    var confirmAnimal by remember { mutableStateOf(false) }

    val start = Schedule.plannedStart(s, now)
    val end = Schedule.plannedEnd(s, start)
    val mins = ((end - start) / 60_000L).toInt()
    val okLength = end - start >= Schedule.MIN_SESSION_MS

    fun startCamper() {
        CamperService.send(ctx, CamperService.ACTION_START)
        ctx.startActivity(Intent(ctx, NightActivity::class.java))
    }

    Column(Modifier.fillMaxSize()) {
        Column(
            Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(s.carName, style = T.title, modifier = Modifier.weight(1f))
                when {
                    st.active && st.phase == Phase.PROBLEM -> Chip(stringResource(R.string.chip_problem), C.Red)
                    st.active -> Chip(stringResource(R.string.chip_running), C.Accent)
                    ready -> Chip(stringResource(R.string.chip_ready), C.Green)
                    else -> Chip(stringResource(R.string.chip_setup), C.Accent)
                }
            }

            UpdateBanner()
            if (!ready) SetupChecklist(tick)

            if (st.active) {
                ActivePanel(now)
                CarPanel(canCheck = false)
            } else {
                TonightPanel(s, start, end)
                PresetRow(s)
                TemperatureControl(s)
                PlanPanel(s, start, end, mins)
                CarPanel(canCheck = ready)
                SafetyTags(s)
                Hint(stringResource(R.string.cabin_monitoring), Modifier.padding(horizontal = 6.dp))
            }
            Spacer(Modifier.height(8.dp))
        }

        // The one action, always in reach.
        if (!st.active) {
            val phone = rememberPhonePower()
            Column(Modifier.fillMaxWidth().background(C.Bg).padding(horizontal = 18.dp, vertical = 12.dp)) {
                if (!okLength) Hint(stringResource(R.string.too_short), Modifier.padding(bottom = 8.dp), C.Red)
                if (!phone.charging) Hint(
                    stringResource(R.string.phone_not_charging, phone.percent.coerceAtLeast(0)),
                    Modifier.padding(bottom = 8.dp), if (phone.percent in 0..40) C.Red else C.Accent,
                )
                val missing = remember(tick, s.vwPackage) { Readiness.missing(ctx, s.vwPackage) }
                BigButton(
                    if (!ready) stringResource(R.string.setup_steps_left, missing) else stringResource(R.string.start_camper),
                    enabled = ready && okLength,
                ) {
                    if (s.animalMode) confirmAnimal = true else startCamper()
                }
            }
        }
    }

    if (confirmAnimal) {
        AlertDialog(
            onDismissRequest = { confirmAnimal = false },
            title = { Text(stringResource(R.string.animal_confirm_title)) },
            text = { Text(stringResource(R.string.animal_confirm_text)) },
            confirmButton = { TextButton({ confirmAnimal = false; startCamper() }) { Text(stringResource(R.string.start), color = C.Accent) } },
            dismissButton = { TextButton({ confirmAnimal = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

/** Shown when a newer version is on GitHub: what's new + download. */
@Composable
fun UpdateBanner() {
    val ctx = LocalContext.current
    val u by dk.buzzklima.app.data.Updates.flow.collectAsState()
    val info = u ?: return
    var showNotes by remember { mutableStateOf(false) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
            .background(C.Accent.copy(alpha = 0.12f)).padding(horizontal = 18.dp, vertical = 14.dp)
    ) {
        Text(stringResource(R.string.update_title, info.name), style = T.heading.copy(color = C.Accent))
        Hint(stringResource(R.string.update_sub), Modifier.padding(top = 2.dp))
        if (showNotes && info.notes.isNotBlank()) {
            Text(info.notes, style = T.small.copy(color = C.Text), modifier = Modifier.padding(top = 10.dp))
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (info.notes.isNotBlank()) OutlineButton(
                stringResource(if (showNotes) R.string.update_hide_notes else R.string.update_notes), Modifier.weight(1f)
            ) { showNotes = !showNotes }
            OutlineButton(stringResource(R.string.update_download), Modifier.weight(1f), C.Accent) {
                ctx.startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(info.apkUrl)))
            }
        }
    }
}

/** Tonight at a glance: the night strip with the battery forecast. */
@Composable
private fun TonightPanel(s: Settings, start: Long, end: Long) {
    val car by CarStore.flow.collectAsState()
    StatsStore.flow.collectAsState()
    Weather.flow.collectAsState()
    val model = StatsStore.model
    val outside = Weather.outsideFor(start, end)
    val hours = (end - start) / 3_600_000.0
    val forecast = model.forecast(hours, s.targetTemp, outside)
    val bStart = car.battery.takeIf { it >= 0 }

    SectionCard {
        Text(stringResource(R.string.tonight), style = T.heading)
        Spacer(Modifier.height(14.dp))
        NightStrip(
            start = start, end = end, intervalMin = s.intervalMin,
            night = nightBand(s, start, end), nightDrop = s.nightDrop,
            batteryStart = bStart, batteryEnd = bStart?.let { it - forecast },
            guardLimit = if (s.batteryGuardEnabled) s.batteryLimit else null, now = null,
        )
        Spacer(Modifier.height(10.dp))
        Hint(
            stringResource(R.string.uses_about, forecast.roundToInt()) + " " +
                (if (model.sessions == 0) stringResource(R.string.estimate_default) else stringResource(R.string.estimate_fitted, model.sessions))
        )
        if (bStart == null) Hint(stringResource(R.string.check_for_battery), Modifier.padding(top = 4.dp))
        if (bStart != null && s.batteryGuardEnabled && bStart - forecast < s.batteryLimit) {
            val perHour = model.perHour(s.targetTemp, outside)
            val stopAt = start + ((bStart - s.batteryLimit).coerceAtLeast(0) / perHour * 3_600_000).toLong()
            Hint(stringResource(R.string.guard_will_stop, fmtTime(stopAt), s.batteryLimit), Modifier.padding(top = 6.dp), C.Red)
        }
    }
}

/** One-tap setups: built-in ones plus the user's own (long-press to delete). */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PresetRow(s: Settings) {
    val custom by dk.buzzklima.app.data.PresetStore.custom.collectAsState()
    var saving by remember { mutableStateOf(false) }
    var deleting by remember { mutableStateOf<dk.buzzklima.app.data.Preset?>(null) }
    var animalPending by remember { mutableStateOf<dk.buzzklima.app.data.Preset?>(null) }

    fun apply(p: dk.buzzklima.app.data.Preset) {
        if (p.animalMode && !s.animalModeAccepted) animalPending = p
        else SettingsStore.update { p.applyTo(it) }
    }

    Column {
        Label(stringResource(R.string.presets_title))
        Spacer(Modifier.height(8.dp))
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            (dk.buzzklima.app.data.PresetStore.builtIns + custom).forEach { p ->
                val name = when (p.id) {
                    "night" -> stringResource(R.string.preset_night)
                    "cold" -> stringResource(R.string.preset_cold)
                    "dog" -> stringResource(R.string.preset_dog)
                    else -> p.name
                }
                PresetChip(name, p.matches(s), onLongClick = if (p.builtIn) null else ({ deleting = p })) { apply(p) }
            }
            PresetChip("+ " + stringResource(R.string.preset_save), false) { saving = true }
        }
    }

    if (saving) {
        var name by remember { mutableStateOf("") }
        AlertDialog(
            onDismissRequest = { saving = false },
            title = { Text(stringResource(R.string.preset_save_title)) },
            text = {
                Column {
                    Hint(stringResource(R.string.preset_save_sub))
                    Spacer(Modifier.height(10.dp))
                    androidx.compose.material3.OutlinedTextField(
                        value = name, onValueChange = { name = it.take(24) }, singleLine = true,
                        placeholder = { Text(stringResource(R.string.preset_name_hint)) },
                    )
                }
            },
            confirmButton = {
                TextButton({
                    if (name.isNotBlank()) dk.buzzklima.app.data.PresetStore.save(dk.buzzklima.app.data.Preset.from(s, name))
                    saving = false
                }) { Text(stringResource(R.string.preset_save), color = C.Accent) }
            },
            dismissButton = { TextButton({ saving = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
    deleting?.let { p ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.preset_delete_title, p.name)) },
            confirmButton = { TextButton({ dk.buzzklima.app.data.PresetStore.delete(p.id); deleting = null }) {
                Text(stringResource(R.string.preset_delete), color = C.Red) } },
            dismissButton = { TextButton({ deleting = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
    animalPending?.let { p ->
        AlertDialog(
            onDismissRequest = { animalPending = null },
            title = { Text(stringResource(R.string.animal_mode)) },
            text = { Text(stringResource(R.string.animal_accept_text)) },
            confirmButton = { TextButton({
                SettingsStore.update { p.applyTo(it).copy(animalModeAccepted = true) }; animalPending = null
            }) { Text(stringResource(R.string.i_understand), color = C.Accent) } },
            dismissButton = { TextButton({ animalPending = null }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
private fun PresetChip(text: String, selected: Boolean, onLongClick: (() -> Unit)? = null, onClick: () -> Unit) {
    Box(
        Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) C.Accent.copy(alpha = 0.15f) else C.Inner)
            .border(1.dp, if (selected) C.Accent else C.Inner, RoundedCornerShape(50))
            .combinedClickable(onClick = onClick, onLongClick = onLongClick)
            .padding(horizontal = 16.dp, vertical = 9.dp),
    ) {
        Text(text, maxLines = 1, style = T.body.copy(
            color = if (selected) C.Accent else C.Text, fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
        ))
    }
}

/** The target temperature as a big instrument-style number. */
@Composable
private fun TemperatureControl(s: Settings) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundButton("−", s.targetTemp > Settings.MIN_TEMP, size = 52) { SettingsStore.update { it.copy(targetTemp = it.targetTemp - 0.5) } }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(s.targetTemp.deg(), style = T.display, textAlign = TextAlign.Center)
            Hint(stringResource(R.string.inside_temp))
        }
        RoundButton("+", s.targetTemp < Settings.MAX_TEMP, size = 52) { SettingsStore.update { it.copy(targetTemp = it.targetTemp + 0.5) } }
    }
}

@Composable
private fun PlanPanel(s: Settings, start: Long, end: Long, mins: Int) {
    SectionCard {
        Segmented(
            listOf(stringResource(R.string.start_now), stringResource(R.string.start_later)),
            if (s.startLater) 1 else 0,
        ) { i -> SettingsStore.update { it.copy(startLater = i == 1) } }
        Spacer(Modifier.height(10.dp))
        if (s.startLater) {
            PanelRow(stringResource(R.string.start_at)) {
                DateTimeField(start) { day, h, m -> SettingsStore.update { it.copy(laterDate = day, laterHour = h, laterMinute = m) } }
            }
        }
        PanelRow(stringResource(R.string.end)) {
            DateTimeField(end) { day, h, m -> SettingsStore.update { it.copy(endDate = day, endHour = h, endMinute = m) } }
        }
        Spacer(Modifier.height(6.dp))
        Hint(stringResource(R.string.duration_total, mins / 60, mins % 60))
        if (mins > 16 * 60) Hint(stringResource(R.string.long_session), Modifier.padding(top = 4.dp), C.Accent)
    }
}

/** Battery, range and outside temperature from the VW app + weather, with "Check now". */
@Composable
private fun CarPanel(canCheck: Boolean) {
    val ctx = LocalContext.current
    val s by SettingsStore.flow.collectAsState()
    val car by CarStore.flow.collectAsState()
    val w by Weather.flow.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.car_title), style = T.heading)
                Hint(if (car.at > 0) stringResource(R.string.checked_at, fmtTime(car.at)) else stringResource(R.string.not_checked))
            }
            if (canCheck) {
                OutlineButton(if (checking) stringResource(R.string.checking) else stringResource(R.string.check_now)) {
                    if (checking) return@OutlineButton
                    checking = true; error = null
                    scope.launch {
                        val r = withContext(Dispatchers.Default) { VwAutomator.peek(ctx) }
                        CarStore.update(r.battery, r.range, r.outside, r.place)
                        bringBack(ctx)
                        if (!r.ok) error = r.reason
                        Weather.refresh()
                        checking = false
                    }
                }
            }
        }
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Bottom) {
            Text(if (car.battery >= 0) "${car.battery} %" else "– %", style = T.number.copy(fontSize = 34.sp))
            Spacer(Modifier.width(12.dp))
            if (car.range >= 0) Text("${car.range} km", style = T.numberSmall.copy(color = C.Muted), modifier = Modifier.padding(bottom = 4.dp))
        }
        Spacer(Modifier.height(8.dp))
        BatteryBar(car.battery, if (s.batteryGuardEnabled) s.batteryLimit else null)

        Divider()
        val hasWeather = s.weatherEnabled && w.valid
        if (hasWeather) {
            PanelRow(stringResource(R.string.outside_now, w.place)) {
                Text((w.current ?: car.outside)?.let { "${it.roundToInt()}°" } ?: "–", style = T.numberSmall)
            }
            val night = w.min(System.currentTimeMillis(), System.currentTimeMillis() + 12 * 3_600_000L)
            if (night != null) PanelRow(stringResource(R.string.lowest_tonight)) { Text("${night.roundToInt()}°", style = T.numberSmall) }
            Hint(stringResource(R.string.weather_attribution), Modifier.padding(top = 4.dp))
        } else {
            PanelRow(stringResource(R.string.outside)) {
                val vw = car.outside
                if (vw != null) Text("${vw.roundToInt()}°", style = T.numberSmall)
                else Stepper(s.outsideTemp.roundToInt().toString() + "°",
                    onMinus = { SettingsStore.update { it.copy(outsideTemp = it.outsideTemp - 1) } },
                    onPlus = { SettingsStore.update { it.copy(outsideTemp = it.outsideTemp + 1) } })
            }
            Hint(
                when {
                    car.outside != null -> stringResource(R.string.outside_from_vw)
                    !s.weatherEnabled -> stringResource(R.string.weather_off)
                    else -> stringResource(R.string.weather_missing)
                }
            )
        }
        error?.let { Hint(it, Modifier.padding(top = 8.dp), C.Red) }
    }
}

/** A battery gauge with the battery-guard limit marked. */
@Composable
private fun BatteryBar(battery: Int, limit: Int?) {
    Box(Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)).background(C.Inner)) {
        if (battery >= 0) {
            val f = (battery / 100f).coerceIn(0f, 1f)
            val col = if (limit != null && battery < limit + 10) C.Red else C.Green
            Box(Modifier.fillMaxWidth(f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(col))
        }
        if (limit != null) {
            Row(Modifier.fillMaxWidth()) {
                if (limit > 0) Spacer(Modifier.weight(limit.toFloat()))
                Box(Modifier.width(2.dp).height(8.dp).background(C.Text.copy(alpha = 0.7f)))
                Spacer(Modifier.weight((100 - limit).toFloat().coerceAtLeast(0.01f)))
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SafetyTags(s: Settings) {
    val tags = buildList {
        if (s.batteryGuardEnabled) add(stringResource(R.string.battery_guard_short, s.batteryLimit))
        if (s.wakeAlarm) add(stringResource(R.string.wake_alarm_short))
        if (s.nightTempEnabled) add(stringResource(R.string.night_temp_short, s.nightDrop))
        if (s.animalMode) add(stringResource(R.string.animal_mode_short))
    }
    Column(Modifier.padding(horizontal = 2.dp)) {
        Label(stringResource(R.string.safety_title))
        Spacer(Modifier.height(8.dp))
        if (tags.isEmpty()) Hint(stringResource(R.string.no_safety), color = C.Red)
        else FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            tags.forEach { Tag(it) }
        }
    }
}

@Composable
private fun ActivePanel(now: Long) {
    val ctx = LocalContext.current
    val s by SettingsStore.flow.collectAsState()
    val st by SessionStore.flow.collectAsState()
    var confirmStop by remember { mutableStateOf(false) }
    val model = StatsStore.model
    val bEnd = if (st.lastBattery >= 0) {
        val left = ((st.endAt - now).coerceAtLeast(0)) / 3_600_000.0
        st.lastBattery - model.forecast(left, st.currentTarget, Weather.outsideFor(now, st.endAt))
    } else null
    val nowSince = maxOf(now, st.startAt)

    SectionCard {
        val status = when (st.phase) {
            Phase.WAITING -> stringResource(R.string.status_waiting, fmtTime(st.startAt))
            Phase.RUNNING -> stringResource(R.string.status_running, fmtTime(st.lastConfirmedStartAt))
            Phase.RESTARTING -> stringResource(R.string.status_restarting)
            Phase.PROBLEM -> stringResource(R.string.status_problem, st.message)
            else -> ""
        }
        Text(status, style = T.heading.copy(color = if (st.phase == Phase.PROBLEM) C.Red else C.Text))
        Spacer(Modifier.height(16.dp))
        NightStrip(
            start = st.startAt, end = st.endAt, intervalMin = s.intervalMin,
            night = nightBand(s, st.startAt, st.endAt), nightDrop = s.nightDrop,
            batteryStart = st.lastBattery.takeIf { it >= 0 }, batteryEnd = bEnd,
            guardLimit = if (s.batteryGuardEnabled) s.batteryLimit else null,
            now = if (st.phase == Phase.WAITING) null else nowSince,
        )
        Divider()
        PanelRow(stringResource(R.string.next_restart)) { Text(if (st.nextTickAt > now) fmtTime(st.nextTickAt) else "–", style = T.numberSmall) }
        PanelRow(stringResource(R.string.target)) { Text(st.currentTarget.deg(), style = T.numberSmall) }
        PanelRow(stringResource(R.string.restarts)) {
            Text("${st.restarts}", style = T.numberSmall)
            if (st.failures > 0) Text("  " + stringResource(R.string.errors_n, st.failures), style = T.small.copy(color = C.Red))
        }
        Spacer(Modifier.height(14.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            OutlineButton(stringResource(R.string.open_night), Modifier.weight(1f)) {
                ctx.startActivity(Intent(ctx, NightActivity::class.java))
            }
            OutlineButton(stringResource(R.string.stop_camper), Modifier.weight(1f), C.Red) { confirmStop = true }
        }
    }
    if (confirmStop) {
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

/** Live phone battery + charger state (updates when the charger is plugged in or out). */
@Composable
fun rememberPhonePower(): dk.buzzklima.app.data.PhonePower {
    val ctx = LocalContext.current
    var p by remember { mutableStateOf(dk.buzzklima.app.data.PhoneBattery.now(ctx)) }
    androidx.compose.runtime.DisposableEffect(Unit) {
        val r = object : android.content.BroadcastReceiver() {
            override fun onReceive(c: android.content.Context, i: Intent) { p = dk.buzzklima.app.data.PhoneBattery.from(i) }
        }
        androidx.core.content.ContextCompat.registerReceiver(
            ctx, r, android.content.IntentFilter(Intent.ACTION_BATTERY_CHANGED),
            androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
        )
        onDispose { try { ctx.unregisterReceiver(r) } catch (_: Exception) {} }
    }
    return p
}

fun batteryText(last: Int, start: Int, ctx: android.content.Context): String = when {
    last < 0 -> "–"
    start >= 0 && start >= last -> ctx.getString(R.string.battery_used, last, start - last)
    else -> "$last %"
}

@Composable
fun InfoRow(label: String, value: String) {
    PanelRow(label) { Text(value, style = T.numberSmall) }
}
