package dk.buzzklima.app.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.SpotStore
import dk.buzzklima.app.data.StatsStore
import dk.buzzklima.app.data.Trip
import dk.buzzklima.app.data.TripStore
import dk.buzzklima.app.data.importPhoto
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

/** The trip shown on top of the app, or null. */
object TripView { val open = MutableStateFlow<Long?>(null) }

private fun LocalDate.text() = format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM))

/** "24. dec. 2026 – 27. dec. 2026 · 3 nights" */
@Composable
private fun tripLine(t: Trip, now: Long): String {
    val n = t.nights(now)
    val days = if (t.end == 0L) stringResource(R.string.trip_since, t.firstDay().text())
        else if (n == 0) t.firstDay().text() else t.firstDay().text() + " – " + t.lastDay(now).text()
    return days + " · " + if (n == 1) stringResource(R.string.trip_night) else stringResource(R.string.trip_nights, n)
}

/** Trips on the Spot tab: start one, or look at an old one. */
@Composable
fun TripsPanel(now: Long) {
    val trips by TripStore.flow.collectAsState()
    var name by remember { mutableStateOf("") }
    val going = trips.firstOrNull { it.end == 0L }
    SectionCard {
        Text(stringResource(R.string.trips_title), style = T.heading)
        if (trips.isEmpty()) Hint(stringResource(R.string.trips_empty), Modifier.padding(top = 2.dp))
        trips.forEach { t ->
            Row(Modifier.fillMaxWidth().clickable { TripView.open.value = t.id }.padding(vertical = 9.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(t.name, fontWeight = FontWeight.Medium, color = if (t.end == 0L) C.Accent else C.Text)
                    Hint(tripLine(t, now))
                }
                Text("›", color = C.Muted, fontSize = 22.sp)
            }
        }
        Spacer(Modifier.height(10.dp))
        if (going != null) OutlineButton(stringResource(R.string.trip_end, going.name.take(24)), Modifier.fillMaxWidth()) {
            TripStore.change(going.id) { it.copy(end = System.currentTimeMillis()) }
        } else Row(verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(name, { name = it.take(60) }, Modifier.weight(1f), singleLine = true, colors = fieldColors(),
                placeholder = { Text(stringResource(R.string.trip_name), color = C.Muted) })
            Spacer(Modifier.width(10.dp))
            OutlineButton(stringResource(R.string.trip_start), color = C.Accent) { if (name.isNotBlank()) { TripStore.begin(name); name = "" } }
        }
    }
}

@Composable
fun TripOverlay() {
    val id by TripView.open.collectAsState()
    val trips by TripStore.flow.collectAsState()
    val t = trips.firstOrNull { it.id == id } ?: return
    fun close() { TripView.open.value = null }
    BackHandler { close() }
    Surface(Modifier.fillMaxSize(), color = C.Bg) { TripScreen(t, System.currentTimeMillis()) { close() } }
}

/** A photo from the app's own folder, decoded no larger than needed. */
@Composable
private fun FilePhoto(f: File, wide: Int, desc: String, modifier: Modifier, scale: ContentScale = ContentScale.Crop) {
    val img by produceState<ImageBitmap?>(null, f, wide) {
        value = withContext(Dispatchers.IO) {
            val o = android.graphics.BitmapFactory.Options().apply { inJustDecodeBounds = true }
            android.graphics.BitmapFactory.decodeFile(f.path, o)
            var n = 1; while (o.outWidth / (n * 2) >= wide) n *= 2
            android.graphics.BitmapFactory.decodeFile(f.path, android.graphics.BitmapFactory.Options().apply { inSampleSize = n })?.asImageBitmap()
        }
    }
    val i = img
    if (i != null) Image(i, desc, modifier, contentScale = scale) else Spacer(modifier.background(C.Inner))
}

@Composable
fun TripScreen(t: Trip, now: Long, onClose: () -> Unit) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val allSpots by SpotStore.flow.collectAsState()
    val nights by StatsStore.flow.collectAsState()
    val spots = t.spots(allSpots, now)
    val used = t.used(nights, now)
    var sure by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf<Int?>(null) }
    var big by remember { mutableStateOf<String?>(null) }
    var name by remember(t.id) { mutableStateOf(t.name) }
    var note by remember(t.id) { mutableStateOf(t.note) }
    fun change(b: (Trip) -> Trip) = TripStore.change(t.id, b)
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(20)) { uris ->
        if (uris.isNotEmpty()) scope.launch {
            status = R.string.trip_adding
            val new = withContext(Dispatchers.IO) { uris.mapNotNull { importPhoto(ctx, it, TripStore.dir) } }
            change { it.copy(photos = (it.photos + new).take(TripStore.MAX_PHOTOS)) }
            status = if (new.size < uris.size) R.string.spot_photo_failed else null
        }
    }

    val shown = big
    if (shown != null) {
        BackHandler { big = null }
        Column(Modifier.fillMaxSize().systemBarsPadding().padding(16.dp)) {
            FilePhoto(File(TripStore.dir, shown), 1280, t.name, Modifier.weight(1f).fillMaxWidth().clickable { big = null }, ContentScale.Fit)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlineButton(stringResource(R.string.trip_photo_remove), Modifier.weight(1f), C.Red) { change { it.copy(photos = it.photos - shown) }; big = null }
                OutlineButton(stringResource(R.string.close), Modifier.weight(1f)) { big = null }
            }
        }
        return
    }

    Column(Modifier.fillMaxSize().systemBarsPadding().imePadding()) {
        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 6.dp, top = 6.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) { Text(t.name, style = T.heading, maxLines = 2); Hint(tripLine(t, now)) }
            TextButton(onClose) { Text(stringResource(R.string.close), color = C.Accent) }
        }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            if (used != null) SectionCard {
                Text(stringResource(R.string.trip_used, used.first), style = T.heading)
                Hint(stringResource(R.string.trip_used_sub, used.second), Modifier.padding(top = 2.dp))
            }
            SectionCard {
                Text(stringResource(R.string.trip_photos), style = T.heading)
                Spacer(Modifier.height(10.dp))
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    t.photos.chunked(3).forEach { row ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            row.forEach { p -> FilePhoto(File(TripStore.dir, p), 320, t.name, Modifier.weight(1f).aspectRatio(1f).clip(RoundedCornerShape(10.dp)).clickable { big = p }) }
                            repeat(3 - row.size) { Spacer(Modifier.weight(1f)) }
                        }
                    }
                }
                if (t.photos.isNotEmpty()) Spacer(Modifier.height(10.dp))
                if (t.photos.size < TripStore.MAX_PHOTOS) OutlineButton(stringResource(R.string.trip_photos_add), Modifier.fillMaxWidth(), C.Accent) {
                    pick.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                }
                Hint(stringResource(status ?: R.string.trip_photos_sub), Modifier.padding(top = 8.dp))
            }
            SectionCard {
                Text(stringResource(R.string.trip_spots), style = T.heading)
                if (spots.isEmpty()) Hint(stringResource(R.string.trip_spots_none), Modifier.padding(top = 2.dp))
                spots.forEach { sp ->
                    Row(Modifier.fillMaxWidth().clickable { openMap(ctx, sp.lat, sp.lon, sp.name) }.padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        SpotStore.photo(sp)?.let { f -> FilePhoto(f, 200, sp.name, Modifier.width(52.dp).aspectRatio(1f).clip(RoundedCornerShape(10.dp))); Spacer(Modifier.width(12.dp)) }
                        Column(Modifier.weight(1f)) {
                            Text(sp.name, fontWeight = FontWeight.Medium)
                            Hint(listOfNotNull("★".repeat(sp.stars).ifEmpty { null }, sp.note.ifBlank { null }).joinToString(" · ").ifEmpty {
                                java.text.DateFormat.getDateInstance(java.text.DateFormat.MEDIUM).format(java.util.Date(sp.at)) })
                        }
                    }
                }
            }
            SectionCard {
                OutlinedTextField(name, { v -> name = v.take(60); if (v.isNotBlank()) change { it.copy(name = v.trim().take(60)) } }, Modifier.fillMaxWidth(), singleLine = true, colors = fieldColors(),
                    label = { Text(stringResource(R.string.trip_name)) })
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(note, { v -> note = v.take(1000); change { it.copy(note = v.take(1000)) } }, Modifier.fillMaxWidth(), colors = fieldColors(),
                    label = { Text(stringResource(R.string.trip_note)) }, minLines = 3, maxLines = 10)
                Spacer(Modifier.height(6.dp))
                Days(stringResource(R.string.trip_first), t.firstDay()) { d -> change { it.shiftStart(d, now) } }
                if (t.end != 0L) Days(stringResource(R.string.trip_last), t.lastDay(now)) { d -> change { it.shiftEnd(d, now) } }
                TextButton({ if (sure) { TripStore.update { l -> l.filterNot { it.id == t.id } }; onClose() } else sure = true }) {
                    Text(stringResource(if (sure) R.string.trip_delete_sure else R.string.trip_delete), color = C.Red)
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun Days(label: String, day: LocalDate, onMove: (Long) -> Unit) =
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Label(label); Text(day.text()) }
        RoundButton("−") { onMove(-1) }
        Spacer(Modifier.width(10.dp))
        RoundButton("+") { onMove(1) }
    }
