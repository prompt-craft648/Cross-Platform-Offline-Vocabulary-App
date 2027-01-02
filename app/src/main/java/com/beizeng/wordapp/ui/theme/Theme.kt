package com.beizeng.wordapp.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.beizeng.wordapp.model.FontScale
import com.beizeng.wordapp.model.ThemePreset

@Immutable
data class AppPalette(
    val isDark: Boolean,
    val bg: Color,
    val surface: Color,
    val surfaceSubtle: Color,
    val text: Color,
    val muted: Color,
    val border: Color,
    val learn: Color,
    val onLearn: Color,
    val learnSoft: Color,
    val review: Color,
    val onReview: Color,
    val reviewSoft: Color,
    val ok: Color,
    val onOk: Color,
    val okSoft: Color,
    val warn: Color,
    val warnSoft: Color,
    val danger: Color,
    val dangerSoft: Color,
    val heat0: Color,
    val heat1: Color,
    val heat2: Color,
    val heat3: Color,
    val heat4: Color,
)

private val LightPalette = AppPalette(
    isDark = false,
    bg = Color(0xFFF6F5F1),
    surface = Color(0xFFFFFFFF),
    surfaceSubtle = Color(0xFFF0EEE8),
    text = Color(0xFF1C1C1A),
    muted = Color(0xFF6B6A65),
    border = Color(0xFFE4E1D9),
    learn = Color(0xFF2563EB),
    onLearn = Color.White,
    learnSoft = Color(0xFFEBF2FF),
    review = Color(0xFF7C3AED),
    onReview = Color.White,
    reviewSoft = Color(0xFFF2ECFE),
    ok = Color(0xFF15803D),
    onOk = Color.White,
    okSoft = Color(0xFFE8F7EE),
    warn = Color(0xFFB45309),
    warnSoft = Color(0xFFFEF3E2),
    danger = Color(0xFFDC2626),
    dangerSoft = Color(0xFFFEECEC),
    heat0 = Color(0xFFECEAE3),
    heat1 = Color(0xFFC5E5CF),
    heat2 = Color(0xFF78CA96),
    heat3 = Color(0xFF2FA15D),
    heat4 = Color(0xFF157A3D),
)

private val SepiaPalette = AppPalette(
    isDark = false,
    bg = Color(0xFFF4ECD8),
    surface = Color(0xFFFBF6E9),
    surfaceSubtle = Color(0xFFEBE1C8),
    text = Color(0xFF3A2F20),
    muted = Color(0xFF786852),
    border = Color(0xFFDFD2B5),
    learn = Color(0xFF2B5EA7),
    onLearn = Color.White,
    learnSoft = Color(0xFFE4ECF7),
    review = Color(0xFF7A4B94),
    onReview = Color.White,
    reviewSoft = Color(0xFFF0E6F5),
    ok = Color(0xFF2F6F44),
    onOk = Color.White,
    okSoft = Color(0xFFE3F0E7),
    warn = Color(0xFFAD5D0F),
    warnSoft = Color(0xFFF8EAD5),
    danger = Color(0xFFB83227),
    dangerSoft = Color(0xFFF8E1DF),
    heat0 = Color(0xFFE5DAC0),
    heat1 = Color(0xFFC8DABA),
    heat2 = Color(0xFF8AB87E),
    heat3 = Color(0xFF4C8C54),
    heat4 = Color(0xFF2A6639),
)

private val DarkPalette = AppPalette(
    isDark = true,
    bg = Color(0xFF111317),
    surface = Color(0xFF191D24),
    surfaceSubtle = Color(0xFF232934),
    text = Color(0xFFF3F4F6),
    muted = Color(0xFF9CA3AF),
    border = Color(0xFF2C3340),
    learn = Color(0xFF60A5FA),
    onLearn = Color(0xFF0A192F),
    learnSoft = Color(0xFF1B2B44),
    review = Color(0xFFA78BFA),
    onReview = Color(0xFF1F1235),
    reviewSoft = Color(0xFF2B2246),
    ok = Color(0xFF4ADE80),
    onOk = Color(0xFF052014),
    okSoft = Color(0xFF173524),
    warn = Color(0xFFFBBF24),
    warnSoft = Color(0xFF392B15),
    danger = Color(0xFFF87171),
    dangerSoft = Color(0xFF3B1D20),
    heat0 = Color(0xFF222832),
    heat1 = Color(0xFF19422B),
    heat2 = Color(0xFF1E6A3E),
    heat3 = Color(0xFF2FA15D),
    heat4 = Color(0xFF56D487),
)

private val ForestPalette = AppPalette(
    isDark = true,
    bg = Color(0xFF0E1714),
    surface = Color(0xFF15221E),
    surfaceSubtle = Color(0xFF1E302A),
    text = Color(0xFFECF6F1),
    muted = Color(0xFF93AEA3),
    border = Color(0xFF273E36),
    learn = Color(0xFF5EEAD4),
    onLearn = Color(0xFF06201D),
    learnSoft = Color(0xFF153631),
    review = Color(0xFFC4B5FD),
    onReview = Color(0xFF1E1233),
    reviewSoft = Color(0xFF28223F),
    ok = Color(0xFF6EE7B7),
    onOk = Color(0xFF052014),
    okSoft = Color(0xFF173A2C),
    warn = Color(0xFFFCD34D),
    warnSoft = Color(0xFF3A2F15),
    danger = Color(0xFFFCA5A5),
    dangerSoft = Color(0xFF3C1E20),
    heat0 = Color(0xFF1E302A),
    heat1 = Color(0xFF194B38),
    heat2 = Color(0xFF207655),
    heat3 = Color(0xFF30AE7C),
    heat4 = Color(0xFF6EE7B7),
)

val LocalAppPalette = staticCompositionLocalOf { LightPalette }

object WordAppTheme {
    val palette: AppPalette
        @Composable get() = LocalAppPalette.current
}

@Composable
fun BeizengWordTheme(
    themeId: String,
    fontScaleId: String,
    content: @Composable () -> Unit,
) {
    val systemDark = isSystemInDarkTheme()
    val palette = when (ThemePreset.fromId(themeId)) {
        ThemePreset.LIGHT -> LightPalette
        ThemePreset.SEPIA -> SepiaPalette
        ThemePreset.DARK -> DarkPalette
        ThemePreset.FOREST -> ForestPalette
        ThemePreset.SYSTEM -> if (systemDark) DarkPalette else LightPalette
    }

    val scale = FontScale.fromId(fontScaleId).factor

    val colorScheme = remember(palette) {
        if (palette.isDark) {
            darkColorScheme(
                primary = palette.learn,
                onPrimary = palette.onLearn,
                primaryContainer = palette.learnSoft,
                onPrimaryContainer = palette.learn,
                secondary = palette.review,
                onSecondary = palette.onReview,
                secondaryContainer = palette.reviewSoft,
                onSecondaryContainer = palette.review,
                background = palette.bg,
                onBackground = palette.text,
                surface = palette.surface,
                onSurface = palette.text,
                surfaceVariant = palette.surfaceSubtle,
                onSurfaceVariant = palette.muted,
                outline = palette.border,
                error = palette.danger,
                errorContainer = palette.dangerSoft,
            )
        } else {
            lightColorScheme(
                primary = palette.learn,
                onPrimary = palette.onLearn,
                primaryContainer = palette.learnSoft,
                onPrimaryContainer = palette.learn,
                secondary = palette.review,
                onSecondary = palette.onReview,
                secondaryContainer = palette.reviewSoft,
                onSecondaryContainer = palette.review,
                background = palette.bg,
                onBackground = palette.text,
                surface = palette.surface,
                onSurface = palette.text,
                surfaceVariant = palette.surfaceSubtle,
                onSurfaceVariant = palette.muted,
                outline = palette.border,
                error = palette.danger,
                errorContainer = palette.dangerSoft,
            )
        }
    }

    val typography = remember(scale) {
        Typography(
            displaySmall = TextStyle(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = (34f * scale).sp,
                lineHeight = (40f * scale).sp,
                letterSpacing = (-0.4).sp,
            ),
            headlineMedium = TextStyle(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Bold,
                fontSize = (26f * scale).sp,
                lineHeight = (32f * scale).sp,
            ),
            headlineSmall = TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = (21f * scale).sp,
                lineHeight = (27f * scale).sp,
            ),
            titleLarge = TextStyle(
                fontWeight = FontWeight.Bold,
                fontSize = (18f * scale).sp,
                lineHeight = (24f * scale).sp,
            ),
            titleMedium = TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = (15.5f * scale).sp,
                lineHeight = (21f * scale).sp,
            ),
            titleSmall = TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = (13.5f * scale).sp,
                lineHeight = (19f * scale).sp,
            ),
            bodyLarge = TextStyle(
                fontWeight = FontWeight.Normal,
                fontSize = (15.5f * scale).sp,
                lineHeight = (23f * scale).sp,
            ),
            bodyMedium = TextStyle(
                fontWeight = FontWeight.Normal,
                fontSize = (14f * scale).sp,
                lineHeight = (20.5f * scale).sp,
            ),
            bodySmall = TextStyle(
                fontWeight = FontWeight.Normal,
                fontSize = (12.5f * scale).sp,
                lineHeight = (17.5f * scale).sp,
            ),
            labelLarge = TextStyle(
                fontWeight = FontWeight.SemiBold,
                fontSize = (13.5f * scale).sp,
                lineHeight = (18f * scale).sp,
            ),
            labelMedium = TextStyle(
                fontWeight = FontWeight.Medium,
                fontSize = (12f * scale).sp,
                lineHeight = (16f * scale).sp,
            ),
            labelSmall = TextStyle(
                fontWeight = FontWeight.Medium,
                fontSize = (11f * scale).sp,
                lineHeight = (14.5f * scale).sp,
            ),
        )
    }

    CompositionLocalProvider(LocalAppPalette provides palette) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = typography,
            content = content,
        )
    }
}
