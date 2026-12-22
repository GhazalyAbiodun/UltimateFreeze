package io.github.ghazalyabiodun.ultimatefreeze.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/** Brand palette: deep indigo, icy teal and warning amber. */
object UfBrand {
    val IndigoDeep = Color(0xFF0B1739)
    val Indigo = Color(0xFF3346D3)
    val IndigoLight = Color(0xFFA9B8FF)
    val Teal = Color(0xFF0E7490)
    val TealBright = Color(0xFF22D3EE)
    val TealSoft = Color(0xFF5EEAD4)
    val Amber = Color(0xFFF59E0B)
    val AmberLight = Color(0xFFFCD34D)
    val Rose = Color(0xFFFB7185)

    val HeroGradient = listOf(
        Color(0xFF172468),
        Color(0xFF243FB8),
        Color(0xFF0E7490)
    )
}

private val DarkColors = darkColorScheme(
    primary = Color(0xFFA9B8FF),
    onPrimary = Color(0xFF0B1A4A),
    primaryContainer = Color(0xFF2B43A8),
    onPrimaryContainer = Color(0xFFE0E5FF),
    secondary = Color(0xFF5EEAD4),
    onSecondary = Color(0xFF003A3D),
    secondaryContainer = Color(0xFF0D4F5C),
    onSecondaryContainer = Color(0xFFC8F7F6),
    tertiary = Color(0xFFFCD34D),
    onTertiary = Color(0xFF3E2E00),
    tertiaryContainer = Color(0xFF574400),
    onTertiaryContainer = Color(0xFFFFE9AE),
    error = Color(0xFFFF92A6),
    onError = Color(0xFF4C0519),
    errorContainer = Color(0xFF6E1631),
    onErrorContainer = Color(0xFFFFD9E1),
    background = Color(0xFF070B14),
    onBackground = Color(0xFFE9EDF9),
    surface = Color(0xFF0C1220),
    onSurface = Color(0xFFE9EDF9),
    surfaceVariant = Color(0xFF18223A),
    onSurfaceVariant = Color(0xFFA9B4CD),
    outline = Color(0xFF3A4867),
    outlineVariant = Color(0xFF212D47),
    surfaceDim = Color(0xFF070B14),
    surfaceBright = Color(0xFF1A263E),
    surfaceContainerLowest = Color(0xFF070B13),
    surfaceContainerLow = Color(0xFF0B111E),
    surfaceContainer = Color(0xFF0F1728),
    surfaceContainerHigh = Color(0xFF141E32),
    surfaceContainerHighest = Color(0xFF1A263E),
    inverseSurface = Color(0xFFE9EDF9),
    inverseOnSurface = Color(0xFF1A2234),
    inversePrimary = Color(0xFF3346D3)
)

private val LightColors = lightColorScheme(
    primary = Color(0xFF3549D6),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDDE4FF),
    onPrimaryContainer = Color(0xFF101D55),
    secondary = Color(0xFF0E7490),
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFC9F3FA),
    onSecondaryContainer = Color(0xFF063C4A),
    tertiary = Color(0xFFB45309),
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE4B0),
    onTertiaryContainer = Color(0xFF3D2900),
    error = Color(0xFFBE123C),
    onError = Color.White,
    errorContainer = Color(0xFFFFDCE3),
    onErrorContainer = Color(0xFF5B0A20),
    background = Color(0xFFF4F7FD),
    onBackground = Color(0xFF0E1628),
    surface = Color(0xFFFFFFFF),
    onSurface = Color(0xFF0E1628),
    surfaceVariant = Color(0xFFE7ECF7),
    onSurfaceVariant = Color(0xFF4A5875),
    outline = Color(0xFFB5C1D9),
    outlineVariant = Color(0xFFD9E1F0),
    surfaceDim = Color(0xFFDDE3EF),
    surfaceBright = Color(0xFFFFFFFF),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF8FAFF),
    surfaceContainer = Color(0xFFF1F4FB),
    surfaceContainerHigh = Color(0xFFE9EEF8),
    surfaceContainerHighest = Color(0xFFE2E8F4),
    inverseSurface = Color(0xFF162033),
    inverseOnSurface = Color(0xFFF1F4FB),
    inversePrimary = Color(0xFFA9B8FF)
)

private val UfShapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(26.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun UfTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = Typography(),
        shapes = UfShapes,
        content = content
    )
}
