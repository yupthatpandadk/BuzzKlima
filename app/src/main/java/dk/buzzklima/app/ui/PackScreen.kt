package dk.buzzklima.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R
import dk.buzzklima.app.data.PackItem
import dk.buzzklima.app.data.PackStore
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.T

@Composable
private fun PackItem.label(): String = PackStore.builtIn[id]?.let { stringResource(it.second) } ?: name

/** The packing list. The van on top fills up as things are ticked off. */
@Composable
fun PackScreen() {
    val items by PackStore.flow.collectAsState()
    val groups = stringArrayResource(R.array.pack_groups)
    val done = items.count { it.packed }
    val left = items.size - done
    var name by remember { mutableStateOf("") }
    val next = items.firstOrNull { !it.packed }?.label()

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Roof(
            "$done", "/${items.size}",
            if (left == 0) emptyList() else listOf(stringResource(R.string.pack_left)) +
                groups.indices.mapNotNull { g -> items.count { it.group == g && !it.packed }.takeIf { it > 0 }?.let { "${groups[g]} $it" } },
            when { items.isEmpty() -> stringResource(R.string.pack_none); left == 0 -> stringResource(R.string.pack_all)
                left == 1 -> stringResource(R.string.pack_one); else -> stringResource(R.string.pack_many, left) },
            if (next != null) stringResource(R.string.pack_next, next) else stringResource(if (items.isEmpty()) R.string.pack_none_sub else R.string.pack_all_sub),
        )
        Stage { Cargo(items.size, done, stringResource(R.string.pack_desc, done, items.size)) }
        Column(Modifier.padding(horizontal = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Spacer(Modifier.height(0.dp))
            groups.forEachIndexed { g, title ->
                val mine = items.filter { it.group == g }
                if (mine.isNotEmpty()) SectionCard {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(title, style = T.heading, modifier = Modifier.weight(1f))
                        Hint("${mine.count { it.packed }}/${mine.size}")
                    }
                    Spacer(Modifier.height(4.dp))
                    mine.forEach { item -> ItemRow(item) }
                }
            }
            SectionCard {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    OutlinedTextField(name, { name = it.take(60) }, Modifier.weight(1f), singleLine = true, colors = fieldColors(),
                        placeholder = { Text(stringResource(R.string.pack_add_hint), color = C.Muted) })
                    Spacer(Modifier.width(10.dp))
                    OutlineButton(stringResource(R.string.pack_add), color = C.Accent) {
                        val n = name.trim()
                        if (n.isNotEmpty()) { PackStore.update { it + PackItem("u${System.currentTimeMillis()}", n, PackStore.EXTRA, false) }; name = "" }
                    }
                }
                if (done > 0) {
                    Spacer(Modifier.height(10.dp))
                    OutlineButton(stringResource(R.string.pack_reset), Modifier.fillMaxWidth()) { PackStore.update { l -> l.map { it.copy(packed = false) } } }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun ItemRow(item: PackItem) {
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Row(
            Modifier.weight(1f).toggleable(item.packed, role = Role.Checkbox) { v ->
                PackStore.update { l -> l.map { if (it.id == item.id) it.copy(packed = v) else it } }
            }.padding(vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val shape = RoundedCornerShape(8.dp)
            Box(Modifier.size(26.dp).clip(shape).background(if (item.packed) C.Accent else Color.Transparent).border(2.dp, if (item.packed) C.Accent else C.Muted, shape),
                contentAlignment = Alignment.Center) { if (item.packed) Text("✓", color = C.Bg, fontSize = 15.sp) }
            Spacer(Modifier.width(14.dp))
            Text(item.label(), color = if (item.packed) C.Muted else C.Text, textDecoration = if (item.packed) TextDecoration.LineThrough else null)
        }
        TextButton({ PackStore.update { l -> l.filterNot { it.id == item.id } } }) { Text("×", fontSize = 20.sp, color = C.Muted) }
    }
}

/** A van seen from the side, drawn on a 360 × 164 grid. */
@Composable
private fun Cargo(n: Int, done: Int, desc: String) = Canvas(Modifier.fillMaxWidth().aspectRatio(360f / 164f).semantics { contentDescription = desc }) {
    scale(size.width / 360f, Offset.Zero) {
        drawPath(Path().apply {
            moveTo(18f, 128f); lineTo(18f, 46f); quadraticTo(18f, 16f, 48f, 16f); lineTo(262f, 16f); quadraticTo(286f, 16f, 298f, 36f)
            lineTo(326f, 78f); quadraticTo(342f, 84f, 342f, 102f); lineTo(342f, 128f); quadraticTo(342f, 138f, 332f, 138f); lineTo(28f, 138f); quadraticTo(18f, 138f, 18f, 128f); close()
        }, C.Roof)
        drawPath(Path().apply { moveTo(268f, 30f); lineTo(268f, 78f); lineTo(314f, 78f); lineTo(291f, 40f); quadraticTo(285f, 30f, 270f, 30f); close() }, C.Card)
        drawRoundRect(C.Card, Offset(28f, 28f), Size(234f, 80f), CornerRadius(10f))
        val rows = if (n > 24) 4 else 3
        val cols = maxOf(5, (n + rows - 1) / rows); val w = 226f / cols; val h = 72f / rows
        for (i in 0 until n) drawRoundRect(if (i < done) C.Accent else C.Inner,
            Offset(32f + i % cols * w + 1.5f, 104f - (i / cols + 1) * h + 1.5f), Size(w - 3, h - 3), CornerRadius(4f))
        for (x in listOf(82f, 280f)) { drawCircle(C.Card, 24f, Offset(x, 138f)); drawCircle(C.Muted, 18f, Offset(x, 138f)); drawCircle(C.Card, 8f, Offset(x, 138f)) }
    }
}
