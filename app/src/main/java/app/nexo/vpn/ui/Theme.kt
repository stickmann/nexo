package app.nexo.vpn.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Bg = Color(0xFF0E1220)
val Surface1 = Color(0xFF171C2E)
val Surface2 = Color(0xFF20263B)
val Accent = Color(0xFF4F7CFF)
val Green = Color(0xFF22C55E)
val Amber = Color(0xFFF59E0B)
val Red = Color(0xFFEF4444)
val Muted = Color(0xFF8A93AD)

@Composable
fun NexoTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = darkColorScheme(
            primary = Accent,
            onPrimary = Color.White,
            background = Bg,
            onBackground = Color.White,
            surface = Bg,
            onSurface = Color.White,
            surfaceVariant = Surface1,
            onSurfaceVariant = Muted,
            surfaceContainer = Surface1,
            surfaceContainerHigh = Surface2,
            surfaceContainerHighest = Surface2,
            secondaryContainer = Accent.copy(alpha = 0.25f),
            error = Red,
        ),
        content = content,
    )
}
