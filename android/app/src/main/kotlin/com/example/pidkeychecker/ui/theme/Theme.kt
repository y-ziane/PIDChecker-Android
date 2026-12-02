package com.example.pidkeychecker.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val FluentDarkColorScheme = darkColorScheme(
    primary = FluentBrandBg,
    onPrimary = FluentText,
    primaryContainer = FluentBrandBg,
    onPrimaryContainer = FluentText,
    secondary = FluentAccent,
    onSecondary = FluentBg,
    background = FluentBg,
    onBackground = FluentText,
    surface = FluentSurface,
    onSurface = FluentText,
    surfaceVariant = FluentSurfaceElevated,
    onSurfaceVariant = FluentMuted,
    outline = FluentStroke,
    outlineVariant = FluentStrokeSubtle,
    error = FluentDanger,
    onError = FluentText,
)

@Composable
fun PIDKeyCheckerTheme(
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = FluentDarkColorScheme,
        typography = Typography,
        content = content,
    )
}
