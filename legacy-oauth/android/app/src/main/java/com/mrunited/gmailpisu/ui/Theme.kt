package com.mrunited.gmailpisu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color

val PastelBlue = Color(0xFFBFE3FF)
val PastelLavender = Color(0xFFE7D9FF)
val PastelPeach = Color(0xFFFFD9C2)
val Ink = Color(0xFF263238)
val AccentBlue = Color(0xFF4A90C4)
val AccentPeach = Color(0xFFF2A65A)

private val scheme = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    secondary = AccentPeach,
    onSecondary = Color.White,
    background = Color(0xFFFFF8F2),
    surface = Color.White,
    onSurface = Ink,
    onBackground = Ink
)

@Composable
fun GmailpisuTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, content = content)
}

@Composable
fun PastelBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(listOf(PastelBlue, PastelLavender, PastelPeach))
            )
    ) { content() }
}
