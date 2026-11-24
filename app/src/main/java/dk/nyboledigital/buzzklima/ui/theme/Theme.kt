package dk.nyboledigital.buzzklima.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object C {
    val Bg = Color(0xFF0E141B)
    val Card = Color(0xFF17202A)
    val Inner = Color(0xFF1F2A36)
    val Line = Color(0xFF2A3644)
    val Accent = Color(0xFFF2A33A)
    val Text = Color(0xFFE8EDF2)
    val Muted = Color(0xFF8A96A3)
    val Green = Color(0xFF4CC38A)
    val Red = Color(0xFFE5484D)
}

@Composable
fun BuzzTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Accent, onPrimary = Color(0xFF1A1206),
            background = C.Bg, onBackground = C.Text,
            surface = C.Card, onSurface = C.Text,
            surfaceVariant = C.Inner, onSurfaceVariant = C.Muted,
            secondary = C.Green, error = C.Red, outline = C.Line,
        ),
        content = content,
    )
}
