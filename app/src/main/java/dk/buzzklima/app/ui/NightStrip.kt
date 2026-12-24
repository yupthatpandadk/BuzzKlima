package dk.buzzklima.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dk.buzzklima.app.R
import dk.buzzklima.app.camper.Schedule
import dk.buzzklima.app.data.Settings
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlin.math.roundToInt

/** The stretch of the night where the cooler night temperature applies, or null. */
fun nightBand(s: Settings, start: Long, end: Long): Pair<Long, Long>? {
    if (!s.nightTempEnabled) return null
    val from = if (Schedule.targetAt(s, start, end) < s.targetTemp) start else Schedule.nextTime(1, 0, start)
    val to = end - 60 * 60_000L
    return if (from < to) from to to else null
}

/**
 * The whole night at a glance: start → end, a mark for every climate restart, the cooler
 * night-temperature stretch, and the battery falling from now to the expected end value
 * against the battery-guard limit. While running, the elapsed part fills in amber.
 */
@Composable
fun NightStrip(
    start: Long,
    end: Long,
    intervalMin: Int,
    night: Pair<Long, Long>?,
    nightDrop: Int,
    batteryStart: Int?,
    batteryEnd: Double?,
    guardLimit: Int?,
    now: Long?,
    modifier: Modifier = Modifier,
    dim: Float = 1f,
) {
    val span = (end - start).coerceAtLeast(1L).toFloat()
    fun frac(t: Long) = ((t - start) / span).coerceIn(0f, 1f)
    // intervalMin 0 = this app doesn't restart anything (Lite)
    val restarts = if (intervalMin <= 0) emptyList() else generateSequence(start) { it + intervalMin * 60_000L }.takeWhile { it < end - 2 * 60_000L }.toList()
    val accent = C.Accent.copy(alpha = dim)
    val muted = C.Muted.copy(alpha = dim)

    Column(modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth()) {
            Text2(fmtTime(start), T.numberSmall.copy(color = C.Text.copy(alpha = dim)))
            Spacer(Modifier.weight(1f))
            Text2(fmtTime(end), T.numberSmall.copy(color = C.Text.copy(alpha = dim)))
        }
        Spacer(Modifier.height(6.dp))

        // Time track
        Canvas(Modifier.fillMaxWidth().height(26.dp)) {
            val w = size.width; val cy = size.height / 2
            val track = 6.dp.toPx()
            night?.let { (a, b) ->
                val x0 = frac(a) * w; val x1 = frac(b) * w
                drawRoundRect(C.Accent.copy(alpha = 0.13f * dim), Offset(x0, cy - 11.dp.toPx()), Size(x1 - x0, 22.dp.toPx()),
                    CornerRadius(11.dp.toPx()))
            }
            drawLine(C.Inner, Offset(0f, cy), Offset(w, cy), track, StrokeCap.Round)
            if (now != null) drawLine(accent, Offset(0f, cy), Offset(frac(now) * w, cy), track, StrokeCap.Round)
            restarts.forEach { t ->
                val done = now != null && t <= now
                drawCircle(if (done) C.Bg else muted, 3.dp.toPx(), Offset(frac(t) * w, cy))
            }
            if (now != null) {
                val p = Offset(frac(now) * w, cy)
                drawCircle(C.Bg, 9.dp.toPx(), p)
                drawCircle(accent, 9.dp.toPx(), p, style = Stroke(2.5.dp.toPx()))
                drawCircle(C.Text.copy(alpha = dim), 4.dp.toPx(), p)
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(Modifier.fillMaxWidth()) {
            if (intervalMin > 0) Hint(stringResource(R.string.strip_restarts, restarts.size, intervalMin))
            Spacer(Modifier.weight(1f))
            if (night != null) Hint(stringResource(R.string.strip_night, nightDrop, fmtTime(night.first)), color = C.Accent.copy(alpha = 0.8f * dim))
        }

        // Battery line
        if (batteryStart != null && batteryEnd != null) {
            val endVal = batteryEnd.coerceAtLeast(0.0)
            val ok = guardLimit == null || endVal >= guardLimit
            val line = (if (ok) C.Green else C.Red).copy(alpha = dim)
            Spacer(Modifier.height(16.dp))
            Canvas(Modifier.fillMaxWidth().height(46.dp)) {
                val w = size.width; val h = size.height
                fun y(p: Double) = (h * (1 - (p / 100.0))).toFloat().coerceIn(0f, h)
                val y0 = y(batteryStart.toDouble()); val y1 = y(endVal)
                val area = Path().apply { moveTo(0f, y0); lineTo(w, y1); lineTo(w, h); lineTo(0f, h); close() }
                drawPath(area, line.copy(alpha = 0.10f * dim))
                guardLimit?.let { g ->
                    drawLine(C.Red.copy(alpha = 0.55f * dim), Offset(0f, y(g.toDouble())), Offset(w, y(g.toDouble())), 1.5.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 10f)))
                }
                drawLine(line, Offset(0f, y0), Offset(w, y1), 2.5.dp.toPx(), StrokeCap.Round)
                drawCircle(line, 4.dp.toPx(), Offset(0f, y0))
                if (now != null) {
                    val f = frac(now)
                    drawCircle(C.Text.copy(alpha = dim), 4.dp.toPx(), Offset(f * w, y0 + (y1 - y0) * f))
                }
            }
            Spacer(Modifier.height(4.dp))
            Row(Modifier.fillMaxWidth()) {
                Text2("$batteryStart %", T.numberSmall.copy(color = C.Text.copy(alpha = dim)))
                guardLimit?.let { Hint("  " + stringResource(R.string.strip_guard, it), color = C.Red.copy(alpha = 0.8f * dim)) }
                Spacer(Modifier.weight(1f))
                Text2("≈ ${endVal.roundToInt()} %", T.numberSmall.copy(color = line))
            }
        }
    }
}

@Composable
private fun Text2(text: String, style: androidx.compose.ui.text.TextStyle) =
    androidx.compose.material3.Text(text, style = style)
