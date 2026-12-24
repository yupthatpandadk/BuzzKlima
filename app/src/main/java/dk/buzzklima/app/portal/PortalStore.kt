package dk.buzzklima.app.portal

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import dk.buzzklima.app.data.CarStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.roundToInt

/**
 * Lite only: the battery level from Volkswagen's EU Data Act portal. Read-only. The user signs in on
 * Volkswagen's own page; the password never passes through this app's code.
 */
@SuppressLint("StaticFieldLeak")   // application context
object PortalStore {
    /** status: "" not tried yet, ok, auth, norequest, novehicle, nodata (no files), nolevel (files without it), throttled, network, portal */
    data class State(
        val signedIn: Boolean = false,
        val status: String = "",
        val checkedAt: Long = 0,
        val busy: Boolean = false,
        val readAt: Long = 0,                        // when the car sent the newest battery level, 0 = never
        val cars: Map<String, String> = emptyMap(),  // vin to name
        val vin: String = "",
        val code: String = "",                       // HTTP error from Volkswagen, for "portal"
    )

    private const val EVERY = 10 * 60_000L
    private val SETTING_UP = setOf("norequest", "novehicle", "nodata", "nolevel")
    private lateinit var ctx: Context
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private val _flow = MutableStateFlow(State())
    val flow: StateFlow<State> get() = _flow

    fun init(c: Context) { ctx = c.applicationContext; reload(false) }

    private fun reload(busy: Boolean) {
        val s = Store(ctx)
        val snap = s.json("snap"); val conn = s.json("conn")
        val vins = snap.optJSONObject("vins")
        _flow.value = State(
            signedIn = s.get("session", null) != null,
            status = conn.optString("status"), checkedAt = conn.optLong("at"), busy = busy,
            readAt = if (snap.has("soc")) snap.optLong("socAt") else 0,
            cars = vins?.keys()?.asSequence()?.associateWith { vins.optString(it) } ?: emptyMap(),
            vin = snap.optString("vin"),
            code = Regex("error (\\d{3})").find(conn.optString("msg"))?.groupValues?.get(1).orEmpty(),
        )
    }

    /** Whether it is time to ask again. A refused sign-in is never retried without the user. */
    internal fun due(st: State, now: Long, opened: Boolean): Boolean = when {
        !st.signedIn || st.busy || st.status == "auth" -> false
        st.status.isEmpty() || st.checkedAt > now -> true
        opened && st.status in SETTING_UP -> now - st.checkedAt > 20_000
        else -> now - st.checkedAt >= EVERY
    }

    /** Called often while the app is open; asks Volkswagen at most every ten minutes. */
    fun refresh(opened: Boolean) {
        reload(_flow.value.busy)      // the sign-in page may just have saved a session
        if (due(_flow.value, System.currentTimeMillis(), opened)) fetch()
    }

    fun fetch() {
        if (_flow.value.busy || !_flow.value.signedIn) return
        _flow.value = _flow.value.copy(busy = true)
        scope.launch {
            try { withContext(Dispatchers.IO) { Session.fetch(ctx) }; apply() } finally { reload(false) }
        }
    }

    /** Passes a new reading on. The same reading is never used twice, so it can't undo a level typed in later. */
    private fun apply() {
        val s = Store(ctx)
        if (s.get("session", null) == null) return
        val snap = s.json("snap")
        val at = snap.optLong("socAt")
        if (!snap.has("soc") || at <= (s.get("applied", "0").toLongOrNull() ?: 0)) return
        CarStore.update(
            snap.optDouble("soc").roundToInt(), snap.optInt("range", -1),
            if (snap.has("outside")) snap.optDouble("outside") else null, null, at = at,
        )
        s.put("applied", at.toString())
    }

    fun pickCar(vin: String) {
        if (_flow.value.busy) return
        val s = Store(ctx)
        val snap = s.json("snap").put("vin", vin)
        listOf("id", "last", "soc", "socAt", "range", "outside", "files", "empty", "read", "names").forEach { snap.remove(it) }
        s.put("snap", snap.toString()); s.remove("conn", "applied")
        reload(false); fetch()
    }

    fun signOut() { Session.signOut(ctx); reload(false) }

    fun open(c: Context, portal: Boolean) =
        c.startActivity(Intent(c, LoginActivity::class.java).putExtra("portal", portal))

    /** Steps and errors, without password, address details or car number. */
    fun report(): String {
        val s = Store(ctx); val conn = s.json("conn")
        return "Buzz Klima Lite " + dk.buzzklima.app.data.Updates.installedName(ctx) + ", Android " + android.os.Build.VERSION.RELEASE +
            "\nstatus: " + conn.optString("status", "-") + " " + conn.optString("msg") +
            "\nrenewal: " + s.get("renew", "-") + ", cars: " + _flow.value.cars.size +
            s.json("snap").let { "\nfiles: " + it.optInt("files") + ", empty: " + it.optInt("empty") + ", read: " + it.optInt("read") + ", level: " + it.has("soc") + "\nfields: " + it.optString("names", "-") } + "\n\n" + s.get("trace", "")
    }
}
