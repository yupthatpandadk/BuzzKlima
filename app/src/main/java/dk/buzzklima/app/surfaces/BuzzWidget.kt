package dk.buzzklima.app.surfaces

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.widget.RemoteViews
import dk.buzzklima.app.R
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.Phase
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.MainActivity
import dk.buzzklima.app.ui.NightActivity
import dk.buzzklima.app.ui.fmtTime

/** Home screen widget: status, the car's battery and range, next restart, and Start/Stop. */
class BuzzWidget : AppWidgetProvider() {

    override fun onUpdate(ctx: Context, mgr: AppWidgetManager, ids: IntArray) {
        mgr.updateAppWidget(ids, views(ctx))
    }

    companion object {
        fun refresh(ctx: Context) {
            try {
                val mgr = AppWidgetManager.getInstance(ctx)
                val ids = mgr.getAppWidgetIds(ComponentName(ctx, BuzzWidget::class.java))
                if (ids.isNotEmpty()) mgr.updateAppWidget(ids, views(ctx))
            } catch (_: Exception) {}
        }

        private fun pending(ctx: Context, code: Int, i: Intent) = PendingIntent.getActivity(
            ctx, code, i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )

        fun views(ctx: Context): RemoteViews {
            val st = SessionStore.value
            val car = CarStore.value
            val s = SettingsStore.value
            val v = RemoteViews(ctx.packageName, R.layout.widget_camper)

            v.setTextViewText(R.id.widget_title, s.carName)
            val (status, color) = when {
                !st.active -> ctx.getString(R.string.tile_off) to 0xFF8D9AB2.toInt()
                st.phase == Phase.PROBLEM -> ctx.getString(R.string.chip_problem) to 0xFFEE6A5F.toInt()
                st.phase == Phase.WAITING -> ctx.getString(R.string.tile_waiting, fmtTime(st.startAt)) to 0xFF8D9AB2.toInt()
                else -> ctx.getString(R.string.chip_running) to 0xFFF2A33A.toInt()
            }
            v.setTextViewText(R.id.widget_status, "● $status")
            v.setTextColor(R.id.widget_status, color)

            val battery = if (st.active && st.lastBattery >= 0) st.lastBattery else car.battery
            val range = if (st.active && st.lastRange >= 0) st.lastRange else car.range
            v.setTextViewText(R.id.widget_battery, if (battery >= 0) "$battery %" else "– %")
            v.setTextViewText(R.id.widget_range, if (range >= 0) "$range km" else "")

            val line = when {
                st.active && st.phase == Phase.PROBLEM -> st.message
                st.active && st.nextTickAt > 0 ->
                    ctx.getString(R.string.widget_next_end, fmtTime(st.nextTickAt), fmtTime(st.endAt))
                st.active -> ctx.getString(R.string.widget_ends, fmtTime(st.endAt))
                car.at > 0 -> ctx.getString(R.string.checked_at, fmtTime(car.at))
                else -> ctx.getString(R.string.not_checked)
            }
            v.setTextViewText(R.id.widget_line, line)

            // Tap anywhere: open the app (night screen while running).
            val open = if (st.active) Intent(ctx, NightActivity::class.java) else Intent(ctx, MainActivity::class.java)
            v.setOnClickPendingIntent(R.id.widget_root, pending(ctx, 60, open))

            // Action button: start (if everything is ready) / stop (asks first, on the night screen).
            if (st.active) {
                v.setTextViewText(R.id.widget_action, ctx.getString(R.string.stop_camper))
                v.setInt(R.id.widget_action, "setBackgroundResource", R.drawable.widget_btn_off)
                v.setTextColor(R.id.widget_action, 0xFFEE6A5F.toInt())
                v.setOnClickPendingIntent(R.id.widget_action, pending(ctx, 61,
                    Intent(ctx, NightActivity::class.java).putExtra(QuickStart.EXTRA, QuickStart.STOP)))
            } else {
                v.setTextViewText(R.id.widget_action, ctx.getString(R.string.start_camper))
                v.setInt(R.id.widget_action, "setBackgroundResource", R.drawable.widget_btn)
                v.setTextColor(R.id.widget_action, 0xFF0D1524.toInt())
                val i = if (QuickStart.canStart(ctx))
                    Intent(ctx, NightActivity::class.java).putExtra(QuickStart.EXTRA, QuickStart.START)
                else Intent(ctx, MainActivity::class.java)
                v.setOnClickPendingIntent(R.id.widget_action, pending(ctx, 62, i))
            }
            return v
        }
    }
}
