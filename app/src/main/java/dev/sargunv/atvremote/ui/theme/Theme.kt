package dev.sargunv.atvremote.ui.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

private val TheaterDarkColors =
  darkColorScheme(
    primary = Color(0xFF93B8FF),
    onPrimary = Color(0xFF002D6B),
    primaryContainer = Color(0xFF17448E),
    onPrimaryContainer = Color(0xFFD9E2FF),
    secondary = Color(0xFFB7C6E0),
    onSecondary = Color(0xFF223146),
    secondaryContainer = Color(0xFF334259),
    onSecondaryContainer = Color(0xFFD5E3FF),
    tertiary = Color(0xFFDDBAF4),
    onTertiary = Color(0xFF3F2355),
    tertiaryContainer = Color(0xFF573A6E),
    onTertiaryContainer = Color(0xFFF4DCFF),
    background = Color(0xFF0E1014),
    onBackground = Color(0xFFE6E8EE),
    surface = Color(0xFF0E1014),
    onSurface = Color(0xFFE6E8EE),
    surfaceVariant = Color(0xFF1C2028),
    onSurfaceVariant = Color(0xFFBFC6D4),
    surfaceContainerLowest = Color(0xFF090B0E),
    surfaceContainerLow = Color(0xFF14171D),
    surfaceContainer = Color(0xFF191D25),
    surfaceContainerHigh = Color(0xFF222731),
    surfaceContainerHighest = Color(0xFF2B313D),
    outline = Color(0xFF424A59),
    outlineVariant = Color(0xFF2C323E),
    error = Color(0xFFFFB4AB),
    onError = Color(0xFF690005),
    errorContainer = Color(0xFF93000A),
    onErrorContainer = Color(0xFFFFDAD6),
  )

private val TheaterLightColors =
  lightColorScheme(
    primary = Color(0xFF2356B5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD9E2FF),
    onPrimaryContainer = Color(0xFF001945),
    secondary = Color(0xFF4D5D77),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFD4E3FF),
    onSecondaryContainer = Color(0xFF0A1C32),
    tertiary = Color(0xFF6D4F85),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFF3DCFF),
    onTertiaryContainer = Color(0xFF270B3E),
    background = Color(0xFFF7F8FC),
    onBackground = Color(0xFF181B21),
    surface = Color(0xFFF7F8FC),
    onSurface = Color(0xFF181B21),
    surfaceVariant = Color(0xFFE2E6F0),
    onSurfaceVariant = Color(0xFF434854),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF1F3F9),
    surfaceContainer = Color(0xFFEBEEF5),
    surfaceContainerHigh = Color(0xFFE5E9F1),
    surfaceContainerHighest = Color(0xFFDFE3EC),
    outline = Color(0xFF737987),
    outlineVariant = Color(0xFFC3C7D4),
  )

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun AtvRemoteTheme(
  darkTheme: Boolean = isSystemInDarkTheme(),
  dynamicColor: Boolean = true,
  content: @Composable () -> Unit,
) {
  val context = LocalContext.current
  val colorScheme =
    when {
      dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
        if (darkTheme) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
      }
      darkTheme -> TheaterDarkColors
      else -> TheaterLightColors
    }

  MaterialExpressiveTheme(
    colorScheme = colorScheme,
    motionScheme = MotionScheme.expressive(),
    content = content,
  )
}
