package dk.nyboledigital.buzzklima.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DatePicker
import androidx.compose.material3.DatePickerDefaults
import androidx.compose.material3.DatePickerDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.SelectableDates
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TimePickerDefaults
import androidx.compose.material3.rememberDatePickerState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.ui.theme.C
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/** "i dag 00:30", "i morgen 07:00", "fre. 28/11 07:00" */
@Composable
fun whenText(t: Long): String {
    val z = ZoneId.systemDefault()
    val dt = Instant.ofEpochMilli(t).atZone(z)
    val time = String.format(Locale.ROOT, "%02d:%02d", dt.hour, dt.minute)
    val today = LocalDate.now(z)
    return when (dt.toLocalDate()) {
        today -> stringResource(R.string.today_at, time)
        today.plusDays(1) -> stringResource(R.string.tomorrow_at, time)
        else -> dt.format(DateTimeFormatter.ofPattern("EEE d/M", Locale.getDefault())) + " " + time
    }
}

/**
 * Shows a date + time and opens a date picker, then a time picker (exact minute, 24 h).
 * [onPicked] gets the day (LocalDate.toEpochDay) plus hour and minute.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DateTimeField(value: Long, onPicked: (epochDay: Long, hour: Int, minute: Int) -> Unit) {
    var step by remember { mutableStateOf(0) }          // 0 = closed, 1 = date, 2 = time
    var pickedDay by remember { mutableStateOf(0L) }
    val z = ZoneId.systemDefault()
    val current = Instant.ofEpochMilli(value).atZone(z)

    Row(
        Modifier
            .clip(RoundedCornerShape(14.dp))
            .background(C.Inner)
            .border(1.dp, C.Line, RoundedCornerShape(14.dp))
            .clickable { step = 1 }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(whenText(value), color = C.Text, fontSize = 18.sp, fontWeight = FontWeight.Medium)
        Text("  ✎", color = C.Accent, fontSize = 16.sp)
    }

    if (step == 1) {
        val today = LocalDate.now(z)
        val state = rememberDatePickerState(
            initialSelectedDateMillis = current.toLocalDate().atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(),
            selectableDates = object : SelectableDates {
                // Today and up to two weeks ahead.
                override fun isSelectableDate(utcTimeMillis: Long): Boolean {
                    val d = Instant.ofEpochMilli(utcTimeMillis).atZone(ZoneOffset.UTC).toLocalDate()
                    return !d.isBefore(today) && !d.isAfter(today.plusDays(14))
                }
                override fun isSelectableYear(year: Int) = year in today.year..today.year + 1
            },
        )
        DatePickerDialog(
            onDismissRequest = { step = 0 },
            confirmButton = {
                TextButton({
                    val ms = state.selectedDateMillis
                    if (ms != null) {
                        pickedDay = Instant.ofEpochMilli(ms).atZone(ZoneOffset.UTC).toLocalDate().toEpochDay()
                        step = 2
                    }
                }) { Text(stringResource(R.string.next), color = C.Accent) }
            },
            dismissButton = { TextButton({ step = 0 }) { Text(stringResource(R.string.cancel)) } },
            colors = DatePickerDefaults.colors(containerColor = C.Card),
        ) {
            DatePicker(
                state = state, showModeToggle = false,
                colors = DatePickerDefaults.colors(
                    containerColor = C.Card,
                    selectedDayContainerColor = C.Accent, selectedDayContentColor = C.Bg,
                    todayDateBorderColor = C.Accent, todayContentColor = C.Accent,
                ),
            )
        }
    }

    if (step == 2) {
        val ts = rememberTimePickerState(initialHour = current.hour, initialMinute = current.minute, is24Hour = true)
        Dialog(onDismissRequest = { step = 0 }) {
            Surface(shape = RoundedCornerShape(24.dp), color = C.Card) {
                Column(Modifier.padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    Text(stringResource(R.string.pick_time), color = C.Muted, fontSize = 14.sp,
                        modifier = Modifier.fillMaxWidth().padding(bottom = 16.dp))
                    TimePicker(
                        state = ts,
                        colors = TimePickerDefaults.colors(
                            clockDialColor = C.Inner,
                            selectorColor = C.Accent,
                            timeSelectorSelectedContainerColor = C.Accent.copy(alpha = 0.25f),
                            timeSelectorSelectedContentColor = C.Accent,
                            timeSelectorUnselectedContainerColor = C.Inner,
                            timeSelectorUnselectedContentColor = C.Text,
                        ),
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        TextButton({ step = 0 }) { Text(stringResource(R.string.cancel)) }
                        TextButton({
                            onPicked(pickedDay, ts.hour, ts.minute)
                            step = 0
                        }) { Text(stringResource(R.string.ok), color = C.Accent) }
                    }
                }
            }
        }
    }
}
