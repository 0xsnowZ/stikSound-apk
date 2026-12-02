package app.stiksound.core.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val StikDarkColorScheme = darkColorScheme(
    primary = StikColors.Accent,
    onPrimary = StikColors.OnAccent,
    secondary = StikColors.AccentDark,
    onSecondary = StikColors.Text,
    background = StikColors.Bg,
    onBackground = StikColors.Text,
    surface = StikColors.Surface,
    onSurface = StikColors.Text,
    surfaceVariant = StikColors.SurfaceElevated,
    onSurfaceVariant = StikColors.Muted,
    outline = StikColors.Border,
    error = StikColors.Danger,
    onError = StikColors.Text,
)

@Composable
fun StikSoundTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = StikDarkColorScheme,
        content = content,
    )
}
