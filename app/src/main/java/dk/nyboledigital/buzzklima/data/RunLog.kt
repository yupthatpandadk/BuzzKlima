package dk.nyboledigital.buzzklima.data

import android.content.Context
import android.util.Log
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Short local log, shown in Settings → "Log" so testers can report what happened. */
object RunLog {
    private lateinit var file: File
    private val fmt = SimpleDateFormat("dd/MM HH:mm:ss", Locale.ROOT)
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> get() = _lines

    fun init(ctx: Context) {
        file = File(ctx.filesDir, "log.txt")
        _lines.value = runCatching { file.readLines().takeLast(300) }.getOrDefault(emptyList())
    }

    @Synchronized
    fun add(msg: String) {
        Log.i("BuzzKlima", msg)
        val line = "${fmt.format(Date())}  $msg"
        val l = (_lines.value + line).takeLast(300)
        _lines.value = l
        runCatching { file.writeText(l.joinToString("\n")) }
    }

    @Synchronized
    fun clear() { _lines.value = emptyList(); runCatching { file.delete() } }
}
