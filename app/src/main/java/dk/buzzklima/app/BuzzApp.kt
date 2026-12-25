package dk.buzzklima.app

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dk.buzzklima.app.data.CarStore
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.Weather
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.data.StatsStore

class BuzzApp : Application() {
    companion object {
        const val CH_CAMPER = "camper"
        const val CH_ALARM = "alarm"
        const val CH_INFO = "info"
    }

    override fun onCreate() {
        super.onCreate()
        SettingsStore.init(this)
        SessionStore.init(this)
        StatsStore.init(this)
        CarStore.init(this)
        Weather.init(this)
        RunLog.init(this)
        dk.buzzklima.app.data.PresetStore.init(this)
        dk.buzzklima.app.data.PackStore.init(this)
        dk.buzzklima.app.data.LeaveStore.init(this)
        dk.buzzklima.app.data.SpotStore.init(this)
        dk.buzzklima.app.data.TripStore.init(this)
        dk.buzzklima.app.data.TestStore.init(this)
        if (!BuildConfig.CLIMATE) dk.buzzklima.app.portal.PortalStore.init(this)
        val refresh = {
            dk.buzzklima.app.surfaces.BuzzWidget.refresh(this)
            dk.buzzklima.app.surfaces.CamperTileService.refresh(this)
        }
        SessionStore.listener = refresh
        CarStore.listener = refresh
        dk.buzzklima.app.surfaces.Widgets.follow(this)

        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CH_CAMPER, getString(R.string.ch_camper), NotificationManager.IMPORTANCE_LOW)
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_ALARM, getString(R.string.ch_alarm), NotificationManager.IMPORTANCE_HIGH).apply {
                setBypassDnd(true)
                // Sound + vibration are played by WakeAlarm on the alarm stream (looping),
                // so the notification itself stays silent to avoid a double sound.
                setSound(null, null)
                enableVibration(false)
            }
        )
        nm.createNotificationChannel(
            NotificationChannel(CH_INFO, getString(R.string.ch_info), NotificationManager.IMPORTANCE_DEFAULT)
        )
    }
}
