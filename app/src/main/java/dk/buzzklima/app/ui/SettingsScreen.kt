package dk.buzzklima.app.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.RunLog
import kotlinx.coroutines.launch
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.Settings
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.theme.C

@Composable
fun SettingsScreen(tick: Int) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val s by SettingsStore.flow.collectAsState()
    val st by SessionStore.flow.collectAsState()
    var animalDialog by remember { mutableStateOf(false) }
    var showLog by remember { mutableStateOf(false) }
    var showAdvanced by remember { mutableStateOf(false) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp)) {

        if (dk.buzzklima.app.BuildConfig.CLIMATE) {
        SectionHeader(stringResource(R.string.sec_running))
        SectionCard {
            SwitchRow(stringResource(R.string.night_temp), stringResource(R.string.night_temp_sub), s.nightTempEnabled) { v ->
                SettingsStore.update { it.copy(nightTempEnabled = v) }
            }
            if (s.nightTempEnabled) {
                Label(stringResource(R.string.lower_by))
                Spacer(Modifier.height(6.dp))
                Segmented(listOf("−1°", "−2°", "−3°"), s.nightDrop - 1) { i -> SettingsStore.update { it.copy(nightDrop = i + 1) } }
            }
            Divider()

            SwitchRow(stringResource(R.string.battery_guard), stringResource(R.string.battery_guard_sub), s.batteryGuardEnabled) { v ->
                SettingsStore.update { it.copy(batteryGuardEnabled = v) }
            }
            if (s.batteryGuardEnabled) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Spacer(Modifier.weight(1f))
                    Stepper("${s.batteryLimit} %",
                        onMinus = { SettingsStore.update { it.copy(batteryLimit = it.batteryLimit - 5) } },
                        onPlus = { SettingsStore.update { it.copy(batteryLimit = it.batteryLimit + 5) } },
                        minusEnabled = s.batteryLimit > Settings.MIN_BATTERY_LIMIT)
                    Spacer(Modifier.weight(1f))
                }
                if (st.lastBattery > 0 && st.lastRange > 0) {
                    val km = st.lastRange * s.batteryLimit / st.lastBattery
                    Hint(stringResource(R.string.km_left, km), Modifier.padding(top = 6.dp).align(Alignment.CenterHorizontally))
                }
                Hint(stringResource(R.string.vw_20_note), Modifier.padding(top = 6.dp))
            }
            Divider()

            SwitchRow(stringResource(R.string.animal_mode), stringResource(R.string.animal_mode_sub), s.animalMode) { v ->
                if (v && !s.animalModeAccepted) animalDialog = true
                else SettingsStore.update { it.copy(animalMode = v) }
            }
            Divider()

            SwitchRow(stringResource(R.string.wake_alarm), stringResource(R.string.wake_alarm_sub, s.wakeAlarmDelayMin),
                s.wakeAlarm, enabled = !s.animalMode) { v -> SettingsStore.update { it.copy(wakeAlarm = v) } }
            if (s.wakeAlarm) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Label(stringResource(R.string.alarm_after))
                    Spacer(Modifier.weight(1f))
                    Stepper("${s.wakeAlarmDelayMin} min",
                        onMinus = { SettingsStore.update { it.copy(wakeAlarmDelayMin = it.wakeAlarmDelayMin - 1) } },
                        onPlus = { SettingsStore.update { it.copy(wakeAlarmDelayMin = it.wakeAlarmDelayMin + 1) } })
                }
            }
            Divider()

            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.interval), color = C.Text, fontSize = 16.sp)
                    Hint(stringResource(R.string.interval_sub))
                }
                Stepper("${s.intervalMin} min",
                    onMinus = { SettingsStore.update { it.copy(intervalMin = it.intervalMin - 1) } },
                    onPlus = { SettingsStore.update { it.copy(intervalMin = it.intervalMin + 1) } },
                    plusEnabled = s.intervalMin < Settings.MAX_INTERVAL)
            }
        }

        SectionHeader(stringResource(R.string.sec_night_screen))
        SectionCard {
            Text(stringResource(R.string.brightness), color = C.Text, fontSize = 16.sp)
            Hint(stringResource(R.string.brightness_sub), Modifier.padding(bottom = 8.dp))
            val levels = listOf(1, 5, 10)
            Segmented(levels.map { "$it %" }, levels.indexOf(s.nightBrightness).coerceAtLeast(0)) { i ->
                SettingsStore.update { it.copy(nightBrightness = levels[i]) }
            }
            Divider()
            SwitchRow(stringResource(R.string.auto_dim), stringResource(R.string.auto_dim_sub), s.autoDimAtNight) { v ->
                SettingsStore.update { it.copy(autoDimAtNight = v) }
            }
        }

        SectionHeader(stringResource(R.string.sec_car))
        SectionCard {
            OutlinedTextField(
                value = s.carName, onValueChange = { v -> SettingsStore.update { it.copy(carName = v.take(24)) } },
                label = { Text(stringResource(R.string.car_name)) }, singleLine = true,
                modifier = Modifier.fillMaxWidth(), colors = fieldColors(),
            )
            Spacer(Modifier.height(8.dp))
            SwitchRow(stringResource(R.string.sync_temp), stringResource(R.string.sync_temp_sub), s.syncTemperature) { v ->
                SettingsStore.update { it.copy(syncTemperature = v) }
            }
        }

        }

        SectionHeader(stringResource(R.string.sec_van))
        SectionCard {
            Label(stringResource(R.string.van_length))
            Spacer(Modifier.height(6.dp))
            Segmented(listOf(stringResource(R.string.van_normal), stringResource(R.string.van_long)), if (s.longVan) 1 else 0) { i ->
                SettingsStore.update { it.copy(longVan = i == 1) }
            }
            Hint(stringResource(R.string.van_length_sub), Modifier.padding(top = 6.dp))
        }

        SectionHeader(stringResource(R.string.sec_weather))
        SectionCard {
            val car by CarStore.flow.collectAsState()
            val w by Weather.flow.collectAsState()
            SwitchRow(stringResource(R.string.weather_toggle), stringResource(R.string.weather_toggle_sub), s.weatherEnabled) { v ->
                SettingsStore.update { it.copy(weatherEnabled = v) }
            }
            if (dk.buzzklima.app.BuildConfig.CLIMATE && s.weatherEnabled) {
                SwitchRow(stringResource(R.string.evening_toggle), stringResource(R.string.evening_toggle_sub), s.eveningCheck) { v ->
                    SettingsStore.update { it.copy(eveningCheck = v) }
                    dk.buzzklima.app.camper.Evening.schedule(ctx)
                }
            }
            if (s.weatherEnabled) {
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(
                    value = s.weatherPlace,
                    onValueChange = { v -> SettingsStore.update { it.copy(weatherPlace = v.take(40)) } },
                    label = { Text(stringResource(R.string.weather_place)) },
                    placeholder = { Text(car.place.ifBlank { stringResource(R.string.weather_place_auto) }) },
                    singleLine = true, modifier = Modifier.fillMaxWidth(), colors = fieldColors(),
                )
                Hint(
                    if (w.valid) stringResource(R.string.weather_status, w.place, fmtTime(w.fetchedAt))
                    else stringResource(R.string.weather_place_hint),
                    Modifier.padding(top = 6.dp),
                )
                Hint(stringResource(R.string.weather_attribution), Modifier.padding(top = 2.dp))
            }
        }

        if (dk.buzzklima.app.BuildConfig.CLIMATE) {
        SectionHeader(stringResource(R.string.sec_setup))
        SetupChecklist(tick)
        Spacer(Modifier.height(12.dp))
        TestPanel()

        SectionHeader(stringResource(R.string.sec_advanced))
        SectionCard {
            Hint(stringResource(R.string.advanced_sub))
            Spacer(Modifier.height(8.dp))
            Row {
                OutlineButton(stringResource(R.string.button_texts), Modifier.weight(1f)) { showAdvanced = !showAdvanced }
                Spacer(Modifier.padding(4.dp))
                OutlineButton(stringResource(R.string.show_log), Modifier.weight(1f)) { showLog = true }
            }
            if (showAdvanced) {
                Spacer(Modifier.height(8.dp))
                LabelsField(stringResource(R.string.labels_entry), s.labelsEntry) { v -> SettingsStore.update { it.copy(labelsEntry = v) } }
                LabelsField(stringResource(R.string.labels_start), s.labelsStart) { v -> SettingsStore.update { it.copy(labelsStart = v) } }
                LabelsField(stringResource(R.string.labels_stop), s.labelsStop) { v -> SettingsStore.update { it.copy(labelsStop = v) } }
                LabelsField(stringResource(R.string.labels_never), s.labelsNever) { v -> SettingsStore.update { it.copy(labelsNever = v) } }
                TextButton({
                    SettingsStore.update {
                        it.copy(labelsEntry = Settings.DEFAULT_ENTRY, labelsStart = Settings.DEFAULT_START,
                            labelsStop = Settings.DEFAULT_STOP, labelsNever = Settings.DEFAULT_NEVER)
                    }
                }) { Text(stringResource(R.string.reset_defaults), color = C.Accent) }
            }
        }

        }

        SectionHeader(stringResource(R.string.sec_backup))
        BackupPanel()

        SectionHeader(stringResource(R.string.sec_widgets))
        SectionCard {
            var manual by remember { mutableStateOf(false) }
            Hint(stringResource(R.string.widgets_sub))
            val list = listOfNotNull(
                (R.string.w_camper_name to dk.buzzklima.app.surfaces.BuzzWidget::class.java as Class<*>).takeIf { dk.buzzklima.app.BuildConfig.CLIMATE },
            ) + dk.buzzklima.app.surfaces.Widgets.all.map { it.first to it.second.javaClass as Class<*> }
            list.forEach { (name, type) ->
                PanelRow(stringResource(name)) {
                    OutlineButton(stringResource(R.string.w_add)) { manual = !dk.buzzklima.app.surfaces.Widgets.pin(ctx, type) }
                }
            }
            if (manual) Hint(stringResource(R.string.w_manual), Modifier.padding(top = 8.dp), dk.buzzklima.app.ui.theme.C.Accent)
        }

        if (!dk.buzzklima.app.BuildConfig.CLIMATE) {
            SectionHeader(stringResource(R.string.sec_portal))
            PortalSettings()
        }

        SectionHeader(stringResource(R.string.sec_about))
        SectionCard {
            val scope = androidx.compose.runtime.rememberCoroutineScope()
            val upd by dk.buzzklima.app.data.Updates.flow.collectAsState()
            var checked by remember { mutableStateOf<Boolean?>(null) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(stringResource(R.string.version_n, dk.buzzklima.app.data.Updates.installedName(ctx)))
                    Hint(when {
                        upd != null -> stringResource(R.string.update_title, upd!!.name)
                        checked == true -> stringResource(R.string.update_none)
                        checked == false -> stringResource(R.string.update_failed)
                        else -> stringResource(R.string.update_sub)
                    })
                }
                OutlineButton(stringResource(R.string.update_check)) {
                    scope.launch { checked = dk.buzzklima.app.data.Updates.check(ctx, force = true) }
                }
            }
            Divider()
            Hint(stringResource(if (dk.buzzklima.app.BuildConfig.CLIMATE) R.string.about_text else R.string.about_text_lite))
        }
        Spacer(Modifier.height(24.dp))
    }

    if (animalDialog) {
        AlertDialog(
            onDismissRequest = { animalDialog = false },
            title = { Text(stringResource(R.string.animal_mode)) },
            text = { Text(stringResource(R.string.animal_accept_text)) },
            confirmButton = {
                TextButton({
                    animalDialog = false
                    SettingsStore.update { it.copy(animalMode = true, animalModeAccepted = true) }
                }) { Text(stringResource(R.string.i_understand), color = C.Accent) }
            },
            dismissButton = { TextButton({ animalDialog = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }

    if (showLog) {
        val lines by RunLog.lines.collectAsState()
        AlertDialog(
            onDismissRequest = { showLog = false },
            title = { Text(stringResource(R.string.show_log)) },
            text = {
                Column(Modifier.heightIn(max = 460.dp).verticalScroll(rememberScrollState())) {
                    Text(
                        if (lines.isEmpty()) "–" else lines.reversed().joinToString("\n"),
                        fontFamily = FontFamily.Monospace, fontSize = 11.sp, color = C.Text,
                    )
                }
            },
            confirmButton = {
                Row {
                    TextButton({ RunLog.clear() }) { Text(stringResource(R.string.clear), color = C.Muted) }
                    TextButton({ shareLog(ctx) }) { Text(stringResource(R.string.share_log), color = C.Accent) }
                    TextButton({ showLog = false }) { Text(stringResource(R.string.close)) }
                }
            },
            containerColor = C.Card,
        )
    }
}

@Composable
private fun LabelsField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        modifier = Modifier.fillMaxWidth().padding(vertical = 4.dp), colors = fieldColors(),
        textStyle = androidx.compose.ui.text.TextStyle(fontSize = 13.sp, color = C.Text),
    )
}

@Composable
fun fieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = C.Accent, unfocusedBorderColor = C.Line,
    focusedLabelColor = C.Accent, unfocusedLabelColor = C.Muted,
    focusedTextColor = C.Text, unfocusedTextColor = C.Text, cursorColor = C.Accent,
)


/** Share the log + phone/app details (e.g. via Messenger or e-mail) so testers can report problems. */
fun shareLog(ctx: android.content.Context) {
    val pm = ctx.packageManager
    fun ver(pkg: String) = try {
        val i = pm.getPackageInfo(pkg, 0); "${i.versionName} (${i.longVersionCode})"
    } catch (e: Exception) { "?" }
    val s = SettingsStore.value
    val header = buildString {
        appendLine("Buzz Klima ${ver(ctx.packageName)}")
        appendLine("Phone: ${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}, Android ${android.os.Build.VERSION.RELEASE} (SDK ${android.os.Build.VERSION.SDK_INT})")
        appendLine("VW app: ${s.vwPackage} ${ver(s.vwPackage)}")
        appendLine("Language: ${java.util.Locale.getDefault()}")
        appendLine()
    }
    val text = header + RunLog.lines.value.joinToString("\n")
    val send = android.content.Intent(android.content.Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(android.content.Intent.EXTRA_SUBJECT, "Buzz Klima log")
        putExtra(android.content.Intent.EXTRA_TEXT, text)
    }
    ctx.startActivity(android.content.Intent.createChooser(send, ctx.getString(R.string.share_log)))
}
