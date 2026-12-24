package com.mrunited.gmailpisu.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// Palet pastel keluarga Musepisu: biru muda -> lavender -> peach,
// dengan biru utama yang lebih tegas seperti contoh tampilan user.
val PastelBlue = Color(0xFFBFE3FF)
val PastelLavender = Color(0xFFE7D9FF)
val PastelPeach = Color(0xFFFFD9C2)
val Ink = Color(0xFF16283C)
val InkSoft = Color(0xFF5A6B7D)
val AccentBlue = Color(0xFF1B7FE0)
val AccentBlueDeep = Color(0xFF0B5FC0)
val AccentPeach = Color(0xFFF2A65A)
val BadgePink = Color(0xFFFF4D7E)
val OtpChipBg = Color(0xFFFFE8C7)
val OtpInk = Color(0xFF9A5B00)
val CardWhite = Color(0xF2FFFFFF)

private val scheme = lightColorScheme(
    primary = AccentBlue,
    onPrimary = Color.White,
    secondary = AccentPeach,
    onSecondary = Color.White,
    background = Color(0xFFFFF8F2),
    surface = Color.White,
    onSurface = Ink,
    onBackground = Ink,
    outline = Color(0xFFC9D8E8)
)

private val shapes = Shapes(
    extraSmall = RoundedCornerShape(10.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(18.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(28.dp)
)

private val typography = Typography(
    headlineMedium = TextStyle(fontSize = 30.sp, fontWeight = FontWeight.ExtraBold),
    titleLarge = TextStyle(fontSize = 22.sp, fontWeight = FontWeight.Bold),
    titleMedium = TextStyle(fontSize = 17.sp, fontWeight = FontWeight.Bold),
    bodyLarge = TextStyle(fontSize = 16.sp),
    bodyMedium = TextStyle(fontSize = 14.sp),
    bodySmall = TextStyle(fontSize = 12.5.sp)
)

@Composable
fun GmailpisuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = scheme,
        shapes = shapes,
        typography = typography,
        content = content
    )
}

@Composable
fun PastelBackground(content: @Composable () -> Unit) {
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    listOf(
                        Color(0xFFD6EEFF),
                        PastelBlue,
                        PastelLavender,
                        PastelPeach
                    )
                )
            )
    ) { content() }
}

/** Gradien biru utama untuk tombol besar Semua Inbox dan chip terpilih. */
val BlueGradient = Brush.horizontalGradient(
    listOf(Color(0xFF2E9BFF), AccentBlue, AccentBlueDeep)
)

/**
 * Warna avatar/label per akun: pasangan gradien tetap berdasarkan
 * hash email/id, jadi akun yang sama selalu warna yang sama di
 * daftar akun, label Semua Inbox, dan pratinjau. Digambar sebagai
 * lingkaran gradien + inisial, tanpa bitmap, ringan di HP lemah.
 */
private val AccountPalettes: List<Pair<Color, Color>> = listOf(
    Color(0xFF2E9BFF) to Color(0xFF0B5FC0), // biru
    Color(0xFFFF5E9C) to Color(0xFFD6336C), // merah muda
    Color(0xFF2FD4A7) to Color(0xFF0E9F7A), // hijau toska
    Color(0xFFFFB03A) to Color(0xFFF2762E), // oranye
    Color(0xFF9B7BFF) to Color(0xFF6C4BD8), // ungu
    Color(0xFF38C6D9) to Color(0xFF1B8FA6), // sian
    Color(0xFFFF7A6B) to Color(0xFFE84A3C), // koral
    Color(0xFF7BC96F) to Color(0xFF3E9B4F)  // hijau daun
)

fun accountPalette(key: String): Pair<Color, Color> {
    val index = ((key.lowercase().hashCode() % AccountPalettes.size) +
        AccountPalettes.size) % AccountPalettes.size
    return AccountPalettes[index]
}

fun accountBrush(key: String): Brush {
    val (start, end) = accountPalette(key)
    return Brush.linearGradient(listOf(start, end))
}

fun accountColor(key: String): Color = accountPalette(key).second
