package dk.buzzklima.app.data

import android.content.Context
import android.graphics.BitmapFactory
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import dk.buzzklima.app.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.math.PI
import kotlin.math.asinh
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sinh
import kotlin.math.tan

/** Where the map looks: the centre as a fraction of the world map (0–1), and the zoom level. */
data class Camera(val x: Double, val y: Double, val zoom: Double) {
    /** Width of the whole world in pixels, when a map tile is [tile] pixels wide. */
    fun world(tile: Float) = tile * 2.0.pow(zoom)

    fun moved(dxPx: Float, dyPx: Float, tile: Float) = copy(x = clamp(x - dxPx / world(tile)), y = clamp(y - dyPx / world(tile)))

    /** Zoom by [factor] and keep the point ([fx], [fy]) pixels from the centre under the fingers. */
    fun zoomed(factor: Float, fx: Float, fy: Float, tile: Float): Camera {
        val z = (zoom + ln(factor.toDouble()) / ln(2.0)).coerceIn(MIN, MAX)
        val a = world(tile); val b = tile * 2.0.pow(z)
        return Camera(clamp(x + fx / a - fx / b), clamp(y + fy / a - fy / b), z)
    }

    /** What a screen of this size shows. */
    fun area(widthPx: Float, heightPx: Float, tile: Float): Area {
        val w = widthPx / 2 / world(tile); val h = heightPx / 2 / world(tile)
        return Area(copy(y = clamp(y + h)).lat, copy(x = clamp(x - w)).lon, copy(y = clamp(y - h)).lat, copy(x = clamp(x + w)).lon)
    }

    val lat: Double get() = atan(sinh(PI * (1 - 2 * y))) * 180 / PI
    val lon: Double get() = x * 360 - 180

    companion object {
        const val MIN = 5.0
        const val MAX = 20.5
        /** The server has no closer pictures than this; beyond it the last ones are enlarged. */
        const val MAX_TILE = 19
        private fun clamp(v: Double) = v.coerceIn(0.0, 1.0)
        fun x(lon: Double) = (lon + 180) / 360
        fun y(lat: Double) = (1 - asinh(tan(lat.coerceIn(-85.0, 85.0) * PI / 180)) / PI) / 2

        /** The closest view that shows every point, with room around the edge. */
        fun fit(points: List<Pair<Double, Double>>, widthPx: Float, heightPx: Float, tile: Float, padPx: Float): Camera {
            val xs = points.map { x(it.second) }; val ys = points.map { y(it.first) }
            val w = (widthPx - 2 * padPx).coerceAtLeast(1f); val h = (heightPx - 2 * padPx).coerceAtLeast(1f)
            val dx = (xs.max() - xs.min()).coerceAtLeast(1e-9); val dy = (ys.max() - ys.min()).coerceAtLeast(1e-9)
            val z = ln(minOf(w / (tile * dx), h / (tile * dy))) / ln(2.0)
            return Camera((xs.max() + xs.min()) / 2, (ys.max() + ys.min()) / 2, z.coerceIn(MIN, 15.0))
        }
    }
}

data class Tile(val z: Int, val x: Int, val y: Int)

/**
 * Map pictures from OpenStreetMap, following their tile usage policy
 * (https://operations.osmfoundation.org/policies/tiles/): the app says who it is, keeps every picture for
 * at least a week, asks "has it changed?" after that, loads only what is on screen, two at a time, and
 * offers no download for offline use. For many users, change [SERVER] to a paid or own server.
 */
object Tiles {
    private const val SERVER = "https://tile.openstreetmap.org"
    private const val KEEP_MS = 7 * 24 * 3_600_000L
    private const val MAX_FILES = 1500
    private val gate = Semaphore(2)
    private val memory = LruCache<Tile, ImageBitmap>(90)

    /** Which tiles cover a view, nearest the middle first. */
    fun visible(c: Camera, widthPx: Float, heightPx: Float, tile: Float): List<Tile> {
        val z = floor(c.zoom + 0.35).toInt().coerceIn(Camera.MIN.toInt(), Camera.MAX_TILE)
        val n = 1 shl z; val size = c.world(tile) / n
        val cx = c.x * n; val cy = c.y * n
        val rx = widthPx / 2 / size; val ry = heightPx / 2 / size
        return (floor(cy - ry).toInt()..floor(cy + ry).toInt()).flatMap { y -> (floor(cx - rx).toInt()..floor(cx + rx).toInt()).map { x -> Tile(z, x, y) } }
            .filter { it.x in 0 until n && it.y in 0 until n }
            .sortedBy { (it.x + .5 - cx).pow(2) + (it.y + .5 - cy).pow(2) }
    }

    fun ready(t: Tile): ImageBitmap? = memory.get(t)
    fun put(t: Tile, b: ImageBitmap) { memory.put(t, b) }

    /** From memory, the phone's cache or the server. Null when there is no picture to show. */
    suspend fun load(ctx: Context, t: Tile): ImageBitmap? {
        ready(t)?.let { return it }
        return withContext(Dispatchers.IO) {
            val f = File(ctx.cacheDir, "tiles/${t.z}_${t.x}_${t.y}.png")
            if (!f.exists() || System.currentTimeMillis() - f.lastModified() > KEEP_MS) gate.withPermit { download(t, f) }
            if (!f.exists()) null else BitmapFactory.decodeFile(f.path)?.asImageBitmap()?.also { put(t, it) }
        }
    }

    private fun download(t: Tile, f: File) {
        val etag = File(f.path + ".etag")
        try {
            val c = URL("$SERVER/${t.z}/${t.x}/${t.y}.png").openConnection() as HttpURLConnection
            c.connectTimeout = 8_000; c.readTimeout = 12_000
            c.setRequestProperty("User-Agent", "BuzzKlima/${BuildConfig.VERSION_NAME} (Android; +https://github.com/yupthatpandadk/BuzzKlima-releases)")
            if (f.exists() && etag.exists()) c.setRequestProperty("If-None-Match", etag.readText())
            try {
                when (c.responseCode) {
                    304 -> f.setLastModified(System.currentTimeMillis())
                    200 -> {
                        f.parentFile?.mkdirs()
                        val tmp = File(f.path + ".tmp")
                        c.inputStream.use { i -> tmp.outputStream().use { i.copyTo(it) } }
                        tmp.renameTo(f)
                        c.getHeaderField("ETag")?.let { etag.writeText(it) } ?: etag.delete()
                    }
                    else -> RunLog.add("Map picture: HTTP ${c.responseCode}")
                }
            } finally { c.disconnect() }
        } catch (_: java.io.IOException) { /* no signal: an old picture is better than none */ }
    }

    /** Keeps the cache at a sensible size; called when the map is opened. */
    suspend fun trim(ctx: Context) = withContext(Dispatchers.IO) {
        val all = File(ctx.cacheDir, "tiles").listFiles { x -> x.name.endsWith(".png") } ?: return@withContext
        if (all.size > MAX_FILES) all.sortedBy { it.lastModified() }.take(all.size - MAX_FILES * 3 / 4).forEach { it.delete(); File(it.path + ".etag").delete() }
    }
}
