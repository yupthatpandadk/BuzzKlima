package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

enum class Phase { IDLE, WAITING, RUNNING, RESTARTING, PROBLEM, FINISHED }

/**
 * The live camper session. Persisted after every change so a killed process
 * or a phone reboot can pick up where it left off (and warn the user).
 */
data class SessionState(
    val active: Boolean = false,
    val phase: Phase = Phase.IDLE,
    val startAt: Long = 0,
    val endAt: Long = 0,
    val nextTickAt: Long = 0,
    val lastConfirmedStartAt: Long = 0,
    val restarts: Int = 0,
    val failures: Int = 0,
    val consecutiveFailures: Int = 0,
    val startBattery: Int = -1,
    val lastBattery: Int = -1,
    val lastRange: Int = -1,
    val currentTarget: Double = 21.0,
    val outsideTemp: Double = 5.0,
    val message: String = "",
    val stopReason: String = "",
    val test: Boolean = false,          // one-hour rehearsal, see TestNight.kt
    val endedAt: Long = 0,
    val summarySeen: Boolean = false,
    val warnedShort: Boolean = false,   // told that the battery won't last the night
) {
    fun toJson(): String = JSONObject().apply {
        put("active", active); put("phase", phase.name); put("startAt", startAt); put("endAt", endAt)
        put("nextTickAt", nextTickAt); put("lastConfirmedStartAt", lastConfirmedStartAt)
        put("restarts", restarts); put("failures", failures); put("consecutiveFailures", consecutiveFailures)
        put("startBattery", startBattery); put("lastBattery", lastBattery); put("lastRange", lastRange)
        put("currentTarget", currentTarget); put("outsideTemp", outsideTemp)
        put("message", message); put("stopReason", stopReason)
        put("test", test); put("endedAt", endedAt); put("summarySeen", summarySeen); put("warnedShort", warnedShort)
    }.toString()

    companion object {
        fun fromJson(s: String?): SessionState {
            if (s.isNullOrBlank()) return SessionState()
            return try {
                val o = JSONObject(s)
                SessionState(
                    active = o.optBoolean("active"),
                    phase = runCatching { Phase.valueOf(o.optString("phase")) }.getOrDefault(Phase.IDLE),
                    startAt = o.optLong("startAt"), endAt = o.optLong("endAt"),
                    nextTickAt = o.optLong("nextTickAt"),
                    lastConfirmedStartAt = o.optLong("lastConfirmedStartAt"),
                    restarts = o.optInt("restarts"), failures = o.optInt("failures"),
                    consecutiveFailures = o.optInt("consecutiveFailures"),
                    startBattery = o.optInt("startBattery", -1), lastBattery = o.optInt("lastBattery", -1),
                    lastRange = o.optInt("lastRange", -1),
                    currentTarget = o.optDouble("currentTarget", 21.0),
                    outsideTemp = o.optDouble("outsideTemp", 5.0),
                    message = o.optString("message"), stopReason = o.optString("stopReason"),
                    test = o.optBoolean("test"), endedAt = o.optLong("endedAt"),
                    summarySeen = o.optBoolean("summarySeen"), warnedShort = o.optBoolean("warnedShort"),
                )
            } catch (e: Exception) { SessionState() }
        }
    }
}

object SessionStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow(SessionState())
    val flow: StateFlow<SessionState> get() = _flow
    val value: SessionState get() = _flow.value

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("session", Context.MODE_PRIVATE)
        _flow.value = SessionState.fromJson(prefs.getString("state", null))
    }

    /** Called after every change (refreshes the widget and the quick-settings tile). */
    var listener: (() -> Unit)? = null

    @Synchronized
    fun update(block: (SessionState) -> SessionState): SessionState {
        val s = block(_flow.value)
        _flow.value = s
        prefs.edit().putString("state", s.toJson()).commit()   // commit: must survive a crash
        try { listener?.invoke() } catch (_: Exception) {}
        return s
    }
}
