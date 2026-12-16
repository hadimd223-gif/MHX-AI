package com.mhx.panel.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Scheme = darkColorScheme(
    primary = Color(0xFF35D9F5),
    secondary = Color(0xFFFF743D),
    background = Color(0xFF07111D),
    surface = Color(0xFF142638)
)

@Composable
fun MhxTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, content = content)
}
