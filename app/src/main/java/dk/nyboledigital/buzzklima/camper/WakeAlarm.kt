package dk.nyboledigital.buzzklima.camper

import android.content.Context
import android.media.AudioAttributes
import android.media.Ringtone
import android.media.RingtoneManager
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Loud alarm + vibration on the ALARM audio stream, so it rings
 * even when the phone is on silent / do-not-disturb allows alarms.
 */
object WakeAlarm {
    private var ringtone: Ringtone? = null
    private var vibrator: Vibrator? = null
    private val _ringing = MutableStateFlow<String?>(null)
    /** The reason text while ringing, null when quiet. */
    val ringing: StateFlow<String?> get() = _ringing

    fun start(ctx: Context, reason: String) {
        if (_ringing.value != null) { _ringing.value = reason; return }
        _ringing.value = reason
        val uri = RingtoneManager.getDefaultUri(RingtoneManager.TYPE_ALARM)
            ?: RingtoneManager.getDefaultUri(RingtoneManager.TYPE_RINGTONE)
        ringtone = RingtoneManager.getRingtone(ctx, uri)?.apply {
            audioAttributes = AudioAttributes.Builder()
                .setUsage(AudioAttributes.USAGE_ALARM)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                .build()
            isLooping = true
            play()
        }
        val vib = if (Build.VERSION.SDK_INT >= 31) ctx.getSystemService(VibratorManager::class.java).defaultVibrator
        else @Suppress("DEPRECATION") ctx.getSystemService(Vibrator::class.java)
        vibrator = vib?.apply {
            vibrate(VibrationEffect.createWaveform(longArrayOf(0, 800, 400, 800, 400), 0))
        }
    }

    fun stop() {
        ringtone?.stop(); ringtone = null
        vibrator?.cancel(); vibrator = null
        _ringing.value = null
    }
}
