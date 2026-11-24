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
import dk.nyboledigital.buzzklima.ui.theme.T
import java.util.Locale

fun Double.deg(): String = String.format(Locale.getDefault(), "%.1f°", this)
fun Double.one(): String = String.format(Locale.getDefault(), "%.1f", this)
fun hm(h: Int, m: Int) = String.format(Locale.ROOT, "%02d:%02d", h, m)

/** A grouped panel. Panels hold related rows; they are not used for every single item. */
@Composable
fun SectionCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    Column(
        modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(22.dp))
            .background(C.Card)
            .padding(horizontal = 18.dp, vertical = 16.dp),
        content = content,
    )
}

/** Section name above a group — sentence case, quiet. */
@Composable
fun SectionHeader(text: String) {
    Text(text, style = T.small.copy(fontSize = 14.sp), modifier = Modifier.padding(start = 6.dp, top = 22.dp, bottom = 8.dp))
}

@Composable
fun Label(text: String) = Text(text, style = T.small.copy(fontSize = 14.sp))

@Composable
fun Hint(text: String, modifier: Modifier = Modifier, color: Color = C.Muted) =
    Text(text, style = T.small.copy(color = color), modifier = modifier)

@Composable
fun RoundButton(text: String, enabled: Boolean = true, size: Int = 44, onClick: () -> Unit) {
    Box(
        Modifier
            .size(size.dp)
            .clip(CircleShape)
            .background(C.Inner)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Text(text, color = if (enabled) C.Text else C.Muted.copy(alpha = 0.4f), fontSize = (size / 2).sp) }
}

@Composable
fun Stepper(value: String, onMinus: () -> Unit, onPlus: () -> Unit, minusEnabled: Boolean = true, plusEnabled: Boolean = true) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        RoundButton("−", minusEnabled, onClick = onMinus)
        Text(value, style = T.numberSmall.copy(fontSize = 20.sp), textAlign = TextAlign.Center, modifier = Modifier.width(80.dp))
        RoundButton("+", plusEnabled, onClick = onPlus)
    }
}

@Composable
fun SwitchRow(title: String, subtitle: String? = null, checked: Boolean, enabled: Boolean = true, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 14.dp)) {
            Text(title, style = T.body.copy(fontWeight = FontWeight.Medium, color = if (enabled) C.Text else C.Muted))
            if (subtitle != null) { Spacer(Modifier.height(2.dp)); Hint(subtitle) }
        }
        Switch(
            checked = checked, onCheckedChange = onChange, enabled = enabled,
            colors = SwitchDefaults.colors(
                checkedThumbColor = C.Bg, checkedTrackColor = C.Accent, checkedBorderColor = C.Accent,
                uncheckedThumbColor = C.Muted, uncheckedTrackColor = C.Inner, uncheckedBorderColor = C.Line,
            ),
        )
    }
}

@Composable
fun Segmented(options: List<String>, selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(C.Inner).padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        options.forEachIndexed { i, o ->
            val sel = i == selected
            Box(
                Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(11.dp))
                    .background(if (sel) C.Card else Color.Transparent)
                    .clickable { onSelect(i) }
                    .padding(vertical = 10.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(o, maxLines = 1, style = T.body.copy(
                    color = if (sel) C.Accent else C.Muted,
                    fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal,
                ))
            }
        }
    }
}

/** Status: a coloured dot + a word. */
@Composable
fun Chip(text: String, color: Color) {
    Row(
        Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.12f)).padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(color))
        Spacer(Modifier.width(7.dp))
        Text(text, style = T.small.copy(color = color, fontWeight = FontWeight.SemiBold))
    }
}

/** A quiet tag for an active safety feature. */
@Composable
fun Tag(text: String) {
    Text(text, style = T.small.copy(color = C.Text),
        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(C.Inner).padding(horizontal = 10.dp, vertical = 6.dp))
}

@Composable
fun BigButton(text: String, enabled: Boolean = true, color: Color = C.Accent, onClick: () -> Unit) {
    Box(
        Modifier
            .fillMaxWidth()
            .height(58.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (enabled) color else C.Inner)
            .clickable(enabled = enabled, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, style = T.heading.copy(color = if (enabled) C.Bg else C.Muted))
    }
}

@Composable
fun OutlineButton(text: String, modifier: Modifier = Modifier, color: Color = C.Text, onClick: () -> Unit) {
    Box(
        modifier
            .height(46.dp)
            .clip(RoundedCornerShape(14.dp))
            .border(1.dp, C.Line, RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) { Text(text, maxLines = 1, style = T.body.copy(color = color, fontWeight = FontWeight.Medium)) }
}

@Composable
fun Divider() = Box(Modifier.fillMaxWidth().padding(vertical = 12.dp).height(1.dp).background(C.Line))

/** One line in a panel: label on the left, value (and optional trailing control) on the right. */
@Composable
fun PanelRow(label: String, trailing: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = T.body.copy(color = C.Muted), modifier = Modifier.weight(1f))
        trailing()
    }
}
