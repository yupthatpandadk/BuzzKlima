package dk.buzzklima.app.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.Backup
import dk.buzzklima.app.data.RunLog
import dk.buzzklima.app.data.SessionStore
import dk.buzzklima.app.ui.theme.C
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.time.LocalDate

/** Saving everything to a file the user chooses, and loading it again. */
@Composable
fun BackupPanel() {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    var status by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf(false) }
    fun work(failed: Int, block: () -> String) {
        busy = true; status = ctx.getString(R.string.backup_busy)
        scope.launch {
            status = try { withContext(Dispatchers.IO) { block() } } catch (e: Exception) { RunLog.add("Backup: ${e.message}"); ctx.getString(failed) }
            busy = false
        }
    }
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { uri ->
        if (uri != null) work(R.string.backup_save_failed) {
            // "wt": an older, longer file with the same name must not leave its end behind.
            ctx.contentResolver.openOutputStream(uri, "wt")!!.use { Backup.save(ctx, it) }
            ctx.getString(R.string.backup_saved)
        }
    }
    val load = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) work(R.string.backup_load_failed) {
            val (spots, trips) = ctx.contentResolver.openInputStream(uri)!!.use { Backup.load(ctx, it) }
            ctx.getString(R.string.backup_loaded, spots, trips)
        }
    }
    SectionCard {
        Hint(stringResource(R.string.backup_sub), Modifier.padding(bottom = 12.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlineButton(stringResource(R.string.backup_save), Modifier.weight(1f), C.Accent) { if (!busy) save.launch("BuzzKlima-${LocalDate.now()}.zip") }
            OutlineButton(stringResource(R.string.backup_load), Modifier.weight(1f)) {
                if (SessionStore.value.active) status = ctx.getString(R.string.backup_running) else if (!busy) load.launch(arrayOf("*/*"))
            }
        }
        Hint(status ?: stringResource(R.string.backup_load_sub), Modifier.padding(top = 10.dp), if (status == null) C.Muted else C.Text)
    }
}
