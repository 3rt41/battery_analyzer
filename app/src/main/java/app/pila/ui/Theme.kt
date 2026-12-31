package app.pila.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import app.pila.R

/**
 * Tre colori con un solo significato ciascuno in tutta l'app: ambra = schermo acceso, indaco = schermo spento,
 * verde = carica. Corallo e rosso compaiono solo quando qualcosa non va.
 */
@Immutable
data class Palette(
    val bg: Color,
    val surface: Color,
    val raised: Color,
    val line: Color,
    val ink: Color,
    val muted: Color,
    val on: Color,
    val off: Color,
    val doze: Color,
    val energy: Color,
    val wifi: Color,
    val mobile: Color,
    val weak: Color,
    val offline: Color,
    val high: Color,
    val severe: Color,
)

private val Dark = Palette(
    bg = Color(0xFF10142A), surface = Color(0xFF1A1E33), raised = Color(0xFF272D4A), line = Color(0xFF2E3454),
    ink = Color(0xFFF2F3FA), muted = Color(0xFFA3AAC8),
    on = Color(0xFFD98A1F), off = Color(0xFF6F7DF2), doze = Color(0xFFE9ECFB), energy = Color(0xFF1FA98A), wifi = Color(0xFF3EA6FF), mobile = Color(0xFFFF9433), weak = Color(0xFFE5243F), offline = Color(0xFF8E95AF),
    high = Color(0xFFF0764E), severe = Color(0xFFF04F5F),
)
private val Light = Palette(
    bg = Color(0xFFEEF0F7), surface = Color(0xFFFFFFFF), raised = Color(0xFFE3E6F2), line = Color(0xFFDDE1EE),
    ink = Color(0xFF151A30), muted = Color(0xFF59607F),
    on = Color(0xFFC87812), off = Color(0xFF5562E0), doze = Color(0xFF151A30), energy = Color(0xFF12906F), wifi = Color(0xFF1573D6), mobile = Color(0xFFF28500), weak = Color(0xFFD9263A), offline = Color(0xFFA3A9BC),
    high = Color(0xFFD3522A), severe = Color(0xFFCB2B3E),
)

private val LocalPalette = staticCompositionLocalOf { Dark }

val Display = FontFamily(Font(R.font.display_600, FontWeight.SemiBold), Font(R.font.display_800, FontWeight.ExtraBold))
val Body = FontFamily(
    Font(R.font.text_400, FontWeight.Normal), Font(R.font.text_500, FontWeight.Medium), Font(R.font.text_600, FontWeight.SemiBold),
)

object Pila {
    val colors: Palette @Composable get() = LocalPalette.current

    val hero = TextStyle(fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 104.sp, lineHeight = 104.sp, letterSpacing = (-0.045).em)
    val big = TextStyle(fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 76.sp, lineHeight = 80.sp, letterSpacing = (-0.04).em)
    val screen = TextStyle(fontFamily = Display, fontWeight = FontWeight.ExtraBold, fontSize = 32.sp, lineHeight = 38.sp, letterSpacing = (-0.02).em)
    val title = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 20.sp, lineHeight = 26.sp)
    val figure = TextStyle(fontFamily = Display, fontWeight = FontWeight.SemiBold, fontSize = 26.sp, lineHeight = 32.sp, letterSpacing = (-0.02).em)
    val body = TextStyle(fontFamily = Body, fontSize = 16.sp, lineHeight = 23.sp)
    val strong = body.copy(fontWeight = FontWeight.SemiBold)
    val small = TextStyle(fontFamily = Body, fontSize = 14.sp, lineHeight = 20.sp)
    val tiny = TextStyle(fontFamily = Body, fontSize = 12.sp, lineHeight = 16.sp)
}

@Composable
fun PilaTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) Dark else Light
    val base = if (dark) darkColorScheme() else lightColorScheme()
    MaterialTheme(
        colorScheme = base.copy(
            primary = p.energy, onPrimary = Color.White, background = p.bg, onBackground = p.ink,
            surface = p.surface, onSurface = p.ink, onSurfaceVariant = p.muted, outline = p.muted,
            surfaceContainer = p.surface, surfaceContainerHigh = p.surface, surfaceContainerHighest = p.raised,
            secondaryContainer = p.raised, onSecondaryContainer = p.ink, error = p.severe,
        ),
        typography = Typography(bodyLarge = Pila.body, bodyMedium = Pila.small, bodySmall = Pila.tiny, labelLarge = Pila.strong, headlineSmall = Pila.title),
    ) {
        CompositionLocalProvider(LocalPalette provides p, content = content)
    }
}
