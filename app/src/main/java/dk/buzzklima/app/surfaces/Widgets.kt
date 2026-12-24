package dk.buzzklima.app.surfaces

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.text.format.DateUtils
import android.view.View
import android.widget.RemoteViews
import dk.buzzklima.app.BuildConfig.CLIMATE
import dk.buzzklima.app.R
import dk.buzzklima.app.camper.Schedule
import dk.buzzklima.app.data.Camp
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.PackItem
import dk.buzzklima.app.data.PackStore
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.Settings
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.Sky
import dk.buzzklima.app.data.SpotStore
import dk.buzzklima.app.data.StatsStore
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.ui.MainActivity
import dk.buzzklima.app.ui.NightActivity
import dk.buzzklima.app.ui.fmtTime
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Calendar
import java.util.Locale
import kotlin.math.roundToInt

private const val TEXT = 0xFFF1EAD8.toInt()
private const val MUTED = 0xFF8D9AB2.toInt()
private const val AMBER = 0xFFF2A33A.toInt()
private const val GREEN = 0xFF63C89B.toInt()
private const val RED = 0xFFEE6A5F.toInt()

/** A home screen widget that only shows what the app already knows. Works in both versions. */
abstract class InfoWidget : AppWidgetProvider() {
    abstract fun views(ctx: Context): RemoteViews

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) = mgr.updateAppWidget(ids, views(ctx))

    fun refresh(ctx: Context) {
        try {
            val mgr = AppWidgetManager.getInstance(ctx)
            val ids = mgr.getAppWidgetIds(ComponentName(ctx, javaClass))
            if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
        } catch (_: Exception) {}
    }
}

object Widgets {
    /** Name shown in Settings, and the widget. */
    val all: List<Pair<Int, InfoWidget>> = listOf(
        R.string.w_battery_name to BatteryWidget(), R.string.w_tonight_name to TonightWidget(),
        R.string.w_weather_name to WeatherWidget(), R.string.w_pack_name to PackWidget(), R.string.w_spot_name to SpotWidget(),
    )

    /** Keeps the widgets in step with the app for as long as the app's process lives. */
    fun follow(ctx: Context) {
        CoroutineScope(Dispatchers.Default).launch {
            merge(CarStore.flow, SessionStore.flow, SettingsStore.flow, StatsStore.flow, Weather.flow, PackStore.flow, SpotStore.flow)
                .conflate().collect { all.forEach { it.second.refresh(ctx) }; delay(400) }
        }
    }

    /** Asks the home screen to add it. False if the home screen can't do that. */
    fun pin(ctx: Context, provider: Class<*>): Boolean = try {
        val mgr = AppWidgetManager.getInstance(ctx)
        mgr.isRequestPinAppWidgetSupported && mgr.requestPinAppWidget(ComponentName(ctx, provider), null, null)
    } catch (e: Exception) { false }

    internal fun open(ctx: Context, code: Int, tab: Int): PendingIntent =
        activity(ctx, code, Intent(ctx, MainActivity::class.java).putExtra(MainActivity.TAB, tab))

    internal fun activity(ctx: Context, code: Int, i: Intent): PendingIntent = PendingIntent.getActivity(
        ctx, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    private fun day(t: Long) = java.time.Instant.ofEpochMilli(t).atZone(java.time.ZoneId.systemDefault()).toLocalDate()

    /** A clock time, with the date when it wasn't today. A widget can't promise a fresh "5 minutes ago". */
    internal fun stamp(ctx: Context, t: Long): String =
        if (day(t) == day(System.currentTimeMillis())) fmtTime(t)
        else DateUtils.formatDateTime(ctx, t, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_ABBREV_MONTH or DateUtils.FORMAT_NO_YEAR)

    /**
     * The night to look at. In the daytime "start now" would mean a very long night,
     * so the widget then counts from 22:00. The widget shows the times it used.
     */
    internal fun night(s: Settings, now: Long): Pair<Long, Long> {
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val start = if (s.startLater) Schedule.plannedStart(s, now) else if (hour in 9..21) Schedule.nextTime(22, 0, now) else now
        return start to Schedule.plannedEnd(s, start)
    }

    /** 20:00 to 08:00, or what is left of it. */
    internal fun dark(now: Long): Pair<Long, Long> {
        val hour = Calendar.getInstance().apply { timeInMillis = now }.get(Calendar.HOUR_OF_DAY)
        val from = if (hour in 8..19) Schedule.nextTime(20, 0, now) else now
        return from to Schedule.nextTime(8, 0, from)
    }
}

class BatteryWidget : InfoWidget() {
    override fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_battery).apply {
        val car = CarStore.value; val st = SessionStore.value
        val live = st.active && st.lastBattery >= 0
        val battery = if (live) st.lastBattery else car.battery
        val range = if (live && st.lastRange >= 0) st.lastRange else car.range
        setTextViewText(R.id.w_big, if (battery >= 0) "$battery %" else "– %")
        setTextViewText(R.id.w_a, if (range >= 0 && battery >= 0) "$range km" else "")
        setTextViewText(R.id.w_b, if (car.at > 0 && battery >= 0) Widgets.stamp(ctx, car.at) else "")
        setProgressBar(R.id.w_bar, 100, battery.coerceAtLeast(0), false)
        setOnClickPendingIntent(R.id.w_root, Widgets.open(ctx, 80, 0))
    }
}

class TonightWidget : InfoWidget() {
    override fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_tonight).apply {
        val s = SettingsStore.value; val car = CarStore.value; val st = SessionStore.value
        fun show(big: String, color: Int, title: String, line: String, time: String) {
            setTextViewText(R.id.w_big, big); setTextColor(R.id.w_big, color)
            setTextViewText(R.id.w_title, title); setTextViewText(R.id.w_a, line); setTextViewText(R.id.w_time, time)
        }
        setOnClickPendingIntent(R.id.w_root, if (st.active) Widgets.activity(ctx, 81, Intent(ctx, NightActivity::class.java)) else Widgets.open(ctx, 82, 0))
        if (st.active) {
            val problem = st.phase == dk.buzzklima.app.data.Phase.PROBLEM
            show(if (st.lastBattery >= 0) "${st.lastBattery} %" else "– %", if (problem) RED else AMBER,
                if (problem) ctx.getString(R.string.chip_problem) else if (st.phase == dk.buzzklima.app.data.Phase.WAITING) ctx.getString(R.string.tile_waiting, fmtTime(st.startAt)) else ctx.getString(R.string.chip_running),
                if (problem) st.message else ctx.getString(R.string.widget_ends, fmtTime(st.endAt)), "")
            return@apply
        }
        val (start, end) = Widgets.night(s, System.currentTimeMillis())
        val time = "${fmtTime(start)} – ${fmtTime(end)}"
        if (car.battery < 0) { show("– %", MUTED, ctx.getString(R.string.w_no_level), "", time); return@apply }
        val outside = Weather.outsideFor(start, end)
        val n = Camp.night(car.battery, (end - start) / 3_600_000.0, s.targetTemp, outside, StatsStore.model,
            Camp.need(s.chargerKm, car.battery, car.range), if (CLIMATE && s.batteryGuardEnabled) s.batteryLimit else null)
        val (color, title) = when (n.verdict) {
            Camp.Verdict.GOOD -> GREEN to R.string.w_good
            Camp.Verdict.TIGHT -> AMBER to R.string.w_tight
            Camp.Verdict.SHORT -> RED to R.string.w_short
            Camp.Verdict.GUARD -> RED to R.string.w_guard
        }
        val better = n.warmest?.let { ctx.getString(R.string.w_better, String.format(Locale.getDefault(), "%.1f°", it)) }
        val now = ctx.getString(R.string.w_now, car.battery, Widgets.stamp(ctx, car.at), outside.roundToInt())
        show("≈ ${n.end.roundToInt()} %", color, ctx.getString(title), better ?: now.replace("-", "−"), time)
    }
}

class WeatherWidget : InfoWidget() {
    /** The forecast is fetched here too (at most every other hour), so it is right without opening the app. */
    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        super.onUpdate(ctx, mgr, ids)
        val app = ctx.applicationContext
        val done = goAsync()
        CoroutineScope(Dispatchers.Default).launch {
            try { withTimeoutOrNull(9_000) { Weather.refresh() }; refresh(app) } finally { done.finish() }
        }
    }

    override fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_weather).apply {
        val w = Weather.value; val now = System.currentTimeMillis()
        val (from, to) = Widgets.dark(now)
        val low = if (SettingsStore.value.weatherEnabled) w.min(from, to) else null
        setOnClickPendingIntent(R.id.w_root, Widgets.open(ctx, 83, if (low == null) 4 else 0))
        setViewVisibility(R.id.w_credit, if (low == null) View.GONE else View.VISIBLE)
        if (low == null) {
            setTextViewText(R.id.w_time, ""); setTextViewText(R.id.w_big, "–°")
            setTextViewText(R.id.w_a, ctx.getString(if (SettingsStore.value.weatherEnabled) R.string.w_no_weather else R.string.w_weather_off))
            setTextViewText(R.id.w_b, ""); setTextViewText(R.id.w_line, "")
            return@apply
        }
        val hours = w.times.indices.filter { w.times[it] in from..to }
        setTextViewText(R.id.w_time, w.place)
        setTextViewText(R.id.w_big, "${low.roundToInt()}°".replace('-', '−'))
        setTextColor(R.id.w_big, if (low <= 0) AMBER else TEXT)
        setTextViewText(R.id.w_a, hours.mapNotNull { w.rain.getOrNull(it) }.maxOrNull()?.let { ctx.getString(R.string.w_rain, it) } ?: "")
        setTextViewText(R.id.w_b, hours.mapNotNull { w.gusts.getOrNull(it) }.maxOrNull()?.let { ctx.getString(R.string.w_gusts, it.roundToInt()) } ?: "")
        val lat = w.lat; val lon = w.lon
        setTextViewText(R.id.w_line, if (lat == null || lon == null) "" else {
            val up = Sky.sunHeight(lat, lon, now) > -0.83
            Sky.sunAt(lat, lon, now, -0.83, down = up)?.let { ctx.getString(if (up) R.string.sun_set else R.string.sun_rise, fmtTime(it)) } ?: ""
        })
    }
}

class PackWidget : InfoWidget() {
    /** Tapping a thing on the widget packs it. */
    override fun onReceive(ctx: Context, intent: Intent) {
        if (intent.action != ACTION_PACK) return super.onReceive(ctx, intent)
        val key = intent.getStringExtra(KEY) ?: return
        PackStore.update { l -> val i = l.indexOfFirst { !it.packed && key(it) == key }; if (i < 0) l else l.toMutableList().also { it[i] = it[i].copy(packed = true) } }
        refresh(ctx)
    }

    override fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_pack).apply {
        val all = PackStore.flow.value; val left = all.filter { !it.packed }
        setTextViewText(R.id.w_time, "${all.size - left.size} / ${all.size}")
        setProgressBar(R.id.w_bar, all.size.coerceAtLeast(1), all.size - left.size, false)
        setViewVisibility(R.id.w_title, if (left.isEmpty()) View.VISIBLE else View.GONE)
        setTextViewText(R.id.w_title, ctx.getString(if (all.isEmpty()) R.string.w_pack_none else R.string.w_pack_done))
        listOf(R.id.w_item1, R.id.w_item2, R.id.w_item3).forEachIndexed { n, view ->
            val item = left.getOrNull(n)
            // Kept invisible, not gone, so the rows don't move under a finger.
            setViewVisibility(view, if (item != null) View.VISIBLE else if (left.isEmpty()) View.GONE else View.INVISIBLE)
            if (item != null) {
                val name = PackStore.builtIn[item.id]?.let { ctx.getString(it.second) } ?: item.name
                setTextViewText(view, name)
                setContentDescription(view, ctx.getString(R.string.w_pack_tap, name))
                setOnClickPendingIntent(view, PendingIntent.getBroadcast(ctx, 90 + n,
                    Intent(ctx, PackWidget::class.java).setAction(ACTION_PACK).putExtra(KEY, key(item)),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
            }
        }
        setOnClickPendingIntent(R.id.w_root, Widgets.open(ctx, 84, 2))
    }

    private companion object {
        const val ACTION_PACK = "dk.buzzklima.app.PACK"
        const val KEY = "key"
        fun key(i: PackItem) = i.id + "|" + i.name
    }
}

class SpotWidget : InfoWidget() {
    override fun views(ctx: Context) = RemoteViews(ctx.packageName, R.layout.widget_spot).apply {
        val spot = SpotStore.flow.value.maxByOrNull { it.at }
        val open = Widgets.open(ctx, 85, 1)
        setOnClickPendingIntent(R.id.w_root, open)
        setTextViewText(R.id.w_title, spot?.name ?: ctx.getString(R.string.w_spot_none))
        setTextViewText(R.id.w_a, spot?.let { if (it.stars > 0) "★".repeat(it.stars) else it.note } ?: "")
        setViewVisibility(R.id.w_a, if (spot == null || (spot.stars == 0 && spot.note.isBlank())) View.GONE else View.VISIBLE)
        setTextViewText(R.id.w_action, ctx.getString(if (spot == null) R.string.w_spot_save else R.string.w_drive))
        setOnClickPendingIntent(R.id.w_action, if (spot == null) open else Widgets.activity(ctx, 86, Intent(Intent.ACTION_VIEW,
            Uri.parse(String.format(Locale.ROOT, "geo:%.5f,%.5f?q=%.5f,%.5f(%s)", spot.lat, spot.lon, spot.lat, spot.lon, Uri.encode(spot.name))))))
    }
}
