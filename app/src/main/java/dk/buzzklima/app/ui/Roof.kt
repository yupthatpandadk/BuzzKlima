package dk.buzzklima.app.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.ui.theme.C
import dk.buzzklima.app.ui.theme.Jura
import dk.buzzklima.app.ui.theme.T

/**
 * The light top that Camper, Spot and Pack share: one big figure, a few short facts beside it,
 * then the answer in words. Below it the dark body begins with a curve, like a two-tone van.
 */
@Composable
fun Roof(figure: String, unit: String, facts: List<String>, title: String, text: String) {
    Column(Modifier.fillMaxWidth().background(C.Roof).padding(start = 22.dp, end = 22.dp, top = 16.dp, bottom = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.Top) {
            Row(verticalAlignment = Alignment.Bottom) {
                Text(figure, style = T.display.copy(color = C.OnRoof, fontWeight = FontWeight.Medium, fontSize = 80.sp, lineHeight = 80.sp))
                Text(unit, style = T.number.copy(color = C.OnRoof, fontFamily = Jura), modifier = Modifier.padding(start = 3.dp, bottom = 11.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f).padding(top = 8.dp), horizontalAlignment = Alignment.End) {
                facts.forEachIndexed { i, f ->
                    Text(f, textAlign = TextAlign.End, style = if (i == 0) T.heading.copy(color = C.OnRoof) else T.small.copy(color = C.OnRoof, fontSize = 14.sp, lineHeight = 20.sp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Text(title, style = T.title.copy(color = C.OnRoof, fontSize = 22.sp, lineHeight = 28.sp))
        Text(text, style = T.body.copy(color = C.OnRoof, fontSize = 15.sp, lineHeight = 21.sp), modifier = Modifier.padding(top = 3.dp))
    }
    Canvas(Modifier.fillMaxWidth().height(28.dp).background(C.Card)) {
        val w = size.width; val h = size.height
        val p = Path().apply {
            moveTo(0f, -2f); lineTo(0f, h * .1f)
            cubicTo(w * .28f, h * .1f, w * .37f, h * .9f, w * .5f, h * .9f)
            cubicTo(w * .63f, h * .9f, w * .72f, h * .1f, w, h * .1f)
            lineTo(w, -2f); close()
        }
        drawPath(p, C.Roof)
    }
}

/** The panel directly under the roof: same width as the screen, holds the screen's drawing. */
@Composable
fun Stage(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth().background(C.Card).padding(start = 22.dp, end = 22.dp, bottom = 20.dp, top = 4.dp)) { content() }
}
