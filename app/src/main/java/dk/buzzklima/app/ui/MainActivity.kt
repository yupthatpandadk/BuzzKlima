package dk.buzzklima.app.ui

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Place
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
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.BuildConfig
import dk.buzzklima.app.R
import dk.buzzklima.app.automation.VwAccessibilityService
import dk.buzzklima.app.data.SettingsStore
import dk.buzzklima.app.ui.theme.BuzzTheme
import dk.buzzklima.app.ui.theme.C

class MainActivity : ComponentActivity() {

    /** Bumped on every resume so permission states are re-checked after visiting system settings. */
    private val resumeTick = mutableIntStateOf(0)
    /** A tab asked for by a widget, or -1. */
    private val wantedTab = mutableIntStateOf(-1)

    companion object { const val TAB = "tab" }

    override fun onNewIntent(intent: android.content.Intent) {
        super.onNewIntent(intent)
        wantedTab.intValue = intent.getIntExtra(TAB, -1)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        if (savedInstanceState == null) wantedTab.intValue = intent.getIntExtra(TAB, -1)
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
                val wanted = wantedTab.intValue
                androidx.compose.runtime.LaunchedEffect(wanted) { if (wanted >= 0) { tab = wanted; wantedTab.intValue = -1 } }
                val tick = resumeTick.intValue
                val settings by dk.buzzklima.app.data.SettingsStore.flow.collectAsState()
                val session by dk.buzzklima.app.data.SessionStore.flow.collectAsState()
                val ready = rememberReady(settings.vwPackage)
                // Setup gate: until every step is done, only the setup screen is shown
                // (never while a session is running, so it can always be seen and stopped).
                if (BuildConfig.CLIMATE && !ready.setupDone && !session.active) {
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
                            // Statistics come from nights with climate control, so Lite has none.
                            listOfNotNull(
                                Triple(0, Icons.Filled.Home, R.string.tab_camper),
                                Triple(1, Icons.Filled.Place, R.string.tab_spot),
                                Triple(2, Icons.Filled.CheckCircle, R.string.tab_pack),
                                Triple(3, Icons.Filled.DateRange, R.string.tab_stats).takeIf { BuildConfig.CLIMATE },
                                Triple(4, Icons.Filled.Settings, R.string.tab_settings),
                            ).forEach { (i, icon, label) ->
                                NavigationBarItem(tab == i, { tab = i }, { Icon(icon, null) },
                                    label = { Text(stringResource(label), maxLines = 1, softWrap = false, fontSize = 11.sp) }, colors = colors)
                            }
                        }
                    },
                ) { pad ->
                    Box(Modifier.fillMaxSize().padding(pad)) {
                        when (tab) {
                            0 -> HomeScreen(tick)
                            1 -> SpotScreen()
                            2 -> PackScreen()
                            3 -> StatsScreen()
                            else -> SettingsScreen(tick)
                        }
                    }
                }
                ChargerMapOverlay()
                TripOverlay()
            }
        }
    }

    override fun onResume() {
        super.onResume()
        resumeTick.intValue++
        VwAccessibilityService.instance?.restrictTo(SettingsStore.value.vwPackage)
    }
}
