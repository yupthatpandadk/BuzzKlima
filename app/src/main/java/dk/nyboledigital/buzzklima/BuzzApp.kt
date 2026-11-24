package dk.nyboledigital.buzzklima

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import dk.nyboledigital.buzzklima.data.CarStore
import dk.nyboledigital.buzzklima.data.RunLog
import dk.nyboledigital.buzzklima.data.Weather
import dk.nyboledigital.buzzklima.data.SessionStore
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.data.StatsStore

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
