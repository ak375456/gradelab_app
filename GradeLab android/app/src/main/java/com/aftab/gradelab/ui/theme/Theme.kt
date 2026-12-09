package com.aftab.gradelab.ui.theme

import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val GradeLabColors = darkColorScheme(
    primary = Accent,
    onPrimary = Background,
    primaryContainer = AccentContainer,
    onPrimaryContainer = AccentOnContainer,
    secondary = TextSecondary,
    onSecondary = Background,
    secondaryContainer = AccentContainer,
    onSecondaryContainer = AccentOnContainer,
    background = Background,
    onBackground = TextPrimary,
    surface = Panel,
    onSurface = TextPrimary,
    surfaceVariant = Raised,
    surfaceContainerLowest = Viewer,
    surfaceContainerLow = Panel,
    surfaceContainer = Raised,
    surfaceContainerHigh = SurfaceHigh,
    surfaceContainerHighest = SurfaceHighest,
    onSurfaceVariant = TextSecondary,
    outline = Outline,
    outlineVariant = Outline,
)

@Composable
fun GradeLabTheme(content: @Composable () -> Unit) {
    MaterialExpressiveTheme(
        colorScheme = GradeLabColors,
        motionScheme = MotionScheme.expressive(),
        typography = Typography,
        content = content,
    )
}
