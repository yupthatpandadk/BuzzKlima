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
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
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
import androidx.compose.ui.semantics.Role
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
import dk.buzzklima.app.data.Area
import dk.buzzklima.app.data.Camera
import dk.buzzklima.app.data.Charger
import dk.buzzklima.app.data.Chargers
import dk.buzzklima.app.data.Cluster
import dk.buzzklima.app.data.MapPoint
import dk.buzzklima.app.data.Place
import dk.buzzklima.app.data.Places
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.Spot
import dk.buzzklima.app.data.SpotStore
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

/** Everything that isn't a charger. */
private val placeBlue = Color(0xFF8FC1EA)

/** Fast enough to be worth a stop on the way: drawn in amber. */
private val Charger.fast get() = kw >= 50 || ccs

/**
 * The map itself. [size] is in pixels. With [onCamera] null it is a still picture (used in the list, where dragging must scroll
 * the page); otherwise it can be dragged, pinched and tapped.
 */
@Composable
fun MapView(
    points: List<MapPoint>, me: Pair<Double, Double>, cam: Camera, size: Size, selected: MapPoint?, modifier: Modifier = Modifier,
    onCamera: ((Camera) -> Unit)? = null, onSelect: (MapPoint?) -> Unit = {},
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
    // Half steps of zoom, so the groups don't flicker while pinching. The chosen pin is never hidden in a group.
    val step = floor(cam.zoom * 2) / 2
    val clusters = remember(points, selected, if (onCamera == null) 99.0 else step) {
        Cluster.of(points.filter { it != selected }, if (onCamera == null) 99.0 else step, TILE.toDouble()) + listOfNotNull(selected?.let { Cluster(it, Camera.x(it.lon), Camera.y(it.lat)) })
    }
    val shown by rememberUpdatedState(clusters)
    val move by rememberUpdatedState(onCamera)
    val pick by rememberUpdatedState(onSelect)

    fun put(c: Camera, x: Double, y: Double, s: Size) = Offset(((x - c.x) * c.world(tile)).toFloat() + s.width / 2, ((y - c.y) * c.world(tile)).toFloat() + s.height / 2)
    fun at(c: Camera, lat: Double, lon: Double, s: Size) = put(c, Camera.x(lon), Camera.y(lat), s)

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
                    val hit = shown.map { it to put(c, it.x, it.y, s).let { o -> hypot(o.x - p.x, o.y - 17 * density - p.y) } }
                        .minByOrNull { it.second }?.takeIf { it.second < 30 * density }?.first
                    if (hit != null && hit.points.size > 1) move?.invoke(Camera(hit.x, hit.y, (c.zoom + 2).coerceAtMost(Camera.MAX))) else pick(hit?.points?.first())
                },
            )
        }
    val desc = stringResource(R.string.map_desc, points.size)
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
        clusters.sortedBy { if (it.points[0] == selected) -1 else it.points[0].km }.reversed().forEach { group ->
            val ch = group.points[0]
            val p = put(c, group.x, group.y, this.size)
            if (p.x < -60 * u || p.y < -20 * u || p.x > this.size.width + 60 * u || p.y > this.size.height + 60 * u) return@forEach
            if (group.points.size > 1) {
                val n = group.points.size
                val big = (if (n < 10) 16 else if (n < 100) 19 else 23) * u; val at = Offset(p.x, p.y - 17 * u)
                val color = if (group.points.any { it is Place }) placeBlue else if (group.points.any { it is Charger && it.fast }) C.Accent else C.Muted
                drawCircle(color.copy(alpha = .35f), big + 5 * u, at); drawCircle(color, big, at); drawCircle(C.Bg, big, at, style = Stroke(1.5f * u))
                val t = measure.measure("$n", T.small.copy(fontSize = 13.sp, color = C.Bg, fontWeight = FontWeight.Bold))
                drawText(t, topLeft = Offset(at.x - t.size.width / 2f, at.y - t.size.height / 2f))
                return@forEach
            }
            val on = ch == selected
            val fill = if (on) C.Roof else if (ch is Place) placeBlue else if ((ch as Charger).fast) C.Accent else C.Muted
            val r = (if (on) 17 else 14) * u; val mid = Offset(p.x, p.y - r - 7 * u)
            val tip = Path().apply { moveTo(mid.x - r * .62f, mid.y + r * .7f); lineTo(p.x, p.y); lineTo(mid.x + r * .62f, mid.y + r * .7f); close() }
            drawPath(tip, fill); drawCircle(fill, r, mid); drawCircle(C.Bg, r, mid, style = Stroke(1.5f * u))
            if (ch is Place && ch.kind == Place.Kind.CAMP) {
                val h = r * .55f
                drawPath(Path().apply { moveTo(mid.x, mid.y - h); lineTo(mid.x + h * 1.15f, mid.y + h * .8f); lineTo(mid.x + h * .3f, mid.y + h * .8f); lineTo(mid.x, mid.y + h * .1f)
                    lineTo(mid.x - h * .3f, mid.y + h * .8f); lineTo(mid.x - h * 1.15f, mid.y + h * .8f); close() }, C.Bg)
                return@forEach
            }
            if (ch is Place && ch.kind == Place.Kind.WATER) {
                val h = r * .6f
                drawPath(Path().apply { moveTo(mid.x, mid.y - h); cubicTo(mid.x + h * .5f, mid.y - h * .2f, mid.x + h * .75f, mid.y + h * .05f, mid.x + h * .75f, mid.y + h * .35f)
                    cubicTo(mid.x + h * .75f, mid.y + h * 1.15f, mid.x - h * .75f, mid.y + h * 1.15f, mid.x - h * .75f, mid.y + h * .35f)
                    cubicTo(mid.x - h * .75f, mid.y + h * .05f, mid.x - h * .5f, mid.y - h * .2f, mid.x, mid.y - h); close() }, C.Bg)
                return@forEach
            }
            val word = when (ch) { is Place -> if (ch.kind == Place.Kind.MOTORHOME) "P" else if (ch.kind == Place.Kind.TOILET) "WC" else "↓"; is Charger -> if (ch.kw > 0) "${ch.kw}" else "?"; else -> "" }
            val label = measure.measure(word, T.small.copy(fontSize = if (on) 13.sp else 11.sp, color = C.Bg, fontWeight = FontWeight.Bold))
            drawText(label, topLeft = Offset(mid.x - label.size.width / 2f, mid.y - label.size.height / 2f))
        }
    }
}

/** A map tile's size on screen: a little smaller than the picture itself on most phones, so it stays sharp. */
@Composable
private fun tileSize() = TILE * LocalDensity.current.density
private const val TILE = 190

/** The view that shows the five nearest chargers and the user. */
@Composable
private fun rememberFit(chargers: List<Charger>, me: Pair<Double, Double>, size: Size): Camera {
    val tile = tileSize(); val pad = 40 * LocalDensity.current.density
    return remember(chargers, me, size) { Camera.fit(chargers.take(5).map { it.lat to it.lon } + me + (if (chargers.isEmpty()) listOf(me.first - .05 to me.second, me.first + .05 to me.second) else emptyList()), size.width, size.height, tile, pad) }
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
    /** [places]: opened to look for campsites and the like, not chargers. */
    data class Open(val chargers: List<Charger>, val me: Pair<Double, Double>, val places: Boolean = false)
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
    Surface(Modifier.fillMaxSize(), color = C.Bg) { ChargerMapScreen(now.chargers, now.me, places = now.places) { close() } }
}

private val kindNames = listOf(Place.Kind.CAMP to R.string.pl_camp, Place.Kind.MOTORHOME to R.string.pl_motorhome, Place.Kind.WATER to R.string.pl_water,
    Place.Kind.TOILET to R.string.pl_toilet, Place.Kind.DUMP to R.string.pl_dump)

/** Move around, choose what to see, search where you are looking, and pick a place. */
@Composable
fun ChargerMapScreen(
    start: List<Charger>, me: Pair<Double, Double>, chosen: MapPoint? = null, places: Boolean = false, found: List<Place>? = null, onClose: () -> Unit,
) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var chargers by remember { mutableStateOf(start) }
    var others by remember { mutableStateOf(found ?: emptyList()) }
    var showChargers by remember { mutableStateOf(!places) }
    var kinds by remember { mutableStateOf(if (places) setOf(Place.Kind.CAMP, Place.Kind.MOTORHOME) else emptySet()) }
    var cam by remember { mutableStateOf<Camera?>(null) }
    var selected by remember { mutableStateOf(chosen) }
    // Where each thing has been looked for already. The key null is chargers.
    var done by remember { mutableStateOf<Map<Place.Kind?, List<Area>>>(buildMap {
        if (!places) put(null, listOf(Area.around(me.first, me.second, 14.0)))
        if (found != null) Place.Kind.entries.forEach { put(it, listOf(Area(-90.0, -180.0, 90.0, 180.0))) }
    }) }
    var busy by remember { mutableIntStateOf(0) }
    // When the last search failed, or 0.
    var failedAt by remember { mutableStateOf(0L) }
    // The free search service is shared by everyone, so the map only searches by itself a limited number of times.
    var byItself by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { Tiles.trim(ctx) }

    val wanted: List<Place.Kind?> = (if (showChargers) listOf(null) else emptyList()) + kinds
    fun missing(view: Area) = wanted.filter { k -> Places.needed(k, view).let { want -> done[k].orEmpty().none { it.contains(want) } } }

    fun search(view: Area) {
        val what = missing(view)
        if (busy > 0 || what.isEmpty()) return
        busy++
        scope.launch {
            try {
                val areas = what.associateWith { Places.searched(it, view) }
                if (null in what) {
                    chargers = (chargers + Chargers.find(areas.getValue(null), me.first, me.second)).distinctBy { it.lat to it.lon }.sortedBy { it.km }
                    done = done + (null to done[null].orEmpty() + areas.getValue(null))
                }
                val rest = areas.entries.mapNotNull { (k, a) -> k?.let { it to a } }.toMap()
                if (rest.isNotEmpty()) {
                    others = (others + Places.find(rest, me.first, me.second)).distinctBy { Triple(it.kind, it.lat, it.lon) }.sortedBy { it.km }
                    done = done + rest.mapValues { (k, a) -> done[k].orEmpty() + a }
                }
                failedAt = 0
            } catch (e: CancellationException) { throw e
            } catch (e: Exception) { dk.buzzklima.app.data.RunLog.add("Map search failed: ${e.message}"); failedAt = System.currentTimeMillis()
            } finally { busy-- }
        }
    }

    val shown = (if (showChargers) chargers else emptyList()) + others.filter { it.kind in kinds }
    Column(Modifier.fillMaxSize().background(C.Bg).systemBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.map_title), style = T.heading)
                Hint(stringResource(if (showChargers) R.string.map_legend else R.string.map_legend_places))
            }
            TextButton(onClose) { Text(stringResource(R.string.close), color = C.Accent) }
        }
        BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
            val size = Size(constraints.maxWidth.toFloat(), (constraints.maxHeight - 60 * LocalDensity.current.density).coerceAtLeast(1f))
            // Until the user moves the map it shows the chargers from the list.
            val c = cam ?: rememberFit(start, me, size)
            val view = c.area(size.width, size.height, tileSize())
            val stale = missing(view).isNotEmpty()
            val viewNow by rememberUpdatedState(view)
            val missingNow by rememberUpdatedState(::missing)
            val searchNow by rememberUpdatedState(::search)
            // Searches while the map moves, one at a time. Each search reaches past the edge of the screen, so most moves need none.
            LaunchedEffect(Unit) {
                while (byItself < 40) {
                    if (busy == 0 && System.currentTimeMillis() - failedAt > 20_000 && missingNow(viewNow).isNotEmpty()) {
                        byItself++; searchNow(viewNow); delay(1_500)
                    }
                    delay(200)
                }
            }
            val problem = when {
                busy > 0 -> null
                failedAt > 0 -> R.string.chargers_failed
                wanted.isEmpty() || stale -> null
                shown.none { it.lat in view.south..view.north && it.lon in view.west..view.east } -> R.string.map_nothing_here
                wanted.any { !Places.searched(it, view).contains(view.inner(.7)) } -> R.string.map_zoom_in
                else -> null
            }
            Column(Modifier.fillMaxSize()) {
                Row(Modifier.fillMaxWidth().height(60.dp).horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), Arrangement.spacedBy(8.dp), Alignment.CenterVertically) {
                    Filter(stringResource(R.string.pl_chargers), showChargers, C.Accent) {
                        showChargers = !showChargers; selected = null; failedAt = 0
                    }
                    kindNames.forEach { (k, name) -> Filter(stringResource(name), k in kinds, placeBlue) {
                        kinds = if (k in kinds) kinds - k else kinds + k
                        selected = null; failedAt = 0
                    } }
                }
                MapView(shown, me, c, size, selected, Modifier.weight(1f).fillMaxWidth(), onCamera = { cam = it }, onSelect = { selected = it })
            }
            Column(Modifier.align(Alignment.TopCenter).padding(top = 72.dp, start = 12.dp, end = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                if (busy > 0 || (stale && (failedAt > 0 || byItself >= 40))) Text(
                    stringResource(if (busy > 0) R.string.map_searching else R.string.map_search_here), style = T.body.copy(color = C.Bg, fontWeight = FontWeight.SemiBold),
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(C.Accent).clickable(enabled = busy == 0) { search(view) }.padding(horizontal = 18.dp, vertical = 11.dp))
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
        Column(Modifier.fillMaxWidth().background(C.Card).padding(horizontal = 20.dp, vertical = 16.dp)) {
            when (val s = selected) {
                is Charger -> {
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
                is Place -> {
                    val kind = stringResource(kindNames.first { it.first == s.kind }.second)
                    val name = s.name.ifBlank { kind }
                    val spots by SpotStore.flow.collectAsState()
                    val saved = spots.any { it.lat == s.lat && it.lon == s.lon }
                    Text(name, style = T.heading, maxLines = 2)
                    Hint(placeFacts(s, kind.takeIf { s.name.isNotBlank() }), Modifier.padding(top = 2.dp))
                    if (s.hours.isNotEmpty()) Hint(stringResource(R.string.pl_hours, s.hours))
                    if (s.kind == Place.Kind.CAMP || s.kind == Place.Kind.MOTORHOME) Hint(stringResource(R.string.pl_check))
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlineButton(stringResource(R.string.map_drive), Modifier.weight(1f), C.Accent) { openMap(ctx, s.lat, s.lon, name) }
                        OutlineButton(stringResource(if (saved) R.string.pl_saved else R.string.pl_save), Modifier.weight(1f)) {
                            if (!saved) SpotStore.update { listOf(Spot(name.take(60), s.lat, s.lon, System.currentTimeMillis())) + it }
                        }
                    }
                }
                else -> Hint(stringResource(R.string.map_hint))
            }
        }
    }
}

@Composable
private fun Filter(text: String, on: Boolean, color: Color, onClick: () -> Unit) = Text(
    text, maxLines = 1, style = T.body.copy(fontSize = 14.sp, color = if (on) C.Bg else C.Text, fontWeight = FontWeight.Medium),
    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (on) color else C.Inner).toggleable(on, role = Role.Checkbox) { onClick() }.padding(horizontal = 14.dp, vertical = 10.dp))

/** "Campsite · about 6 km · power, water" */
@Composable
private fun placeFacts(p: Place, kind: String?): String {
    val has = p.has.sortedBy { it.ordinal }.map { stringResource(when (it) {
        Place.Has.FEE -> R.string.pl_fee; Place.Has.FREE -> R.string.pl_free; Place.Has.POWER -> R.string.pl_power
        Place.Has.WATER -> R.string.pl_has_water; Place.Has.TOILET -> R.string.pl_has_toilet; Place.Has.DUMP -> R.string.pl_has_dump
    }) }
    return listOfNotNull(kind, stringResource(R.string.chargers_km, p.km), has.joinToString(", ").ifEmpty { null }).joinToString(" · ")
}

/** "about 6 km · 150 kW · fast charger (CCS)" */
@Composable
fun chargerFacts(c: Charger): String = listOfNotNull(stringResource(R.string.chargers_km, c.km), if (c.kw > 0) "${c.kw} kW" else null,
    if (c.ccs) stringResource(R.string.chargers_fast) else null).joinToString(" · ")
