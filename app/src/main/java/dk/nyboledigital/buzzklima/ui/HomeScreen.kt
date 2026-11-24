package dk.nyboledigital.buzzklima.ui

import android.content.Intent
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.camper.CamperService
import dk.nyboledigital.buzzklima.camper.Schedule
import dk.nyboledigital.buzzklima.data.Phase
import dk.nyboledigital.buzzklima.data.SessionStore
import dk.nyboledigital.buzzklima.data.Settings
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.data.CarStore
import dk.nyboledigital.buzzklima.data.StatsStore
import dk.nyboledigital.buzzklima.data.Weather
import dk.nyboledigital.buzzklima.automation.VwAutomator
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import dk.nyboledigital.buzzklima.ui.theme.C
import kotlinx.coroutines.delay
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

    val ready = remember(tick, s.vwPackage) { Readiness.allOk(ctx, s.vwPackage) }
    var confirmAnimal by remember { mutableStateOf(false) }

    fun start() {
        CamperService.send(ctx, CamperService.ACTION_START)
        ctx.startActivity(Intent(ctx, NightActivity::class.java))
    }

    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // Header
        Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(s.carName, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            when {
                st.active && st.phase == Phase.PROBLEM -> Chip(stringResource(R.string.chip_problem), C.Red)
                st.active -> Chip(stringResource(R.string.chip_running), C.Accent)
                ready -> Chip(stringResource(R.string.chip_ready), C.Green)
                else -> Chip(stringResource(R.string.chip_setup), C.Accent)
            }
        }

        if (!ready) SetupChecklist(tick)

        CarNowCard(ready && !st.active)

        if (st.active) {
            ActiveCard(now)
        } else {

            // Temperature
            SectionCard {
                Label(stringResource(R.string.inside_temp))
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween) {
                    RoundButton("−", s.targetTemp > Settings.MIN_TEMP) { SettingsStore.update { it.copy(targetTemp = it.targetTemp - 0.5) } }
                    Text(s.targetTemp.deg(), color = C.Text, fontSize = 56.sp, fontWeight = FontWeight.Light)
                    RoundButton("+", s.targetTemp < Settings.MAX_TEMP) { SettingsStore.update { it.copy(targetTemp = it.targetTemp + 0.5) } }
                }
                Hint(stringResource(R.string.temp_range, Settings.MIN_TEMP.deg(), Settings.MAX_TEMP.deg(), 0.5.one() + "°"),
                    Modifier.align(Alignment.CenterHorizontally))
            }

            // Start / end
            val start = Schedule.plannedStart(s, now)
            val end = Schedule.plannedEnd(s, start)
            val mins = ((end - start) / 60_000L).toInt()
            SectionCard {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Column(Modifier.weight(1f)) {
                        Label(stringResource(R.string.start))
                        Spacer(Modifier.height(8.dp))
                        Segmented(
                            listOf(stringResource(R.string.now), stringResource(R.string.later)),
                            if (s.startLater) 1 else 0,
                        ) { i -> SettingsStore.update { it.copy(startLater = i == 1) } }
                    }
                    Spacer(Modifier.padding(8.dp))
                    Column {
                        Label(stringResource(R.string.end))
                        Spacer(Modifier.height(4.dp))
                        Stepper(hm(s.endHour, s.endMinute),
                            onMinus = { SettingsStore.update { shiftEnd(it, -15) } },
                            onPlus = { SettingsStore.update { shiftEnd(it, 15) } })
                    }
                }
                if (s.startLater) {
                    Spacer(Modifier.height(12.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Label(stringResource(R.string.start_at))
                        Spacer(Modifier.weight(1f))
                        Stepper(hm(s.laterHour, s.laterMinute),
                            onMinus = { SettingsStore.update { shiftLater(it, -15) } },
                            onPlus = { SettingsStore.update { shiftLater(it, 15) } })
                    }
                }
                Spacer(Modifier.height(10.dp))
                Hint(
                    (if (s.startLater) stringResource(R.string.climate_from, fmtTime(start)) else stringResource(R.string.climate_now)) +
                        " · " + stringResource(R.string.duration, mins / 60, mins % 60)
                )
            }

            // Battery forecast (outside temperature from the weather forecast when available)
            ForecastCard(start, end, mins)

            // Summary of safety settings
            SectionCard {
                val parts = buildList {
                    if (s.animalMode) add(stringResource(R.string.animal_mode_short))
                    if (s.nightTempEnabled) add(stringResource(R.string.night_temp_short, s.nightDrop))
                    if (s.batteryGuardEnabled) add(stringResource(R.string.battery_guard_short, s.batteryLimit))
                    if (s.wakeAlarm) add(stringResource(R.string.wake_alarm_short))
                }
                Text(if (parts.isEmpty()) stringResource(R.string.no_safety) else parts.joinToString(" · "),
                    color = if (parts.isEmpty()) C.Red else C.Text, fontSize = 14.sp)
            }

            Hint(stringResource(R.string.cabin_monitoring), Modifier.padding(horizontal = 8.dp))

            BigButton(stringResource(R.string.start_camper), enabled = ready) {
                if (s.animalMode) confirmAnimal = true else start()
            }
        }
        Spacer(Modifier.height(16.dp))
    }

    if (confirmAnimal) {
        AlertDialog(
            onDismissRequest = { confirmAnimal = false },
            title = { Text(stringResource(R.string.animal_confirm_title)) },
            text = { Text(stringResource(R.string.animal_confirm_text)) },
            confirmButton = { TextButton({ confirmAnimal = false; start() }) { Text(stringResource(R.string.start), color = C.Accent) } },
            dismissButton = { TextButton({ confirmAnimal = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

private fun shiftEnd(s: Settings, d: Int): Settings {
    val t = ((s.endHour * 60 + s.endMinute + d) % 1440 + 1440) % 1440
    return s.copy(endHour = t / 60, endMinute = t % 60)
}

private fun shiftLater(s: Settings, d: Int): Settings {
    val t = ((s.laterHour * 60 + s.laterMinute + d) % 1440 + 1440) % 1440
    return s.copy(laterHour = t / 60, laterMinute = t % 60)
}

@Composable
private fun ActiveCard(now: Long) {
    val ctx = LocalContext.current
    val st by SessionStore.flow.collectAsState()
    var confirmStop by remember { mutableStateOf(false) }
    SectionCard {
        Label(stringResource(R.string.camper_on))
        Spacer(Modifier.height(6.dp))
        val status = when (st.phase) {
            Phase.WAITING -> stringResource(R.string.status_waiting, fmtTime(st.startAt))
            Phase.RUNNING -> stringResource(R.string.status_running, fmtTime(st.lastConfirmedStartAt))
            Phase.RESTARTING -> stringResource(R.string.status_restarting)
            Phase.PROBLEM -> stringResource(R.string.status_problem, st.message)
            else -> ""
        }
        Text(status, color = if (st.phase == Phase.PROBLEM) C.Red else C.Text, fontSize = 18.sp)
        Divider()
        InfoRow(stringResource(R.string.next_restart), if (st.nextTickAt > now) fmtTime(st.nextTickAt) else "–")
        InfoRow(stringResource(R.string.ends), fmtTime(st.endAt))
        InfoRow(stringResource(R.string.target), st.currentTarget.deg())
        InfoRow(stringResource(R.string.battery), batteryText(st.lastBattery, st.startBattery, ctx))
        InfoRow(stringResource(R.string.restarts), "${st.restarts}  ·  ${stringResource(R.string.errors)} ${st.failures}")
        Spacer(Modifier.height(12.dp))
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

fun batteryText(last: Int, start: Int, ctx: android.content.Context): String = when {
    last < 0 -> "–"
    start >= 0 && start >= last -> ctx.getString(R.string.battery_used, last, start - last)
    else -> "$last %"
}

@Composable
fun InfoRow(label: String, value: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp)) {
        Text(label, color = C.Muted, modifier = Modifier.weight(1f))
        Text(value, color = C.Text)
    }
}


/** Battery, range and outside temperature as last read from the VW app, with a "Check now" button. */
@Composable
private fun CarNowCard(canCheck: Boolean) {
    val ctx = LocalContext.current
    val car by CarStore.flow.collectAsState()
    val scope = rememberCoroutineScope()
    var checking by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf<String?>(null) }

    SectionCard {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Label(stringResource(R.string.car_now))
                Row(verticalAlignment = Alignment.Bottom) {
                    Text(if (car.battery >= 0) "${car.battery} %" else "– %", color = C.Text, fontSize = 30.sp, fontWeight = FontWeight.Medium)
                    if (car.range >= 0) Text("  ${car.range} km", color = C.Muted, fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
                }
                Hint(
                    if (car.at > 0) stringResource(R.string.checked_at, fmtTime(car.at)) else stringResource(R.string.not_checked)
                )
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
        error?.let { Hint(it, Modifier.padding(top = 6.dp), C.Red) }
    }
}

@Composable
private fun ForecastCard(start: Long, end: Long, mins: Int) {
    val s by SettingsStore.flow.collectAsState()
    val car by CarStore.flow.collectAsState()
    val w by Weather.flow.collectAsState()
    StatsStore.flow.collectAsState()   // recompose when the model changes
    val model = StatsStore.model
    val hasWeather = s.weatherEnabled && w.valid && w.average(start, end) != null
    val outside = Weather.outsideFor(start, end)
    val forecast = model.forecast(mins / 60.0, s.targetTemp, outside)

    SectionCard {
        Label(stringResource(R.string.battery_forecast))
        Row(verticalAlignment = Alignment.Bottom) {
            Text("≈ ${forecast.roundToInt()} %", color = C.Text, fontSize = 30.sp, fontWeight = FontWeight.Medium)
            if (car.battery >= 0) {
                val left = car.battery - forecast
                Text("  " + stringResource(R.string.at_end, left.roundToInt().coerceAtLeast(0)),
                    color = if (s.batteryGuardEnabled && left < s.batteryLimit) C.Red else C.Muted,
                    fontSize = 16.sp, modifier = Modifier.padding(bottom = 4.dp))
            }
        }
        Hint(
            if (model.sessions == 0) stringResource(R.string.estimate_default)
            else stringResource(R.string.estimate_fitted, model.sessions)
        )
        // Warn up front if the battery guard will stop the climate before the end time.
        if (car.battery >= 0 && s.batteryGuardEnabled && car.battery - forecast < s.batteryLimit) {
            val perHour = model.perHour(s.targetTemp, outside)
            val stopAt = start + ((car.battery - s.batteryLimit).coerceAtLeast(0) / perHour * 3_600_000).toLong()
            Hint(stringResource(R.string.guard_will_stop, fmtTime(stopAt), s.batteryLimit), Modifier.padding(top = 6.dp), C.Red)
        }
        Divider()
        if (hasWeather) {
            val night = w.min(start, end)
            Text(
                stringResource(R.string.weather_line, w.current?.roundToInt()?.toString() ?: "–",
                    outside.roundToInt(), night?.roundToInt()?.toString() ?: "–", w.place),
                color = C.Text, fontSize = 14.sp,
            )
            Hint(stringResource(R.string.weather_attribution), Modifier.padding(top = 2.dp))
        } else {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Label(stringResource(R.string.outside_approx))
                    Hint(
                        when {
                            car.outside != null -> stringResource(R.string.outside_from_vw)
                            !s.weatherEnabled -> stringResource(R.string.weather_off)
                            else -> stringResource(R.string.weather_missing)
                        }
                    )
                }
                val vw = car.outside
                if (vw != null) {
                    Text("${vw.roundToInt()}°", color = C.Text, fontSize = 20.sp)
                } else {
                    Stepper(s.outsideTemp.roundToInt().toString() + "°",
                        onMinus = { SettingsStore.update { it.copy(outsideTemp = it.outsideTemp - 1) } },
                        onPlus = { SettingsStore.update { it.copy(outsideTemp = it.outsideTemp + 1) } })
                }
            }
        }
    }
}
