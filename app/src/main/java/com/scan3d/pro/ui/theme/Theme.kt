package com.scan3d.pro.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val FieldDark = darkColorScheme(
    primary = Color(0xFF4FC3F7),
    onPrimary = Color(0xFF00212E),
    secondary = Color(0xFFFFB74D),
    onSecondary = Color(0xFF2B1A00),
    background = Color(0xFF0B0F14),
    onBackground = Color(0xFFE6EDF3),
    surface = Color(0xFF131A22),
    onSurface = Color(0xFFE6EDF3),
    surfaceVariant = Color(0xFF1C2630),
    onSurfaceVariant = Color(0xFFA9B6C3),
    error = Color(0xFFFF6B6B),
    onError = Color(0xFF2A0000),
)

@Composable
fun Scan3DTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = FieldDark, content = content)
}
