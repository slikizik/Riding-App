package bw.ridingapp.core.ui.theme

import android.content.Context
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import bw.ridingapp.core.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The "Kalahari" look: warm, calm grounds with one strong accent. Six colour themes,
 * chosen by the user in the app menu and remembered on the phone.
 */
data class RideTheme(
    val id: String,
    val name: String,
    val dark: Boolean,
    /** Screen background */
    val ground: Color,
    /** Cards and sheets */
    val surface: Color,
    /** Quiet fills: tiles, inputs, chips */
    val surfaceAlt: Color,
    /** Main text and strong elements (selected tiles) */
    val ink: Color,
    /** Secondary text */
    val muted: Color,
    /** Borders and dividers */
    val line: Color,
    /** Main buttons, route line, drop-off pin, car */
    val accent: Color,
    val onAccent: Color,
    /** Soft highlight boxes (e.g. "Fixed fare") */
    val accentSoft: Color,
    val onAccentSoft: Color,
)

object Themes {
    val Kalahari = RideTheme(
        id = "kalahari", name = "Kalahari", dark = false,
        ground = Color(0xFFF5EEE3), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFEFE4D2),
        ink = Color(0xFF2B2118), muted = Color(0xFF6B5B4B), line = Color(0xFFE2D3BC),
        accent = Color(0xFFB4441E), onAccent = Color.White,
        accentSoft = Color(0xFFFBE9DD), onAccentSoft = Color(0xFF7C2D12),
    )
    val Okavango = RideTheme(
        id = "okavango", name = "Okavango", dark = false,
        ground = Color(0xFFEEF3EF), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFDFE9E2),
        ink = Color(0xFF13261F), muted = Color(0xFF4E6159), line = Color(0xFFCFDDD4),
        accent = Color(0xFF0F766E), onAccent = Color.White,
        accentSoft = Color(0xFFDDF1EC), onAccentSoft = Color(0xFF134E4A),
    )
    val Pula = RideTheme(
        id = "pula", name = "Pula", dark = false,
        ground = Color(0xFFEEF2F7), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFDEE6F0),
        ink = Color(0xFF142033), muted = Color(0xFF4D5B70), line = Color(0xFFCBD6E4),
        accent = Color(0xFF1D4E89), onAccent = Color.White,
        accentSoft = Color(0xFFE1ECF8), onAccentSoft = Color(0xFF163B66),
    )
    val Jacaranda = RideTheme(
        id = "jacaranda", name = "Jacaranda", dark = false,
        ground = Color(0xFFF4F0F8), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFE7DFF1),
        ink = Color(0xFF22182E), muted = Color(0xFF5E5070), line = Color(0xFFD9CDE8),
        accent = Color(0xFF6D28D9), onAccent = Color.White,
        accentSoft = Color(0xFFEDE4FB), onAccentSoft = Color(0xFF4C1D95),
    )
    val Mopane = RideTheme(
        id = "mopane", name = "Mopane", dark = false,
        ground = Color(0xFFF7F1E1), surface = Color(0xFFFFFFFF), surfaceAlt = Color(0xFFEDE3C6),
        ink = Color(0xFF2A2312), muted = Color(0xFF665B3E), line = Color(0xFFE0D2A8),
        accent = Color(0xFFE3A008), onAccent = Color(0xFF2A2312),
        accentSoft = Color(0xFFFBF0CC), onAccentSoft = Color(0xFF6B4E05),
    )
    val Night = RideTheme(
        id = "night", name = "Night", dark = true,
        ground = Color(0xFF15110D), surface = Color(0xFF211B16), surfaceAlt = Color(0xFF2C241D),
        ink = Color(0xFFF5EEE3), muted = Color(0xFFBFAE9A), line = Color(0xFF3A3028),
        accent = Color(0xFFF08A5D), onAccent = Color(0xFF2B1208),
        accentSoft = Color(0xFF3A2318), onAccentSoft = Color(0xFFF8C8B0),
    )

    val all = listOf(Kalahari, Okavango, Pula, Jacaranda, Mopane, Night)
    fun byId(id: String?) = all.firstOrNull { it.id == id } ?: Kalahari
}

/** The chosen theme, saved on the phone */
object ThemeStore {
    private const val PREFS = "appearance"
    private val _theme = MutableStateFlow(Themes.Kalahari)
    val theme: StateFlow<RideTheme> = _theme
    private var context: Context? = null

    fun init(context: Context) {
        this.context = context.applicationContext
        _theme.value = Themes.byId(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString("theme", null))
    }

    fun select(theme: RideTheme) {
        _theme.value = theme
        context?.getSharedPreferences(PREFS, Context.MODE_PRIVATE)?.edit()?.putString("theme", theme.id)?.apply()
    }
}

/** The current theme's own colours (beyond Material's), e.g. `Ride.colors.muted` */
val LocalRideTheme = staticCompositionLocalOf { Themes.Kalahari }

object Ride {
    val colors: RideTheme
        @Composable get() = LocalRideTheme.current
}

/** "#RRGGBB" for the map, which takes colours as text */
fun Color.toHex(): String = String.format("#%06X", toArgb() and 0xFFFFFF)

@OptIn(ExperimentalTextApi::class)
private fun manrope(weight: Int) = Font(
    R.font.manrope_variable,
    weight = FontWeight(weight),
    variationSettings = FontVariation.Settings(FontVariation.weight(weight)),
)

val Manrope = FontFamily(manrope(500), manrope(600), manrope(700), manrope(800))

private fun style(size: Int, weight: Int, line: Int, spacing: Float = 0f) =
    TextStyle(fontFamily = Manrope, fontWeight = FontWeight(weight), fontSize = size.sp, lineHeight = line.sp, letterSpacing = spacing.sp)

private val RideTypography = Typography(
    displaySmall = style(40, 800, 46, -1f),
    headlineLarge = style(32, 800, 38, -0.5f),
    headlineMedium = style(28, 800, 34, -0.5f),
    headlineSmall = style(24, 800, 30, -0.3f),
    titleLarge = style(21, 800, 27),
    titleMedium = style(17, 700, 23),
    titleSmall = style(15, 700, 20),
    bodyLarge = style(16, 500, 23),
    bodyMedium = style(14, 500, 20),
    bodySmall = style(13, 500, 18),
    labelLarge = style(16, 800, 20),
    labelMedium = style(13, 700, 16),
    labelSmall = style(11, 700, 14, 0.8f),
)

private val RideShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

private fun RideTheme.colorScheme(): ColorScheme {
    val base = if (dark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = accent, onPrimary = onAccent,
        primaryContainer = accentSoft, onPrimaryContainer = onAccentSoft,
        secondary = ink, onSecondary = ground,
        secondaryContainer = accentSoft, onSecondaryContainer = onAccentSoft,
        tertiary = accent, onTertiary = onAccent,
        background = ground, onBackground = ink,
        surface = surface, onSurface = ink,
        surfaceVariant = surfaceAlt, onSurfaceVariant = muted,
        surfaceTint = Color.Transparent,
        surfaceBright = surface, surfaceDim = surfaceAlt,
        surfaceContainerLowest = surface, surfaceContainerLow = surface, surfaceContainer = surface,
        surfaceContainerHigh = surface, surfaceContainerHighest = surfaceAlt,
        inverseSurface = ink, inverseOnSurface = ground, inversePrimary = accentSoft,
        outline = muted, outlineVariant = line,
        error = if (dark) Color(0xFFFFB4AB) else Color(0xFFB3261E),
        onError = if (dark) Color(0xFF690005) else Color.White,
    )
}

/** Wraps a screen in the user's chosen theme */
@Composable
fun AppTheme(content: @Composable () -> Unit) {
    val theme by ThemeStore.theme.collectAsStateWithLifecycle()
    // Status and navigation bar icons readable on the theme's background
    val activity = LocalContext.current as? ComponentActivity
    DisposableEffect(theme.dark, activity) {
        val bars = if (theme.dark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT)
        else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT)
        activity?.enableEdgeToEdge(statusBarStyle = bars, navigationBarStyle = bars)
        onDispose {}
    }
    CompositionLocalProvider(LocalRideTheme provides theme) {
        MaterialTheme(colorScheme = theme.colorScheme(), typography = RideTypography, shapes = RideShapes, content = content)
    }
}
