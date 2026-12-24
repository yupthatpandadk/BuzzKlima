package dk.buzzklima.app.data

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** A newer version published on GitHub. */
data class UpdateInfo(
    val versionCode: Long,
    val name: String,
    val notes: String,
    val apkUrl: String,
    val pageUrl: String,
)

/**
 * Checks the PUBLIC release repo on GitHub for a newer Buzz Klima.
 * Every build of the private code repo publishes its signed APK there as
 * a release tagged "build-<versionCode>" (see .github/workflows/build-apk.yml).
 * Nothing about the user or the car is sent — it is a plain read of a public page.
 */
object Updates {
    const val REPO = "yupthatpandadk/BuzzKlima-releases"
    const val PAGE = "https://github.com/$REPO/releases/latest"
    private const val MIN_INTERVAL_MS = 6 * 60 * 60_000L

    private val _flow = MutableStateFlow<UpdateInfo?>(null)
    val flow: StateFlow<UpdateInfo?> get() = _flow
    private var lastCheck = 0L

    fun installedCode(ctx: Context): Long =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).longVersionCode } catch (e: Exception) { 0 }

    fun installedName(ctx: Context): String =
        try { ctx.packageManager.getPackageInfo(ctx.packageName, 0).versionName ?: "" } catch (e: Exception) { "" }

    /** @return true if the check ran (whether or not an update was found). Never throws. */
    suspend fun check(ctx: Context, force: Boolean = false): Boolean {
        val now = System.currentTimeMillis()
        if (!force && now - lastCheck < MIN_INTERVAL_MS) return false
        lastCheck = now
        return try {
            val o = withContext(Dispatchers.IO) { get("https://api.github.com/repos/$REPO/releases/latest") }
            val tag = o.optString("tag_name")
            val code = Regex("(\\d+)$").find(tag)?.value?.toLongOrNull() ?: return true
            val assets = o.optJSONArray("assets")
            val apk = (0 until (assets?.length() ?: 0)).map { assets!!.getJSONObject(it) }
                .firstOrNull {
                    val n = it.optString("name")
                    n.endsWith(".apk", true) && n.contains("lite", true) == !dk.buzzklima.app.BuildConfig.CLIMATE
                }
                ?.optString("browser_download_url").orEmpty()
            _flow.value = if (code > installedCode(ctx) && apk.isNotBlank()) {
                UpdateInfo(
                    versionCode = code,
                    name = o.optString("name").ifBlank { tag },
                    notes = cleanNotes(o.optString("body")),
                    apkUrl = apk,
                    pageUrl = o.optString("html_url").ifBlank { PAGE },
                )
            } else null
            RunLog.add("Update check: latest $tag, installed ${installedCode(ctx)}")
            true
        } catch (e: Exception) {
            RunLog.add("Update check failed: ${e.message}")
            false
        }
    }

    /** Drop commit trailers so users only see the actual notes. */
    private fun cleanNotes(body: String) = body.lines()
        .filterNot { it.startsWith("Co-Authored-By:") || it.startsWith("Claude-Session:") || it.startsWith("Build ") }
        .joinToString("\n").trim()

    private fun get(url: String): JSONObject {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 8_000; c.readTimeout = 8_000
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "BuzzKlima-Android")
        try {
            if (c.responseCode != 200) throw IllegalStateException("HTTP ${c.responseCode}")
            return JSONObject(c.inputStream.bufferedReader().readText())
        } finally { c.disconnect() }
    }
}
