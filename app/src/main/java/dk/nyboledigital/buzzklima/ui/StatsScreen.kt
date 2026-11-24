package dk.nyboledigital.buzzklima.ui

import androidx.compose.foundation.Canvas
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
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.data.StatsStore
import dk.nyboledigital.buzzklima.ui.theme.C
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun StatsScreen() {
    val records by StatsStore.flow.collectAsState()
    val s by SettingsStore.flow.collectAsState()
    val model = StatsStore.model
    var confirmClear by remember { mutableStateOf(false) }
    val dayFmt = remember { SimpleDateFormat("EEE d/M · HH:mm", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(stringResource(R.string.tab_stats), color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.SemiBold)

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Tile(Modifier.weight(1f), records.size.toString(), stringResource(R.string.stat_sessions))
            Tile(Modifier.weight(1f), model.perHour(s.targetTemp, s.outsideTemp).one(), stringResource(R.string.stat_per_hour))
            Tile(Modifier.weight(1f), "±" + model.plusMinus.roundToInt(), stringResource(R.string.stat_pm))
        }

        SectionCard {
            Label(stringResource(R.string.chart_title))
            Spacer(Modifier.height(10.dp))
            val usable = records.filter { it.usable }
            Canvas(Modifier.fillMaxWidth().height(180.dp)) {
                val maxX = 25f; val maxY = 4f
                fun px(x: Double) = (x.toFloat() / maxX).coerceIn(0f, 1f) * size.width
                fun py(y: Double) = size.height - (y.toFloat() / maxY).coerceIn(0f, 1f) * size.height
                for (g in 0..4) {
                    val y = size.height * g / 4f
                    drawLine(C.Line, Offset(0f, y), Offset(size.width, y), 1f,
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
                }
                drawLine(C.Muted, Offset(px(0.0), py(model.a)), Offset(px(25.0), py(model.a + model.b * 25)), 3f)
                usable.forEach { r -> drawCircle(C.Accent, 7f, Offset(px(r.tempDiff), py(r.perHour))) }
            }
            Row(Modifier.fillMaxWidth().padding(top = 4.dp)) {
                Hint("0°"); Spacer(Modifier.weight(1f)); Hint("10°"); Spacer(Modifier.weight(1f)); Hint("25°")
            }
            Hint(stringResource(R.string.chart_axes), Modifier.padding(top = 2.dp))
            Spacer(Modifier.height(6.dp))
            Hint(stringResource(R.string.model_text, model.a.twoDec(), model.b.twoDec(), model.sessions))
        }

        if (records.isEmpty()) {
            SectionCard { Hint(stringResource(R.string.no_sessions)) }
        } else {
            records.forEach { r ->
                SectionCard {
                    Row {
                        Column(Modifier.weight(1f)) {
                            Text("${dayFmt.format(Date(r.start))}–${timeFmt.format(Date(r.end))}", color = C.Text, fontWeight = FontWeight.Medium)
                            Hint(stringResource(R.string.session_line, r.outsideTemp.roundToInt(), r.insideTemp.one(), r.hours.one(), r.restarts, r.failures))
                            if (r.charged) Hint(stringResource(R.string.session_charged), color = C.Accent)
                        }
                        Column(horizontalAlignment = androidx.compose.ui.Alignment.End) {
                            Text(if (r.usable) "${r.used} %" else "–", color = C.Text, fontSize = 18.sp)
                            Hint(stringResource(R.string.forecast_pct, model.forecast(r.hours, r.insideTemp, r.outsideTemp).roundToInt()))
                        }
                    }
                }
            }
            TextButton({ confirmClear = true }) { Text(stringResource(R.string.clear_stats), color = C.Muted) }
        }
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.clear_stats)) },
            text = { Text(stringResource(R.string.clear_stats_text)) },
            confirmButton = { TextButton({ confirmClear = false; StatsStore.clear() }) { Text(stringResource(R.string.clear), color = C.Red) } },
            dismissButton = { TextButton({ confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = C.Card,
        )
    }
}

private fun Double.twoDec() = String.format(Locale.getDefault(), "%.2f", this)

@Composable
private fun Tile(modifier: Modifier, value: String, label: String) {
    SectionCard(modifier) {
        Text(value, color = C.Text, fontSize = 22.sp, fontWeight = FontWeight.Medium)
        Hint(label)
    }
}
