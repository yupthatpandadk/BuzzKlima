package dk.buzzklima.app.ui

import android.content.Intent
import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.CarStatus
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.portal.PortalStore
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T

/** A parked, sleeping car stops sending. After this long the level can be typed in instead. */
private const val OLD = 3 * 3_600_000L

/** "20 minutes ago", in the phone's language. */
fun ago(t: Long): String =
    DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), DateUtils.MINUTE_IN_MILLIS).toString()
        .replaceFirstChar { it.lowercase() }

/** When and how Lite got the battery level. */
@Composable
fun liteAge(car: CarStatus): String =
    stringResource(if (car.entered) R.string.entered_at else R.string.read_at, if (car.entered) fmtTime(car.at) else ago(car.at))

/** Top of the car panel in Lite. */
@Composable
fun LiteCarHeader(car: CarStatus) {
    val p by PortalStore.flow.collectAsState()
    val working = p.signedIn && p.status != "auth"
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(stringResource(R.string.car_title), style = T.heading)
            Hint(if (car.at > 0 && car.battery >= 0) liteAge(car) else stringResource(if (working) R.string.not_checked else R.string.enter_battery))
        }
        if (working) OutlineButton(stringResource(if (p.busy) R.string.checking else R.string.check_now)) { PortalStore.fetch() }
        else EnterBattery(car)
    }
}

@Composable
private fun EnterBattery(car: CarStatus) {
    fun set(to: Int) = CarStore.update(if (car.battery < 0) 70 else to, -1, null, null, entered = true)
    Stepper(if (car.battery >= 0) "${car.battery} %" else "– %",
        onMinus = { set((car.battery - 5).coerceAtLeast(5)) }, onPlus = { set((car.battery + 5).coerceAtMost(100)) })
}

/** Under the battery bar in Lite: signing in, the one step on Volkswagen's portal, and what is wrong. */
@Composable
fun LitePortal(car: CarStatus) {
    val ctx = LocalContext.current
    val p by PortalStore.flow.collectAsState()
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Spacer(Modifier.height(2.dp))
        if (!p.signedIn || p.status == "auth") {
            Hint(stringResource(if (p.signedIn) R.string.portal_auth else R.string.portal_intro), color = if (p.signedIn) C.Accent else C.Muted)
            OutlineButton(stringResource(R.string.portal_sign_in), Modifier.fillMaxWidth(), C.Accent) { PortalStore.open(ctx, false) }
            return@Column
        }
        when (p.status) {
            "norequest", "novehicle" -> {
                Text(stringResource(R.string.portal_step_title), style = T.heading)
                Hint(stringResource(R.string.portal_steps))
                OutlineButton(stringResource(R.string.portal_open), Modifier.fillMaxWidth(), C.Accent) { PortalStore.open(ctx, true) }
            }
            "nodata" -> Hint(stringResource(R.string.portal_nodata))
            "nolevel" -> Hint(stringResource(R.string.portal_nolevel))
            "network" -> Hint(stringResource(R.string.portal_network), color = C.Accent)
            "throttled" -> Hint(stringResource(R.string.portal_throttled), color = C.Accent)
            "", "ok" -> {}
            else -> Hint(stringResource(R.string.portal_error) + if (p.code.isEmpty()) "" else " (${p.code})", color = C.Accent)
        }
        if (p.busy) Hint(stringResource(R.string.portal_busy))
        else if (p.checkedAt > 0 && p.status in setOf("ok", "nodata", "nolevel")) Hint(stringResource(R.string.portal_checked, fmtTime(p.checkedAt)))
        val old = p.readAt > 0 && System.currentTimeMillis() - p.readAt > OLD
        if (p.status == "ok" && old) Hint(stringResource(R.string.portal_old))
        if (!p.busy && (old || p.status !in setOf("", "ok"))) PanelRow(stringResource(R.string.portal_type)) { EnterBattery(car) }
    }
}

/** Settings in Lite: which car, help and signing out. */
@Composable
fun PortalSettings() {
    val ctx = LocalContext.current
    val p by PortalStore.flow.collectAsState()
    var sure by remember { mutableStateOf(false) }
    val title = stringResource(R.string.portal_report)
    SectionCard {
        Hint(stringResource(if (p.signedIn) R.string.portal_on else R.string.portal_intro))
        Spacer(Modifier.height(10.dp))
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (p.signedIn && p.cars.size > 1) {
                fun name(v: String) = p.cars[v].orEmpty().ifBlank { "…" + v.takeLast(6) }
                val all = p.cars.keys.toList()
                PanelRow(name(p.vin)) {
                    OutlineButton(stringResource(R.string.portal_switch)) { PortalStore.pickCar(all[(all.indexOf(p.vin) + 1) % all.size]) }
                }
            }
            if (!p.signedIn) OutlineButton(stringResource(R.string.portal_sign_in), Modifier.fillMaxWidth(), C.Accent) { PortalStore.open(ctx, false) }
            else {
                OutlineButton(stringResource(R.string.portal_open), Modifier.fillMaxWidth()) { PortalStore.open(ctx, true) }
                OutlineButton(stringResource(if (sure) R.string.portal_sign_out_sure else R.string.portal_sign_out), Modifier.fillMaxWidth()) {
                    if (sure) PortalStore.signOut(); sure = !sure
                }
            }
            OutlineButton(title, Modifier.fillMaxWidth()) {
                ctx.startActivity(Intent.createChooser(
                    Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, PortalStore.report()), title))
            }
            Hint(stringResource(R.string.portal_report_sub))
        }
    }
}
