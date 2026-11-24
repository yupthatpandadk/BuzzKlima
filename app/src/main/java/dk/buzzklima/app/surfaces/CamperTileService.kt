package dk.buzzklima.app.surfaces

import android.app.PendingIntent
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import dk.buzzklima.app.R
import dk.buzzklima.app.data.Phase
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.ui.MainActivity
import dk.buzzklima.app.ui.NightActivity
import dk.buzzklima.app.ui.fmtTime

/**
 * Quick-settings tile (swipe down from the top).
 * Off → tap starts camper mode and opens the night screen (or opens the app if setup,
 * times or animal mode need a look). On → tap opens the night screen and asks to stop.
 */
class CamperTileService : TileService() {

    companion object {
        fun refresh(ctx: Context) {
            try { requestListeningState(ctx, ComponentName(ctx, CamperTileService::class.java)) } catch (_: Exception) {}
        }
    }

    override fun onStartListening() { update() }

    private fun update() {
        val tile = qsTile ?: return
        val st = SessionStore.value
        tile.icon = Icon.createWithResource(this, R.drawable.ic_moon)
        tile.label = getString(R.string.tile_label)
        tile.state = if (st.active) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        val sub = when {
            !st.active -> getString(R.string.tile_off)
            st.phase == Phase.WAITING -> getString(R.string.tile_waiting, fmtTime(st.startAt))
            st.phase == Phase.PROBLEM -> getString(R.string.chip_problem)
            st.nextTickAt > 0 -> getString(R.string.tile_next, fmtTime(st.nextTickAt))
            else -> getString(R.string.chip_running)
        }
        if (Build.VERSION.SDK_INT >= 29) tile.subtitle = sub
        tile.contentDescription = getString(R.string.tile_label) + ", " + sub
        tile.updateTile()
    }

    override fun onClick() {
        val active = SessionStore.value.active
        val intent = when {
            active -> Intent(this, NightActivity::class.java).putExtra(QuickStart.EXTRA, QuickStart.STOP)
            QuickStart.canStart(this) -> Intent(this, NightActivity::class.java).putExtra(QuickStart.EXTRA, QuickStart.START)
            else -> Intent(this, MainActivity::class.java)
        }.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        open(intent)
    }

    /** The app starts camper mode itself once it is on screen (Android only allows that from the foreground). */
    private fun open(intent: Intent) {
        if (Build.VERSION.SDK_INT >= 34) {
            val pi = PendingIntent.getActivity(this, 50, intent,
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            startActivityAndCollapse(pi)
        } else {
            @Suppress("DEPRECATION", "StartActivityAndCollapseDeprecated")
            startActivityAndCollapse(intent)
        }
    }
}
