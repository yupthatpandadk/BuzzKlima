package dk.nyboledigital.buzzklima.ui

import android.content.Intent
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.nyboledigital.buzzklima.R
import dk.nyboledigital.buzzklima.camper.CamperService
import dk.nyboledigital.buzzklima.camper.WakeAlarm
import dk.nyboledigital.buzzklima.data.SessionStore
import dk.nyboledigital.buzzklima.data.SettingsStore
import dk.nyboledigital.buzzklima.ui.theme.BuzzTheme
import dk.nyboledigital.buzzklima.ui.theme.C

/** Full-screen wake alarm. Shown over the lock screen. */
class AlarmActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        window.attributes = window.attributes.apply { screenBrightness = 1f }
        setContent {
            BuzzTheme {
                val reason by WakeAlarm.ringing.collectAsState()
                val st by SessionStore.flow.collectAsState()
                LaunchedEffect(reason) { if (reason == null) finish() }

                Column(
                    Modifier.fillMaxSize().background(Color(0xFF2A0E10)).padding(28.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("⚠", fontSize = 64.sp, color = C.Red)
                    Spacer(Modifier.height(12.dp))
                    Text(stringResource(R.string.alarm_title), color = C.Text, fontSize = 28.sp,
                        fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(reason ?: "", color = C.Text, fontSize = 18.sp, textAlign = TextAlign.Center)
                    Spacer(Modifier.height(12.dp))
                    Text(
                        stringResource(if (SettingsStore.value.animalMode) R.string.alarm_check_animals else R.string.alarm_check_car),
                        color = C.Muted, textAlign = TextAlign.Center,
                    )
                    Spacer(Modifier.height(36.dp))
                    BigButton(stringResource(R.string.alarm_stop), color = C.Red) {
                        CamperService.send(this@AlarmActivity, CamperService.ACTION_ALARM_OFF)
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlineButton(stringResource(R.string.open_vw), Modifier.fillMaxWidth()) {
                        packageManager.getLaunchIntentForPackage(SettingsStore.value.vwPackage)?.let {
                            CamperService.send(this@AlarmActivity, CamperService.ACTION_ALARM_OFF)
                            startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        }
                    }
                    if (st.active) {
                        Spacer(Modifier.height(12.dp))
                        OutlineButton(stringResource(R.string.stop_camper), Modifier.fillMaxWidth(), C.Red) {
                            CamperService.send(this@AlarmActivity, CamperService.ACTION_ALARM_OFF)
                            CamperService.send(this@AlarmActivity, CamperService.ACTION_STOP)
                        }
                    }
                }
            }
        }
    }
}
