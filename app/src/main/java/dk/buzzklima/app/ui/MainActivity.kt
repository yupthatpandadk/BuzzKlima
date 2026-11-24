package dk.buzzklima.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dk.buzzklima.app.R
import dk.buzzklima.app.automation.VwAccessibilityService
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.theme.BuzzTheme
import dk.buzzklima.app.ui.theme.C

class MainActivity : ComponentActivity() {

    /** Bumped on every resume so permission states are re-checked after visiting system settings. */
    private val resumeTick = mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        // Find the Volkswagen app automatically, unless the user picked one by hand.
        // (Also corrects earlier builds that auto-picked "MinVolkswagen" instead of "Volkswagen".)
        if (!SettingsStore.value.vwPackageManual) {
            Readiness.autoDetect(this)?.let { pkg ->
                if (pkg != SettingsStore.value.vwPackage) SettingsStore.update { it.copy(vwPackage = pkg) }
            }
        }
        setContent {
            BuzzTheme {
                var tab by rememberSaveable { mutableIntStateOf(0) }
                val tick = resumeTick.intValue
                val settings by dk.buzzklima.app.data.SettingsStore.flow.collectAsState()
                val session by dk.buzzklima.app.data.SessionStore.flow.collectAsState()
                val ready = rememberReady(settings.vwPackage)
                // Setup gate: until every step is done, only the setup screen is shown
                // (never while a session is running, so it can always be seen and stopped).
                if (!ready.setupDone && !session.active) {
                    Scaffold(containerColor = C.Bg) { pad -> Box(Modifier.fillMaxSize().padding(pad)) { SetupGate(tick) } }
                    return@BuzzTheme
                }
                Scaffold(
                    containerColor = C.Bg,
                    bottomBar = {
                        NavigationBar(containerColor = C.Card) {
                            val colors = NavigationBarItemDefaults.colors(
                                selectedIconColor = C.Accent, selectedTextColor = C.Accent,
                                indicatorColor = C.Accent.copy(alpha = 0.12f),
                                unselectedIconColor = C.Muted, unselectedTextColor = C.Muted,
                            )
                            NavigationBarItem(tab == 0, { tab = 0 }, { Icon(Icons.Filled.Home, null) },
                                label = { Text(stringResource(R.string.tab_camper)) }, colors = colors)
                            NavigationBarItem(tab == 1, { tab = 1 }, { Icon(Icons.Filled.Settings, null) },
                                label = { Text(stringResource(R.string.tab_settings)) }, colors = colors)
                            NavigationBarItem(tab == 2, { tab = 2 }, { Icon(Icons.Filled.DateRange, null) },
                                label = { Text(stringResource(R.string.tab_stats)) }, colors = colors)
                        }
                    },
                ) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        when (tab) {
                            0 -> HomeScreen(tick)
                            1 -> SettingsScreen(tick)
                            else -> StatsScreen()
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        VwAccessibilityService.instance?.restrictTo(SettingsStore.value.vwPackage)
    }
}
