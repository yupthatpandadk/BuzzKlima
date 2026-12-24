package dk.buzzklima.app.data

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONObject

/** Outcome of the one-hour rehearsal: one start and two restarts in the VW app. */
data class TestResult(val at: Long, val starts: Int, val failures: Int, val batteryRead: Boolean, val reason: String) {
    val passed: Boolean get() = starts >= STARTS

    companion object {
        const val STARTS = 3
        /** Room for three rounds at the longest interval, with a few retries. */
        const val MAX_MS = 80 * 60_000L
    }
}

object TestStore {
    private lateinit var prefs: SharedPreferences
    private val _flow = MutableStateFlow<TestResult?>(null)
    val flow: StateFlow<TestResult?> get() = _flow

    fun init(ctx: Context) {
        prefs = ctx.getSharedPreferences("test", Context.MODE_PRIVATE)
        _flow.value = try {
            JSONObject(prefs.getString("last", null) ?: "").let { TestResult(it.getLong("at"), it.getInt("s"), it.getInt("f"), it.getBoolean("b"), it.optString("r")) }
        } catch (e: Exception) { null }
    }

    fun save(r: TestResult) {
        _flow.value = r
        prefs.edit().putString("last", JSONObject().put("at", r.at).put("s", r.starts).put("f", r.failures).put("b", r.batteryRead).put("r", r.reason).toString()).apply()
    }
}
