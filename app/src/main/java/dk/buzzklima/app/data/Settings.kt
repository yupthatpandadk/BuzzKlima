package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/** All user settings. Stored only on the phone (SharedPreferences). */
data class Settings(
    val carName: String = "Camper",
    val vwPackage: String = "",
    val vwPackageManual: Boolean = false,   // true = picked by the user, never auto-changed
    val targetTemp: Double = 21.0,
    val startLater: Boolean = false,
    val laterHour: Int = 0,
    val laterMinute: Int = 30,
    val endHour: Int = 7,
    val endMinute: Int = 0,
    val laterDate: Long = -1,   // chosen day (LocalDate.toEpochDay), -1 = next time it is that clock time
    val endDate: Long = -1,
    val intervalMin: Int = 28,
    val nightTempEnabled: Boolean = true,
    val nightDrop: Int = 1,               // 1, 2 or 3 degrees
    val batteryGuardEnabled: Boolean = true,
    val batteryLimit: Int = 30,           // never below MIN_BATTERY_LIMIT
    val animalMode: Boolean = false,
    val animalModeAccepted: Boolean = false,
    val wakeAlarm: Boolean = true,
    val wakeAlarmDelayMin: Int = 15,
    val nightBrightness: Int = 5,         // 1, 5 or 10 %
    val autoDimAtNight: Boolean = true,
    val syncTemperature: Boolean = true,
    val outsideTemp: Double = 5.0,
    val weatherEnabled: Boolean = true,
    val weatherPlace: String = "",       // blank = use the town shown in the VW app
    val chargerKm: Int = 40,              // usual drive to a charger
    val eveningCheck: Boolean = false,    // warn at 18:00 when the night looks too cold
    val longVan: Boolean = false,
    val levelX: Double = 0.0,             // tilt reading that counts as level
    val levelY: Double = 0.0,
    val labelsStart: String = DEFAULT_START,
    val labelsStop: String = DEFAULT_STOP,
    val labelsEntry: String = DEFAULT_ENTRY,
    val labelsNever: String = DEFAULT_NEVER,
) {
    companion object {
        const val MIN_TEMP = 16.0
        const val MAX_TEMP = 29.5
        /** VW switches climate off by itself at about 20 %, so the guard can't go lower. */
        const val MIN_BATTERY_LIMIT = 20
        const val MIN_INTERVAL = 20
        const val MAX_INTERVAL = 29

        const val DEFAULT_START =
            "Start klimatisering, Start klima, Start, Tænd, Start climate control, Start climate, Turn on, Klimatisierung starten, Starten, Einschalten"
        const val DEFAULT_STOP =
            "Stop klimatisering, Stop klima, Stop, Sluk, Stop climate control, Stop climate, Turn off, Klimatisierung stoppen, Stoppen, Ausschalten"
        const val DEFAULT_ENTRY =
            "Klimaregulering, Klimatisering, Klima, Climate control, Climatisation, Air conditioning, Klimatisierung"
        /** Default from v1.0 — upgraded automatically on load. */
        const val OLD_DEFAULT_ENTRY =
            "Klimatisering, Klima, Climate control, Climatisation, Air conditioning, Klimatisierung"
        /** Buttons containing these words are NEVER pressed (e.g. charging, locking). */
        const val DEFAULT_NEVER =
            "opladning, lade, charging, charge, laden, lås, lock, verriegeln, horn, lys, lights, licht, departure, afgang, abfahrt"
    }
}

fun String.labels(): List<String> = split(',').map { it.trim() }.filter { it.isNotEmpty() }

object SettingsStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow(Settings())
    val flow: StateFlow<Settings> get() = _flow
    val value: Settings get() = _flow.value

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("settings", Context.MODE_PRIVATE)
        _flow.value = load()
    }

    fun update(block: (Settings) -> Settings) {
        val s = sanitize(block(_flow.value))
        _flow.value = s
        save(s)
    }

    /** Hard safety limits: whatever the UI sends, values stay within sane bounds. */
    private fun sanitize(s: Settings) = s.copy(
        targetTemp = (Math.round(s.targetTemp * 2) / 2.0).coerceIn(Settings.MIN_TEMP, Settings.MAX_TEMP),
        batteryLimit = s.batteryLimit.coerceIn(Settings.MIN_BATTERY_LIMIT, 90),
        intervalMin = s.intervalMin.coerceIn(Settings.MIN_INTERVAL, Settings.MAX_INTERVAL),
        nightDrop = s.nightDrop.coerceIn(1, 3),
        nightBrightness = s.nightBrightness.coerceIn(1, 100),
        wakeAlarmDelayMin = s.wakeAlarmDelayMin.coerceIn(2, 30),
        endHour = s.endHour.coerceIn(0, 23), endMinute = s.endMinute.coerceIn(0, 59),
        laterHour = s.laterHour.coerceIn(0, 23), laterMinute = s.laterMinute.coerceIn(0, 59),
        outsideTemp = s.outsideTemp.coerceIn(-30.0, 45.0),
        chargerKm = s.chargerKm.coerceIn(0, 200),
        // Animal mode always forces the wake alarm on.
        wakeAlarm = s.wakeAlarm || s.animalMode,
    )

    private fun load(): Settings {
        val d = Settings()
        return sanitize(
            Settings(
                carName = prefs.getString("carName", d.carName) ?: d.carName,
                vwPackage = prefs.getString("vwPackage", d.vwPackage) ?: "",
                vwPackageManual = prefs.getBoolean("vwPackageManual", false),
                targetTemp = prefs.getFloat("targetTemp", d.targetTemp.toFloat()).toDouble(),
                startLater = prefs.getBoolean("startLater", d.startLater),
                laterHour = prefs.getInt("laterHour", d.laterHour),
                laterMinute = prefs.getInt("laterMinute", d.laterMinute),
                endHour = prefs.getInt("endHour", d.endHour),
                endMinute = prefs.getInt("endMinute", d.endMinute),
                laterDate = prefs.getLong("laterDate", -1),
                endDate = prefs.getLong("endDate", -1),
                intervalMin = prefs.getInt("intervalMin", d.intervalMin),
                nightTempEnabled = prefs.getBoolean("nightTempEnabled", d.nightTempEnabled),
                nightDrop = prefs.getInt("nightDrop", d.nightDrop),
                batteryGuardEnabled = prefs.getBoolean("batteryGuardEnabled", d.batteryGuardEnabled),
                batteryLimit = prefs.getInt("batteryLimit", d.batteryLimit),
                animalMode = prefs.getBoolean("animalMode", d.animalMode),
                animalModeAccepted = prefs.getBoolean("animalModeAccepted", d.animalModeAccepted),
                wakeAlarm = prefs.getBoolean("wakeAlarm", d.wakeAlarm),
                wakeAlarmDelayMin = prefs.getInt("wakeAlarmDelayMin", d.wakeAlarmDelayMin),
                nightBrightness = prefs.getInt("nightBrightness", d.nightBrightness),
                autoDimAtNight = prefs.getBoolean("autoDimAtNight", d.autoDimAtNight),
                syncTemperature = prefs.getBoolean("syncTemperature", d.syncTemperature),
                outsideTemp = prefs.getFloat("outsideTemp", d.outsideTemp.toFloat()).toDouble(),
                weatherEnabled = prefs.getBoolean("weatherEnabled", d.weatherEnabled),
                weatherPlace = prefs.getString("weatherPlace", d.weatherPlace) ?: "",
                chargerKm = prefs.getInt("chargerKm", d.chargerKm),
                eveningCheck = prefs.getBoolean("eveningCheck", d.eveningCheck),
                longVan = prefs.getBoolean("longVan", d.longVan),
                levelX = prefs.getFloat("levelX", 0f).toDouble(),
                levelY = prefs.getFloat("levelY", 0f).toDouble(),
                labelsStart = prefs.getString("labelsStart", d.labelsStart) ?: d.labelsStart,
                labelsStop = prefs.getString("labelsStop", d.labelsStop) ?: d.labelsStop,
                labelsEntry = (prefs.getString("labelsEntry", d.labelsEntry) ?: d.labelsEntry)
                    .let { if (it == Settings.OLD_DEFAULT_ENTRY) Settings.DEFAULT_ENTRY else it },
                labelsNever = prefs.getString("labelsNever", d.labelsNever) ?: d.labelsNever,
            )
        )
    }

    private fun save(s: Settings) {
        prefs.edit()
            .putString("carName", s.carName)
            .putString("vwPackage", s.vwPackage)
            .putBoolean("vwPackageManual", s.vwPackageManual)
            .putFloat("targetTemp", s.targetTemp.toFloat())
            .putBoolean("startLater", s.startLater)
            .putInt("laterHour", s.laterHour)
            .putInt("laterMinute", s.laterMinute)
            .putInt("endHour", s.endHour)
            .putInt("endMinute", s.endMinute)
            .putLong("laterDate", s.laterDate)
            .putLong("endDate", s.endDate)
            .putInt("intervalMin", s.intervalMin)
            .putBoolean("nightTempEnabled", s.nightTempEnabled)
            .putInt("nightDrop", s.nightDrop)
            .putBoolean("batteryGuardEnabled", s.batteryGuardEnabled)
            .putInt("batteryLimit", s.batteryLimit)
            .putBoolean("animalMode", s.animalMode)
            .putBoolean("animalModeAccepted", s.animalModeAccepted)
            .putBoolean("wakeAlarm", s.wakeAlarm)
            .putInt("wakeAlarmDelayMin", s.wakeAlarmDelayMin)
            .putInt("nightBrightness", s.nightBrightness)
            .putBoolean("autoDimAtNight", s.autoDimAtNight)
            .putBoolean("syncTemperature", s.syncTemperature)
            .putFloat("outsideTemp", s.outsideTemp.toFloat())
            .putBoolean("weatherEnabled", s.weatherEnabled)
            .putString("weatherPlace", s.weatherPlace)
            .putInt("chargerKm", s.chargerKm)
            .putBoolean("eveningCheck", s.eveningCheck)
            .putBoolean("longVan", s.longVan)
            .putFloat("levelX", s.levelX.toFloat())
            .putFloat("levelY", s.levelY.toFloat())
            .putString("labelsStart", s.labelsStart)
            .putString("labelsStop", s.labelsStop)
            .putString("labelsEntry", s.labelsEntry)
            .putString("labelsNever", s.labelsNever)
            .apply()
    }
}
