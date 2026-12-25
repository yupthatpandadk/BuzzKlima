package dk.buzzklima.app.ui

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.Sky
import dk.buzzklima.app.data.Spot
import dk.buzzklima.app.data.SpotStore
import dk.buzzklima.app.data.Tilt
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.data.WeatherData
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlinx.coroutines.launch
import java.text.DateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt

private const val HOUR = 3_600_000L

/** Parking for the night: level the van, tonight's weather, daylight, and saved spots. */
@Composable
fun SpotScreen() {
    val ctx = LocalContext.current
    val reading by rememberTilt(ctx)
    SpotContent(reading, remember { hasSensor(ctx) }, System.currentTimeMillis())
}

/** The screen itself, given a tilt reading (x, y, z) or null while the sensor wakes up. */
@Composable
fun SpotContent(reading: Triple<Double, Double, Double>?, sensor: Boolean, now: Long) {
    val s by SettingsStore.flow.collectAsState()
    val car by CarStore.flow.collectAsState()
    val w by Weather.flow.collectAsState()
    LaunchedEffect(s.weatherEnabled, s.weatherPlace, car.place) { Weather.refresh() }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        val tilt = reading?.let { Tilt.from(it.first, it.second, it.third, s.levelX, s.levelY, Tilt.wheelbase(s.longVan)) }
        LevelTop(tilt, sensor)
        Stage {
            LevelVan(tilt)
            Spacer(Modifier.height(14.dp))
            val zeroed = s.levelX != 0.0 || s.levelY != 0.0
            OutlineButton(stringResource(if (zeroed) R.string.level_clear else R.string.level_set), Modifier.fillMaxWidth()) {
                if (zeroed) SettingsStore.update { it.copy(levelX = 0.0, levelY = 0.0) }
                else reading?.let { (x, y, z) ->
                    val n = kotlin.math.sqrt(x * x + y * y + z * z)
                    if (n > 0) SettingsStore.update { it.copy(levelX = x / n, levelY = y / n) }
                }
            }
            Hint(stringResource(R.string.level_how), Modifier.padding(top = 10.dp))
        }
        Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(0.dp))
            if (s.weatherEnabled && w.valid) WeatherPanel(w, now)
            else SectionCard {
                Text(stringResource(R.string.spot_weather), style = T.heading)
                Hint(stringResource(if (s.weatherEnabled) R.string.weather_missing else R.string.weather_off), Modifier.padding(top = 4.dp))
            }
            val lat = w.lat; val lon = w.lon
            if (lat != null && lon != null) SunPanel(lat, lon, w.place, now)
            PlacesPanel()
            SpotsPanel()
            TripsPanel(now)
            Spacer(Modifier.height(16.dp))
        }
    }
}

private fun hasSensor(ctx: Context) = ctx.getSystemService(SensorManager::class.java).getDefaultSensor(Sensor.TYPE_ACCELEROMETER) != null

@Composable
private fun rememberTilt(ctx: Context) = remember { mutableStateOf<Triple<Double, Double, Double>?>(null) }.also { state ->
    val owner = androidx.lifecycle.compose.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val sm = ctx.getSystemService(SensorManager::class.java)
        val sensor = sm.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)
        val l = object : SensorEventListener {
            val g = DoubleArray(3); var first = true; var last = 0L
            override fun onSensorChanged(e: SensorEvent) {
                val k = if (first) 1.0 else 0.12
                for (i in 0..2) g[i] += k * (e.values[i] - g[i])
                first = false
                if (e.timestamp - last > 120_000_000L) { last = e.timestamp; state.value = Triple(g[0], g[1], g[2]) }
            }
            override fun onAccuracyChanged(s: Sensor?, a: Int) {}
        }
        // The sensor only runs while this screen is actually visible.
        val obs = androidx.lifecycle.LifecycleEventObserver { _, ev ->
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_RESUME) sensor?.let { sm.registerListener(l, it, SensorManager.SENSOR_DELAY_UI) }
            if (ev == androidx.lifecycle.Lifecycle.Event.ON_PAUSE) sm.unregisterListener(l)
        }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs); sm.unregisterListener(l) }
    }
}

@Composable
private fun LevelTop(t: Tilt?, sensor: Boolean) {
    val wheel = stringArrayResource(R.array.wheels)
    when {
        !sensor -> Roof("–°", "", emptyList(), stringResource(R.string.level_no_sensor), stringResource(R.string.level_no_sensor_sub))
        t == null -> Roof("–°", "", emptyList(), stringResource(R.string.level_reading), stringResource(R.string.level_reading_sub))
        else -> {
            val side = if (abs(t.side) < .3) stringResource(R.string.level_side_ok)
            else stringResource(if (t.side > 0) R.string.level_left else R.string.level_right, abs(t.side).one())
            val nose = if (abs(t.pitch) < .3) stringResource(R.string.level_long_ok)
            else stringResource(if (t.pitch > 0) R.string.level_back else R.string.level_front, abs(t.pitch).one())
            Roof(
                t.total.one() + "°", "", listOf(stringResource(if (t.level) R.string.level_word else R.string.level_sloping), side, nose),
                if (t.level) stringResource(R.string.level_ok) else stringResource(R.string.level_raise, wheel[t.most], t.lift[t.most]),
                stringResource(if (t.level) R.string.level_ok_sub else R.string.level_raise_sub),
            )
        }
    }
}

private fun DrawScope.label(m: TextMeasurer, text: String, style: TextStyle, x: Float, y: Float, align: Float = .5f) {
    val r = m.measure(text, style)
    drawText(r, topLeft = Offset((x - r.size.width * align).coerceIn(0f, maxOf(0f, size.width - r.size.width)), y - r.size.height / 2f))
}

/** The van from above, with how far each wheel has to go up. */
@Composable
private fun LevelVan(t: Tilt?) {
    val m = rememberTextMeasurer()
    val lift = t?.lift ?: listOf(0, 0, 0, 0)
    val ok = t?.level ?: false
    val names = stringArrayResource(R.array.wheels)
    val desc = lift.withIndex().joinToString { (i, v) -> "${names[i]} $v cm" }
    Canvas(Modifier.fillMaxWidth().height(224.dp).semantics { contentDescription = desc }) {
        val u = 1.dp.toPx(); val cx = size.width / 2; val bw = 112 * u; val bh = 214 * u; val top = 4 * u
        val left = cx - bw / 2
        val wheels = listOf(-1 to 30f, 1 to 30f, -1 to 148f, 1 to 148f)
        wheels.forEachIndexed { i, (sideSign, y) ->
            val hot = t != null && !ok && i == t.most
            val x = if (sideSign < 0) left - 8 * u else left + bw - 7 * u
            drawRoundRect(if (hot) C.Accent else C.Muted, Offset(x, top + y * u), Size(15 * u, 40 * u), CornerRadius(5 * u))
        }
        drawRoundRect(C.Roof, Offset(left, top), Size(bw, bh), CornerRadius(26 * u))
        val shield = Path().apply {
            moveTo(left + 10 * u, top + 36 * u); quadraticTo(cx, top + 14 * u, left + bw - 10 * u, top + 36 * u)
            lineTo(left + bw - 16 * u, top + 57 * u); quadraticTo(cx, top + 45 * u, left + 16 * u, top + 57 * u); close()
        }
        drawPath(shield, C.Card)
        drawLine(C.Card, Offset(left + 18 * u, top + bh - 18 * u), Offset(left + bw - 18 * u, top + bh - 18 * u), 5 * u, StrokeCap.Round)
        val c = Offset(cx, top + 124 * u)
        drawCircle(C.OnRoof, 17 * u, c, style = Stroke(2 * u))
        if (t != null) drawCircle(if (ok) C.Green else C.Accent, 13 * u,
            Offset(c.x + (t.side * 9).coerceIn(-36.0, 36.0).toFloat() * u, c.y - (t.pitch * 9).coerceIn(-50.0, 50.0).toFloat() * u))
        if (t != null) wheels.forEachIndexed { i, (sideSign, y) ->
            val x = cx + sideSign * (bw / 2 + 48 * u); val yy = top + (y + 20) * u
            if (ok || lift[i] <= 1) {
                drawLine(C.Green, Offset(x - 8 * u, yy), Offset(x - 2 * u, yy + 6 * u), 3 * u, StrokeCap.Round)
                drawLine(C.Green, Offset(x - 2 * u, yy + 6 * u), Offset(x + 9 * u, yy - 7 * u), 3 * u, StrokeCap.Round)
            } else label(m, "${lift[i]} cm", T.numberSmall.copy(fontSize = 21.sp, color = if (i == t.most) C.Accent else C.Text), x, yy)
        }
    }
}

@Composable
private fun WeatherPanel(w: WeatherData, now: Long) {
    val idx = w.times.indices.filter { w.times[it] > now - HOUR }.take(16)
    if (idx.size < 3) return
    val cold = idx.minBy { w.temps[it] }
    val gust = idx.maxOf { w.gusts.getOrElse(it) { 0.0 } }
    val wet = idx.maxOf { w.rain.getOrElse(it) { 0 } }
    val m = rememberTextMeasurer()
    SectionCard {
        Text(stringResource(R.string.spot_coldest, fmtTime(w.times[cold]), w.temps[cold].roundToInt()), style = T.heading)
        Hint(stringResource(when { gust >= 17 -> R.string.wind_strong; wet >= 60 -> R.string.rain_likely; gust >= 11 -> R.string.wind_some; else -> R.string.wind_little }),
            Modifier.padding(top = 2.dp, bottom = 8.dp))
        Canvas(Modifier.fillMaxWidth().height(142.dp).semantics { contentDescription = idx.joinToString { "${fmtTime(w.times[it])} ${w.temps[it].roundToInt()}°" } }) {
            val u = 1.dp.toPx(); val base = size.height - 22 * u
            val hi = idx.maxOf { w.temps[it] }; val span = maxOf(4.0, hi - w.temps[cold])
            fun x(i: Int) = 6 * u + i / (idx.size - 1f) * (size.width - 12 * u)
            fun y(t: Double) = 30 * u + ((hi - t) / span).toFloat() * 52 * u
            idx.forEachIndexed { i, k ->
                val h = w.rain.getOrElse(k) { 0 } / 100f * 34 * u
                if (h > 1) drawRoundRect(C.Line, Offset(x(i) - 6 * u, base - h), Size(12 * u, h), CornerRadius(3 * u))
            }
            drawLine(C.Line, Offset(0f, base), Offset(size.width, base), u)
            val p = Path(); idx.forEachIndexed { i, k -> if (i == 0) p.moveTo(x(i), y(w.temps[k])) else p.lineTo(x(i), y(w.temps[k])) }
            drawPath(p, C.Accent, style = Stroke(3 * u, cap = StrokeCap.Round, join = androidx.compose.ui.graphics.StrokeJoin.Round))
            val ci = idx.indexOf(cold)
            for (i in setOf(0, ci, idx.size - 1)) if (i == ci || abs(i - ci) > 2) {
                val t = w.temps[idx[i]]
                drawCircle(C.Accent, if (i == ci) 5.5f * u else 3.5f * u, Offset(x(i), y(t)))
                label(m, "${t.roundToInt()}°", T.numberSmall, x(i), y(t) - 17 * u)
            }
            idx.forEachIndexed { i, k ->
                val hour = Calendar.getInstance().apply { timeInMillis = w.times[k] }.get(Calendar.HOUR_OF_DAY)
                if (hour % 3 == 0 && i > 0 && i < idx.size - 1) label(m, String.format(Locale.ROOT, "%02d", hour), T.small, x(i), size.height - 8 * u)
            }
        }
        Hint(stringResource(R.string.spot_rain_bars) + " " + stringResource(R.string.weather_attribution), Modifier.padding(top = 6.dp))
    }
}

@Composable
private fun SunPanel(lat: Double, lon: Double, place: String, now: Long) {
    // From noon to noon, so the night is in the middle.
    val t0 = remember(now / HOUR) {
        Calendar.getInstance().apply {
            timeInMillis = now
            if (get(Calendar.HOUR_OF_DAY) < 12) add(Calendar.DAY_OF_YEAR, -1)
            set(Calendar.HOUR_OF_DAY, 12); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
        }.timeInMillis
    }
    val e = remember(lat, lon, t0) {
        listOf(-0.833 to true, -0.833 to false, -6.0 to true, -6.0 to false).map { (d, down) -> Sky.sunAt(lat, lon, t0, d, down) }
    }
    val (set, rise, dark, dawn) = e
    val age = Sky.moonAge(t0 + 12 * HOUR)
    SectionCard {
        Text(
            when {
                dark != null && dawn != null -> stringResource(R.string.sun_dark, fmtTime(dark), fmtTime(dawn))
                set != null && rise != null -> stringResource(R.string.sun_never_dark)
                Sky.sunHeight(lat, lon, t0 + 12 * HOUR) > 0 -> stringResource(R.string.sun_always_up)
                else -> stringResource(R.string.sun_not_up)
            }, style = T.heading,
        )
        val hs = remember(lat, lon, t0) { (0..48).map { Sky.sunHeight(lat, lon, t0 + it * HOUR / 2) } }
        Canvas(Modifier.fillMaxWidth().height(92.dp).padding(top = 8.dp)) {
            val u = 1.dp.toPx(); val mid = size.height * .5f; val mx = maxOf(20.0, hs.maxOf { abs(it) })
            fun y(h: Double) = mid - (h / mx).toFloat() * mid * .9f
            val p = Path(); hs.forEachIndexed { i, h -> val x = i / 48f * size.width; if (i == 0) p.moveTo(x, y(h)) else p.lineTo(x, y(h)) }
            clipRect(0f, mid, size.width, size.height) { drawPath(p, C.Muted.copy(alpha = .6f), style = Stroke(3 * u)) }
            clipRect(0f, 0f, size.width, mid) { drawPath(p, C.Accent, style = Stroke(3 * u)) }
            drawLine(C.Line, Offset(0f, mid), Offset(size.width, mid), 2 * u)
            listOfNotNull(set, rise).forEach { drawCircle(C.Accent, 5 * u, Offset((it - t0) / (24f * HOUR) * size.width, mid)) }
            if (now in t0..(t0 + 24 * HOUR)) drawCircle(C.Text, 7 * u, Offset((now - t0) / (24f * HOUR) * size.width, y(Sky.sunHeight(lat, lon, now))))
        }
        if (set != null && rise != null) Row(Modifier.fillMaxWidth()) {
            Hint(stringResource(R.string.sun_set, fmtTime(set))); Spacer(Modifier.weight(1f)); Hint(stringResource(R.string.sun_rise, fmtTime(rise)))
        }
        Divider()
        Row(verticalAlignment = Alignment.CenterVertically) {
            Moon(age)
            Spacer(Modifier.width(14.dp))
            Column {
                Text(stringArrayResource(R.array.moons)[(age * 8).roundToInt() % 8])
                Hint(stringResource(R.string.moon_lit, Sky.moonLit(age), place))
            }
        }
    }
}

@Composable
private fun Moon(age: Double) = Canvas(Modifier.size(38.dp)) {
    val r = size.minDimension / 2; val c = Offset(size.width / 2, size.height / 2)
    drawCircle(C.Inner, r, c)
    // Half a disc, plus or minus half an ellipse for the edge of the shadow.
    val k = abs(cos(age * 2 * PI)).toFloat() * r
    val right = age < .5; val crescent = cos(age * 2 * PI) > 0
    val disc = Rect(c.x - r, c.y - r, c.x + r, c.y + r); val oval = Rect(c.x - k, c.y - r, c.x + k, c.y + r)
    drawPath(Path().apply {
        arcTo(disc, -90f, if (right) 180f else -180f, true)
        arcTo(oval, 90f, if (right == crescent) -180f else 180f, false)
        close()
    }, C.Roof)
}

/** Opens the map with campsites and the like around the user, or around the car's town. */
@Composable
private fun PlacesPanel() {
    val ctx = LocalContext.current
    val w by Weather.flow.collectAsState()
    var status by remember { mutableStateOf<Int?>(null) }
    fun go(allowed: Boolean) {
        status = R.string.spot_finding
        val done = { l: Location? ->
            val lat = l?.latitude ?: w.lat; val lon = l?.longitude ?: w.lon
            if (lat == null || lon == null) status = R.string.spot_no_position
            else { status = null; ChargerMap.open.value = ChargerMap.Open(emptyList(), lat to lon, places = true) }
        }
        if (allowed) locate(ctx, done) else done(null)
    }
    val perms = arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r -> go(r.values.any { it }) }
    SectionCard {
        Text(stringResource(R.string.places_title), style = T.heading)
        Hint(stringResource(R.string.places_sub), Modifier.padding(top = 2.dp, bottom = 12.dp))
        OutlineButton(stringResource(R.string.places_find), Modifier.fillMaxWidth(), C.Accent) {
            if (perms.any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) go(true) else ask.launch(perms)
        }
        Hint(stringResource(status ?: R.string.chargers_privacy), Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun SpotsPanel() {
    val ctx = LocalContext.current
    val spots by SpotStore.flow.collectAsState()
    var name by remember { mutableStateOf("") }
    var status by remember { mutableStateOf<Int?>(null) }
    var editing by remember { mutableStateOf<Spot?>(null) }

    fun save() {
        val n = name.trim()
        if (n.isEmpty()) return
        status = R.string.spot_finding
        locate(ctx) { l ->
            if (l == null) status = R.string.spot_no_position
            else { SpotStore.update { listOf(Spot(n, l.latitude, l.longitude, System.currentTimeMillis())) + it }; name = ""; status = null }
        }
    }
    val ask = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { r ->
        if (r.values.any { it }) save() else status = R.string.spot_denied
    }
    SectionCard {
        Text(stringResource(R.string.spots_title), style = T.heading)
        if (spots.isEmpty()) Hint(stringResource(R.string.spots_empty), Modifier.padding(top = 2.dp))
        // Best rated first, then newest.
        spots.sortedWith(compareBy({ -it.stars }, { -it.at })).forEach { sp ->
            Row(Modifier.fillMaxWidth().clickable { editing = sp }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                SpotPhoto(sp, Modifier.size(58.dp))
                Column(Modifier.weight(1f)) {
                    Text(sp.name, fontWeight = FontWeight.Medium)
                    if (sp.stars > 0) Text("★".repeat(sp.stars), color = C.Accent, fontSize = 13.sp)
                    Hint(sp.note.ifBlank { DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(sp.at)) })
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it.take(60) }, Modifier.weight(1f), singleLine = true, colors = fieldColors(),
                placeholder = { Text(stringResource(R.string.spot_name), color = C.Muted) })
            Spacer(Modifier.width(10.dp))
            OutlineButton(stringResource(R.string.preset_save), color = C.Accent) {
                val ok = listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION)
                    .any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }
                if (name.isBlank()) return@OutlineButton
                if (ok) save() else ask.launch(arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION))
            }
        }
        Hint(stringResource(status ?: R.string.spot_private), Modifier.padding(top = 8.dp))
    }
    editing?.let { sp -> SpotDialog(sp) { editing = null } }
}

/** The spot's photo, or nothing at all when it has none. */
@Composable
private fun SpotPhoto(sp: Spot, modifier: Modifier) {
    val img by androidx.compose.runtime.produceState<androidx.compose.ui.graphics.ImageBitmap?>(null, sp.photo) {
        value = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            SpotStore.photo(sp)?.let { android.graphics.BitmapFactory.decodeFile(it.path)?.asImageBitmap() }
        }
    }
    img?.let {
        Image(it, stringResource(R.string.spot_photo_of, sp.name), modifier.clip(RoundedCornerShape(12.dp)), contentScale = ContentScale.Crop)
        Spacer(Modifier.width(14.dp))
    }
}

/** Rating, note and photo for one spot. */
@Composable
private fun SpotDialog(start: Spot, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var sp by remember { mutableStateOf(start) }
    var sure by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    // PickVisualMedia shows Android's own picker, so the app never gets access to the rest of the photos.
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) scope.launch {
            val f = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { SpotStore.importPhoto(ctx, uri) }
            if (f == null) failed = true else { failed = false; sp = sp.copy(photo = f) }
        }
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(sp.name) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                if (sp.photo.isNotEmpty()) { SpotPhoto(sp, Modifier.fillMaxWidth().height(170.dp)); Spacer(Modifier.height(12.dp)) }
                Row {
                    for (i in 1..5) {
                        val label = stringResource(R.string.spot_stars, i)
                        // Tapping the current rating again clears it.
                        Text(if (i <= sp.stars) "★" else "☆", fontSize = 30.sp, color = if (i <= sp.stars) C.Accent else C.Muted,
                            modifier = Modifier.clickable { sp = sp.copy(stars = if (sp.stars == i) 0 else i) }.padding(horizontal = 7.dp, vertical = 6.dp).semantics { contentDescription = label })
                    }
                }
                Spacer(Modifier.height(8.dp))
                OutlinedTextField(sp.note, { sp = sp.copy(note = it.take(300)) }, Modifier.fillMaxWidth(), colors = fieldColors(),
                    placeholder = { Text(stringResource(R.string.spot_note), color = C.Muted) }, minLines = 2, maxLines = 5)
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(stringResource(if (sp.photo.isEmpty()) R.string.spot_add_photo else R.string.spot_change_photo), Modifier.weight(1f)) {
                        pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    }
                    OutlineButton(stringResource(R.string.spot_map), Modifier.weight(1f)) { openMap(ctx, sp.lat, sp.lon, sp.name) }
                }
                if (failed) Hint(stringResource(R.string.spot_photo_failed), Modifier.padding(top = 8.dp), C.Red)
                TextButton({ if (sure) { SpotStore.update { l -> l - start }; onClose() } else sure = true }) {
                    Text(stringResource(if (sure) R.string.spot_delete_sure else R.string.preset_delete), color = C.Red)
                }
            }
        },
        confirmButton = { TextButton({ SpotStore.update { l -> l.map { if (it == start) sp.copy(note = sp.note.trim()) else it } }; onClose() }) { Text(stringResource(R.string.preset_save), color = C.Accent) } },
        dismissButton = { TextButton(onClose) { Text(stringResource(R.string.cancel)) } },
        containerColor = C.Card,
    )
}

internal fun openMap(ctx: Context, lat: Double, lon: Double, name: String) {
    val uri = String.format(Locale.ROOT, "geo:%.5f,%.5f?q=%.5f,%.5f(%s)", lat, lon, lat, lon, Uri.encode(name))
    try { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(uri))) } catch (_: android.content.ActivityNotFoundException) {}
}

/** One position, once. The best provider that is switched on; null after about 30 seconds without a fix. */
@SuppressLint("MissingPermission")
internal fun locate(ctx: Context, done: (Location?) -> Unit) {
    val lm = ctx.getSystemService(LocationManager::class.java)
    val fine = ctx.checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val p = listOf(LocationManager.FUSED_PROVIDER, LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        .firstOrNull { (fine || it != LocationManager.GPS_PROVIDER) && it in lm.allProviders && lm.isProviderEnabled(it) }
    if (p == null) { done(null); return }
    try { lm.getCurrentLocation(p, null, ctx.mainExecutor) { done(it) } } catch (e: SecurityException) { done(null) }
}
