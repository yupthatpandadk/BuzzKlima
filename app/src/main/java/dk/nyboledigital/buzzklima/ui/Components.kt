package dk.nyboledigital.buzzklima.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.nyboledigital.buzzklima.ui.theme.C
import java.util.Locale

fun Double.deg(): String = String.format(Locale.getDefault(), "%.1f°", this)
fun Double.one(): String = String.format(Locale.getDefault(), "%.1f", this)
fun hm(h: Int, m: Int) = String.format(Locale.ROOT, "%02d:%02d", h, m)

@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(C.Card)
            .padding(16.dp),
        content = content,
    )
}

@Composable
fun SectionHeader(text: String) {
    Text(
        text.uppercase(), color = C.Muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        letterSpacing = 1.sp, modifier = Modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp),
    )
}

@Composable
fun Label(text: String) = Text(text, color = C.Muted, fontSize = 13.sp)

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = C.Muted) =
    Text(text, color = color, fontSize = 12.sp, lineHeight = 16.sp, modifier = modifier)

@Composable
fun RoundButton(text: String, enabled: Boolean = true, onClick: () -> Unit) {
    Box(
        Modifier
            .size(44.dp)
            .clip(CircleShape)
            .background(if (enabled) C.Inner else C.Inner.copy(alpha = 0.4f))
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) C.Text else C.Muted, fontSize = 22.sp) }
}

@Composable
fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, minusEnabled: Boolean = true, plusEnabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundButton("−", minusEnabled, onMinus)
        Text(value, color = C.Text, fontSize = 20.sp, fontWeight = FontWeight.Medium,
            textAlign = TextAlign.Center, modifier = Modifier.width(84.dp))
        RoundButton("+", plusEnabled, onPlus)
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, color = C.Text, fontSize = 16.sp, fontWeight = FontWeight.Medium)
            if (subtitle != null) { Spacer(Modifier.height(2.dp)); Hint(subtitle) }
        }
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = C.Accent, checkedTrackColor = C.Accent.copy(alpha = 0.35f),
                uncheckedThumbColor = C.Muted, uncheckedTrackColor = C.Inner,
            ),
        )
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (sel) C.Accent.copy(alpha = 0.15f) else C.Inner)
                    .border(1.dp, if (sel) C.Accent else Color.Transparent, RoundedCornerShape(12.dp))
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) { Text(o, color = if (sel) C.Accent else C.Text, fontWeight = FontWeight.Medium) }
        }
    }
}

@Composable
fun Chip(text: String, color: Color) {
    Text(
        text, color = color, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
        modifier = Modifier
            .clip(RoundedCornerShape(8.dp))
            .background(color.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 4.dp),
    )
}

@Composable
fun BigButton(text: String, enabled: Boolean = true, color: Color = C.Accent, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(56.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(if (enabled) color else C.Inner)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text.uppercase(), color = if (enabled) Color(0xFF1A1206) else C.Muted,
            fontWeight = FontWeight.Bold, letterSpacing = 1.sp)
    }
}

@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, color: Color = C.Text, onClick: () -> Unit) {
    Box(
        modifier
            .height(48.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, C.Line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = color, fontWeight = FontWeight.Medium) }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().padding(vertical = 10.dp).height(1.dp).background(C.Line))
