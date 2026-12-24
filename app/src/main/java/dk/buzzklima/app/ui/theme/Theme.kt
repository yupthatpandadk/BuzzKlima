package dk.buzzklima.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.material3.LocalTextStyle
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import dk.buzzklima.app.R

/**
 * "Night in the van": midnight-blue sky, warm moonlight text, amber only for
 * actions and the active state (same palette as the launch posters).
 */
object C {
    val Bg = Color(0xFF0D1524)       // Midnight – the sky
    val Card = Color(0xFF152035)     // Dusk – grouped panels
    val Inner = Color(0xFF1E2B44)    // Slate – controls inside panels
    val Line = Color(0xFF26354F)     // hairlines
    val Text = Color(0xFFF1EAD8)     // Moonlight – primary text
    val Muted = Color(0xFF8D9AB2)    // Haze – secondary text
    val Accent = Color(0xFFF2A33A)   // Amber – actions, running
    val Green = Color(0xFF63C89B)    // Pine – OK
    val Roof = Text                  // the light top of each screen
    val OnRoof = Bg
    val Red = Color(0xFFEE6A5F)      // Coral – problems
}

/** Outfit: rounded geometric text face, close to the poster headlines. */
val Outfit = FontFamily(
    Font(R.font.outfit_regular, FontWeight.Normal),
    Font(R.font.outfit_regular, FontWeight.Medium),
    Font(R.font.outfit_bold, FontWeight.SemiBold),
    Font(R.font.outfit_bold, FontWeight.Bold),
)

/** Jura: thin "instrument display" numerals for temperature, clock and battery. */
val Jura = FontFamily(
    Font(R.font.jura_light, FontWeight.Light),
    Font(R.font.jura_light, FontWeight.Normal),
    Font(R.font.jura_medium, FontWeight.Medium),
)

object T {
    val display = TextStyle(fontFamily = Jura, fontWeight = FontWeight.Light, fontSize = 76.sp, lineHeight = 80.sp, color = C.Text)
    val number = TextStyle(fontFamily = Jura, fontWeight = FontWeight.Medium, fontSize = 28.sp, lineHeight = 32.sp, color = C.Text)
    val numberSmall = TextStyle(fontFamily = Jura, fontWeight = FontWeight.Medium, fontSize = 16.sp, lineHeight = 20.sp, color = C.Text)
    val title = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 26.sp, lineHeight = 32.sp, color = C.Text)
    val heading = TextStyle(fontFamily = Outfit, fontWeight = FontWeight.Bold, fontSize = 17.sp, lineHeight = 22.sp, color = C.Text)
    val body = TextStyle(fontFamily = Outfit, fontSize = 16.sp, lineHeight = 22.sp, color = C.Text)
    val small = TextStyle(fontFamily = Outfit, fontSize = 13.sp, lineHeight = 18.sp, color = C.Muted)
}

private fun Typography.withFont(f: FontFamily) = Typography(
    displayLarge = displayLarge.copy(fontFamily = f), displayMedium = displayMedium.copy(fontFamily = f),
    displaySmall = displaySmall.copy(fontFamily = f), headlineLarge = headlineLarge.copy(fontFamily = f),
    headlineMedium = headlineMedium.copy(fontFamily = f), headlineSmall = headlineSmall.copy(fontFamily = f),
    titleLarge = titleLarge.copy(fontFamily = f), titleMedium = titleMedium.copy(fontFamily = f),
    titleSmall = titleSmall.copy(fontFamily = f), bodyLarge = bodyLarge.copy(fontFamily = f),
    bodyMedium = bodyMedium.copy(fontFamily = f), bodySmall = bodySmall.copy(fontFamily = f),
    labelLarge = labelLarge.copy(fontFamily = f), labelMedium = labelMedium.copy(fontFamily = f),
    labelSmall = labelSmall.copy(fontFamily = f),
)

@Composable
fun BuzzTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = C.Accent, onPrimary = C.Bg,
            background = C.Bg, onBackground = C.Text,
            surface = C.Card, onSurface = C.Text,
            surfaceVariant = C.Inner, onSurfaceVariant = C.Muted,
            surfaceContainerHigh = C.Card, surfaceContainerHighest = C.Inner,
            secondary = C.Green, error = C.Red, outline = C.Line, outlineVariant = C.Line,
        ),
        typography = Typography().withFont(Outfit),
    ) {
        CompositionLocalProvider(LocalTextStyle provides T.body, content = content)
    }
}
