package app.oprygram.ui.theme

import android.os.Build
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

// Вампирская готическая палитра DamonGram · The Vampire Diaries (кроваво-красный + обсидиан)
val TgBgDark = Color(0xFF080203)
val TgSurfaceDark = Color(0xFF160509)
val TgElevatedDark = Color(0xFF26080F)
val TgHairlineDark = Color(0xFF611220)
val TgBluePrimary = Color(0xFFFF2A4B)
val TgBubbleOut = Color(0xFF7A0D20)
val TgTextPrimary = Color(0xFFFFF0F2)
val TgTextSecondary = Color(0xFFE0A8B2)
val StarGold = Color(0xFFFFCC66)

// Семантические алиасы для обратной совместимости экранов на единой Telegram-палитре
val BgObsidian = TgBgDark
val BgSurface = TgSurfaceDark
val BgElevated = TgElevatedDark
val BgHairline = TgHairlineDark
val GoldPrimary = TgBluePrimary
val GoldMuted = TgBubbleOut
val EmeraldOk = Color(0xFF34C759)
val CrimsonErr = Color(0xFFFF595A)
val TextPrimary = TgTextPrimary
val TextSecondary = TgTextSecondary

private val TelegramDarkColorScheme = darkColorScheme(
    primary = TgBluePrimary,
    onPrimary = TgBgDark,
    primaryContainer = TgBubbleOut,
    onPrimaryContainer = TgTextPrimary,
    secondary = TgBubbleOut,
    onSecondary = TgTextPrimary,
    secondaryContainer = TgElevatedDark,
    onSecondaryContainer = TgTextPrimary,
    background = TgBgDark,
    onBackground = TgTextPrimary,
    surface = TgSurfaceDark,
    onSurface = TgTextPrimary,
    surfaceVariant = TgElevatedDark,
    onSurfaceVariant = TgTextSecondary,
    outline = TgHairlineDark,
    error = CrimsonErr,
)

/** Аккуратная типографика в стиле Damon Salvatore (выразительные заголовки Serif + чистый Telegram UI Sans). */
val OpryGramTypography = Typography(
    headlineLarge = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.3).sp,
    ),
    headlineMedium = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.2).sp,
    ),
    headlineSmall = TextStyle(
        fontFamily = FontFamily.Serif,
        fontWeight = FontWeight.Medium,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 19.sp,
        lineHeight = 24.sp,
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
    ),
    titleSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelSmall = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 11.sp,
        lineHeight = 14.sp,
    ),
)

@Composable
fun OpryGramTheme(
    useDynamicColor: Boolean = true,
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val colorScheme = if (useDynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
        dynamicDarkColorScheme(context)
    } else {
        TelegramDarkColorScheme
    }
    MaterialTheme(
        colorScheme = colorScheme,
        typography = OpryGramTypography,
        content = content,
    )
}
