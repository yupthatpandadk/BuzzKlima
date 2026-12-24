package dk.buzzklima.app.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.Camera
import dk.buzzklima.app.data.Charger
import dk.buzzklima.app.data.Chargers
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.Tiles
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.floor
import kotlin.math.hypot

/** Turns the light map into a night map: light becomes dark, colours keep their hue, black becomes midnight blue. */
private val night = ColorMatrix(floatArrayOf(
    0.459f, -1.144f, -0.115f, 0f, 224f,
    -0.341f, -0.344f, -0.115f, 0f, 232f,
    -0.341f, -1.144f, 0.685f, 0f, 250f,
    0f, 0f, 0f, 1f, 0f,
))

/** Fast enough to be worth a stop on the way: drawn in amber. */
private val Charger.fast get() = kw >= 50 || ccs

/**
 * The map itself. [size] is in pixels. With [onCamera] null it is a still picture (used in the list, where dragging must scroll
 * the page); otherwise it can be dragged, pinched and tapped.
 */
@Composable
fun MapView(
    chargers: List<Charger>, me: Pair<Double, Double>, cam: Camera, size: Size, selected: Charger?, modifier: Modifier = Modifier,
    onCamera: ((Camera) -> Unit)? = null, onSelect: (Charger?) -> Unit = {},
) {
    val ctx = LocalContext.current
    val density = LocalDensity.current.density
    val tile = tileSize()
    var loaded by remember { mutableIntStateOf(0) }
    val measure = rememberTextMeasurer()
    val tiles = Tiles.visible(cam, size.width, size.height, tile)
    // Restarts when other tiles come into view, which also drops downloads nobody needs any more.
    LaunchedEffect(tiles.toSet()) {
        if (onCamera != null) delay(120)
        tiles.forEach { t -> if (Tiles.ready(t) == null) launch { if (Tiles.load(ctx, t) != null) loaded++ } }
    }
    val current by rememberUpdatedState(cam)
    val shown by rememberUpdatedState(chargers)
    val move by rememberUpdatedState(onCamera)
    val pick by rememberUpdatedState(onSelect)

    fun at(c: Camera, lat: Double, lon: Double, s: Size) = Offset(
        ((Camera.x(lon) - c.x) * c.world(tile)).toFloat() + s.width / 2, ((Camera.y(lat) - c.y) * c.world(tile)).toFloat() + s.height / 2)

    var m = modifier.clipToBounds().background(C.Inner)
    if (onCamera != null) m = m
        .pointerInput(Unit) {
            detectTransformGestures { centre, pan, zoom, _ ->
                move?.invoke(current.moved(pan.x, pan.y, tile).zoomed(zoom, centre.x - this.size.width / 2f, centre.y - this.size.height / 2f, tile))
            }
        }
        .pointerInput(Unit) {
            detectTapGestures(
                onDoubleTap = { p -> move?.invoke(current.zoomed(2f, p.x - this.size.width / 2f, p.y - this.size.height / 2f, tile)) },
                onTap = { p ->
                    val c = current
                    val s = Size(this.size.width.toFloat(), this.size.height.toFloat())
                    pick(shown.map { it to at(c, it.lat, it.lon, s).let { o -> hypot(o.x - p.x, o.y - 17 * density - p.y) } }
                        .minByOrNull { it.second }?.takeIf { it.second < 30 * density }?.first)
                },
            )
        }
    val desc = stringResource(R.string.map_desc, chargers.size)
    Canvas(m.semantics { contentDescription = desc }) {
        @Suppress("UNUSED_EXPRESSION") loaded     // redraw when a picture arrives
        val c = cam
        val u = density
        // Whole pixels, so there are no thin lines between the pictures.
        tiles.forEach { t ->
            val img = Tiles.ready(t) ?: return@forEach
            val px = c.world(tile) / (1 shl t.z)
            fun left(x: Int) = floor(x * px - c.x * c.world(tile) + this.size.width / 2).toInt()
            fun top(y: Int) = floor(y * px - c.y * c.world(tile) + this.size.height / 2).toInt()
            drawImage(img, dstOffset = IntOffset(left(t.x), top(t.y)), dstSize = IntSize(left(t.x + 1) - left(t.x), top(t.y + 1) - top(t.y)), colorFilter = ColorFilter.colorMatrix(night))
        }
        val here = at(c, me.first, me.second, this.size)
        drawCircle(C.Green.copy(alpha = .25f), 16 * u, here); drawCircle(C.Text, 8 * u, here); drawCircle(C.Green, 5.5f * u, here)
        // The furthest first, so near ones and the chosen one end up on top.
        chargers.sortedBy { if (it == selected) -1 else it.km }.reversed().forEach { ch ->
            val p = at(c, ch.lat, ch.lon, this.size)
            if (p.x < -60 * u || p.y < -20 * u || p.x > this.size.width + 60 * u || p.y > this.size.height + 60 * u) return@forEach
            val on = ch == selected
            val fill = if (on) C.Roof else if (ch.fast) C.Accent else C.Muted
            val r = (if (on) 17 else 14) * u; val mid = Offset(p.x, p.y - r - 7 * u)
            val tip = Path().apply { moveTo(mid.x - r * .62f, mid.y + r * .7f); lineTo(p.x, p.y); lineTo(mid.x + r * .62f, mid.y + r * .7f); close() }
            drawPath(tip, fill); drawCircle(fill, r, mid); drawCircle(C.Bg, r, mid, style = Stroke(1.5f * u))
            val label = measure.measure(if (ch.kw > 0) "${ch.kw}" else "?", T.small.copy(fontSize = if (on) 13.sp else 11.sp, color = C.Bg, fontWeight = FontWeight.Bold))
            drawText(label, topLeft = Offset(mid.x - label.size.width / 2f, mid.y - label.size.height / 2f))
        }
    }
}

/** A map tile's size on screen: a little smaller than the picture itself on most phones, so it stays sharp. */
@Composable
private fun tileSize() = 190 * LocalDensity.current.density

/** The view that shows the five nearest chargers and the user. */
@Composable
private fun rememberFit(chargers: List<Charger>, me: Pair<Double, Double>, size: Size): Camera {
    val tile = tileSize(); val pad = 40 * LocalDensity.current.density
    return remember(chargers, me, size) { Camera.fit(chargers.take(5).map { it.lat to it.lon } + me, size.width, size.height, tile, pad) }
}

/** Small map in the charger panel; opens the big one. */
@Composable
fun ChargerMapCard(chargers: List<Charger>, me: Pair<Double, Double>, onOpen: () -> Unit) {
    val label = stringResource(R.string.map_open)
    BoxWithConstraints(Modifier.fillMaxWidth().height(190.dp).clip(RoundedCornerShape(14.dp)).clickable(onClickLabel = label, onClick = onOpen)) {
        val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
        MapView(chargers, me, rememberFit(chargers, me, size), size, null, Modifier.fillMaxSize())
        MapCredit(Modifier.align(Alignment.BottomEnd))
        Text(label, style = T.small.copy(color = C.Bg, fontWeight = FontWeight.Bold),
            modifier = Modifier.align(Alignment.BottomStart).padding(8.dp).clip(RoundedCornerShape(50)).background(C.Accent).padding(horizontal = 12.dp, vertical = 6.dp))
    }
}

@Composable
private fun MapCredit(modifier: Modifier) = Text(
    stringResource(R.string.chargers_credit), style = T.small.copy(fontSize = 10.sp, lineHeight = 13.sp, color = C.Text),
    modifier = modifier.background(C.Bg.copy(alpha = .75f)).padding(horizontal = 6.dp, vertical = 3.dp),
)

/** What the big map shows, or null when it is closed. */
object ChargerMap {
    data class Open(val chargers: List<Charger>, val me: Pair<Double, Double>)
    val open = kotlinx.coroutines.flow.MutableStateFlow<Open?>(null)
}

/**
 * The big map, on top of the whole app. It is part of the main window and not a dialog: a dialog starts below
 * the status bar on some phones but is as tall as the screen, which pushed the buttons off the bottom.
 */
@Composable
fun ChargerMapOverlay() {
    val o by ChargerMap.open.collectAsState()
    val now = o ?: return
    fun close() { ChargerMap.open.value = null }
    BackHandler { close() }
    // Surface also keeps touches from reaching the screen underneath.
    Surface(Modifier.fillMaxSize(), color = C.Bg) { ChargerMapScreen(now.chargers, now.me) { close() } }
}

/** Move around, search where you are looking, and choose a charger. */
@Composable
fun ChargerMapScreen(start: List<Charger>, me: Pair<Double, Double>, chosen: Charger? = null, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var list by remember { mutableStateOf(start) }
    var cam by remember { mutableStateOf<Camera?>(null) }
    var selected by remember { mutableStateOf(chosen) }
    var searched by remember { mutableStateOf(me) }
    var busy by remember { mutableStateOf(false) }
    var problem by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) { Tiles.trim(ctx) }

    fun search(c: Camera) {
        busy = true; problem = null; selected = null
        scope.launch {
            try {
                val found = Chargers.around(c.lat, c.lon, me.first, me.second)
                list = (list + found).distinctBy { it.lat to it.lon }.sortedBy { it.km }
                searched = c.lat to c.lon
                if (found.isEmpty()) problem = R.string.map_none_here
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { problem = R.string.chargers_failed }
            busy = false
        }
    }

    Column(Modifier.fillMaxSize().background(C.Bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.map_title), style = T.heading)
                Hint(stringResource(R.string.map_legend))
            }
            TextButton(onClose) { Text(stringResource(R.string.close), color = C.Accent) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val size = Size(constraints.maxWidth.toFloat(), constraints.maxHeight.toFloat())
            // Until the user moves the map it shows the chargers from the list.
            val c = cam ?: rememberFit(start, me, size)
            MapView(list, me, c, size, selected, Modifier.fillMaxSize(), onCamera = { cam = it }, onSelect = { selected = it })
            val far = Chargers.distanceKm(c.lat, c.lon, searched.first, searched.second) > 8
            Column(Modifier.align(Alignment.TopCenter).padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (far || busy) Text(
                    stringResource(if (busy) R.string.checking else R.string.map_search_here), style = T.body.copy(color = C.Bg, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(C.Accent).clickable(enabled = !busy) { search(c) }.padding(horizontal = 18.dp, vertical = 11.dp))
                problem?.let {
                    Spacer(Modifier.height(8.dp))
                    Hint(stringResource(it), Modifier.clip(RoundedCornerShape(10.dp)).background(C.Bg.copy(alpha = .9f)).padding(horizontal = 12.dp, vertical = 8.dp), C.Text)
                }
            }
            Column(Modifier.align(Alignment.BottomStart).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                val tile = tileSize()
                RoundButton("+", c.zoom < Camera.MAX) { cam = c.zoomed(2f, 0f, 0f, tile) }
                RoundButton("−", c.zoom > Camera.MIN) { cam = c.zoomed(.5f, 0f, 0f, tile) }
                RoundButton("◎") { cam = null; selected = null }
            }
            MapCredit(Modifier.align(Alignment.BottomEnd))
        }
        val s = selected
        Column(Modifier.fillMaxWidth().background(C.Card).padding(horizontal = 20.dp, vertical = 16.dp)) {
            if (s == null) Hint(stringResource(R.string.map_hint))
            else {
                val name = s.name.ifBlank { stringResource(R.string.chargers_unnamed) }
                Text(name, style = T.heading, maxLines = 2)
                Hint(chargerFacts(s), Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlineButton(stringResource(R.string.map_drive), Modifier.weight(1f)) { openMap(ctx, s.lat, s.lon, name) }
                    OutlineButton(stringResource(R.string.map_use), Modifier.weight(1f), C.Accent) {
                        SettingsStore.update { it.copy(chargerKm = s.km) }; onClose()
                    }
                }
            }
        }
    }
}

/** "about 6 km · 150 kW · fast charger (CCS)" */
@Composable
fun chargerFacts(c: Charger): String = listOfNotNull(stringResource(R.string.chargers_km, c.km), if (c.kw > 0) "${c.kw} kW" else null,
    if (c.ccs) stringResource(R.string.chargers_fast) else null).joinToString(" · ")
