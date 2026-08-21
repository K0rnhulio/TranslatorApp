package com.example.translator.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val TableBg = Color(0xFF0B0F14)
val CenterBar = Color(0xFF121820)
val EnglishAccent = Color(0xFF7EB6FF)
val EnglishSurface = Color(0xFF132033)
val VietnameseAccent = Color(0xFFF0B429)
val VietnameseSurface = Color(0xFF24180A)
val RecordingRed = Color(0xFFFF3B30)
val ProcessingAmber = Color(0xFFFFC107)
val PlayingTeal = Color(0xFF3DDC97)
val TextPrimary = Color(0xFFF5F7FA)
val TextMuted = Color(0xFF9AA6B2)
val LockedDim = Color(0x66000000)

private val scheme = darkColorScheme(
    background = TableBg,
    surface = TableBg,
    onBackground = TextPrimary,
    onSurface = TextPrimary,
    primary = EnglishAccent,
    secondary = VietnameseAccent,
)

@Composable
fun TranslatorTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        content = content,
    )
}
