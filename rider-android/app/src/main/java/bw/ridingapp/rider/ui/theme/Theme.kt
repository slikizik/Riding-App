package bw.ridingapp.rider.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Brand = Color(0xFF0B5FA5)
val BrandLight = Color(0xFF7FD1FF)

private val Light = lightColorScheme(
    primary = Brand,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E9FA),
    onPrimaryContainer = Color(0xFF00325A),
    secondary = Color(0xFF2E7D5B),
    surface = Color.White,
    surfaceVariant = Color(0xFFF1F4F8),
    background = Color.White,
)

private val Dark = darkColorScheme(
    primary = BrandLight,
    onPrimary = Color(0xFF00325A),
    primaryContainer = Color(0xFF0B4A80),
    onPrimaryContainer = Color(0xFFD6E9FA),
    secondary = Color(0xFF7DD3AA),
)

@Composable
fun RiderTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (isSystemInDarkTheme()) Dark else Light, content = content)
}
