package dev.shallowdusty.oplusotastudio.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = Color(0xFF146850), onPrimary = Color.White,
    primaryContainer = Color(0xFFC2F1DD), onPrimaryContainer = Color(0xFF073B2D),
    secondary = Color(0xFF3D6257), onSecondary = Color.White,
    secondaryContainer = Color(0xFFDCEDE6), onSecondaryContainer = Color(0xFF1E4237),
    tertiary = Color(0xFF855919), tertiaryContainer = Color(0xFFF9E8CF), onTertiaryContainer = Color(0xFF553306),
    background = Color(0xFFEFF4F1), onBackground = Color(0xFF12241F),
    surface = Color(0xFFF8FBF9), onSurface = Color(0xFF14241F),
    surfaceVariant = Color(0xFFE0E9E4), onSurfaceVariant = Color(0xFF445750),
    surfaceContainerLow = Color(0xFFFFFFFF), surfaceContainer = Color(0xFFEAF1ED),
    surfaceContainerHigh = Color(0xFFE2EBE6), surfaceContainerHighest = Color(0xFFDCE7E0),
    outline = Color(0xFF73867D), outlineVariant = Color(0xFFCBD9D2),
)
private val DarkColors = darkColorScheme(
    primary = Color(0xFFA0EBCF), onPrimary = Color(0xFF0B3529),
    primaryContainer = Color(0xFF204A3E), onPrimaryContainer = Color(0xFFD5F9E9),
    secondary = Color(0xFFB0D4C7), onSecondary = Color(0xFF13372D),
    secondaryContainer = Color(0xFF243D36), onSecondaryContainer = Color(0xFFD7EDE4),
    tertiary = Color(0xFFFFCE88), tertiaryContainer = Color(0xFF48351E), onTertiaryContainer = Color(0xFFFFE5BF),
    background = Color(0xFF0D1718), onBackground = Color(0xFFE6F2EE),
    surface = Color(0xFF131E20), onSurface = Color(0xFFE6EFEC),
    surfaceVariant = Color(0xFF213330), onSurfaceVariant = Color(0xFFADBFBA),
    surfaceContainerLow = Color(0xFF172425), surfaceContainer = Color(0xFF1C2B2C),
    surfaceContainerHigh = Color(0xFF203433), surfaceContainerHighest = Color(0xFF28403C),
    outline = Color(0xFF758B85), outlineVariant = Color(0xFF324946),
)

private val BaseType = Typography()
private val StudioType = BaseType.copy(
    headlineLarge = BaseType.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
    headlineMedium = BaseType.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
    titleLarge = BaseType.titleLarge.copy(fontWeight = FontWeight.SemiBold),
    titleMedium = BaseType.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    labelLarge = BaseType.labelLarge.copy(fontWeight = FontWeight.SemiBold),
)
private val StudioShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

@Composable
fun OtaStudioTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    dynamicColor: Boolean = false,
    content: @Composable () -> Unit,
) {
    val colorScheme = when {
        dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
            val context = LocalContext.current
            if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
        }
        darkTheme -> DarkColors
        else -> LightColors
    }
    MaterialTheme(colorScheme = colorScheme, typography = StudioType, shapes = StudioShapes, content = content)
}
