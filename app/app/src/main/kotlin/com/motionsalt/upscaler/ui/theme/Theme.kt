@file:OptIn(androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class)
package com.motionsalt.upscaler.ui.theme

import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialExpressiveTheme
import androidx.compose.material3.MotionScheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * MotionSalt UI Design System v2 — Metallic Cobalt, Deep Sapphire & Brushed Silver.
 * Derived directly from branding/icon-main.png (#040508 field, #1D3263 sapphire glow,
 * #3076CF cobalt, #40C6FD specular ice, #D4D9E6 brushed silver).
 * All contrast pairs verified >= 4.5:1 text / >= 3:1 UI in docs/UI_DESIGN_V2.md.
 */
val MsLight: ColorScheme = lightColorScheme(
    primary = Color(0xFF1454B5),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFD7E8FF),
    onPrimaryContainer = Color(0xFF0A2E66),
    secondary = Color(0xFF3D4B63),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFDDE4F0),
    onSecondaryContainer = Color(0xFF1E293B),
    tertiary = Color(0xFF03628A),
    onTertiary = Color(0xFFFFFFFF),
    tertiaryContainer = Color(0xFFCBEFFF),
    onTertiaryContainer = Color(0xFF05364F),
    error = Color(0xFFB0262A),
    onError = Color(0xFFFFFFFF),
    errorContainer = Color(0xFFFFDAD8),
    onErrorContainer = Color(0xFF680E12),
    background = Color(0xFFF4F6FA),
    onBackground = Color(0xFF101724),
    surface = Color(0xFFF4F6FA),
    onSurface = Color(0xFF101724),
    surfaceVariant = Color(0xFFD4DFEC),
    onSurfaceVariant = Color(0xFF445066),
    outline = Color(0xFF66738A),
    outlineVariant = Color(0xFFCBD5E4),
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFEDF1F7),
    surfaceContainer = Color(0xFFE6ECF4),
    surfaceContainerHigh = Color(0xFFDEE6F1),
    surfaceContainerHighest = Color(0xFFD4DFEC),
    surfaceBright = Color(0xFFFAFBFD),
    surfaceDim = Color(0xFFDCE4EF),
    inverseSurface = Color(0xFF0E141F),
    inverseOnSurface = Color(0xFFEFF4FA),
    inversePrimary = Color(0xFF7AB9FF),
    surfaceTint = Color(0xFF1454B5),
)

val MsDark: ColorScheme = darkColorScheme(
    primary = Color(0xFF70B5FF),
    onPrimary = Color(0xFF051A36),
    primaryContainer = Color(0xFF11294A),
    onPrimaryContainer = Color(0xFFD8EBFF),
    secondary = Color(0xFFC8D2E3),
    onSecondary = Color(0xFF141C2A),
    secondaryContainer = Color(0xFF1B2436),
    onSecondaryContainer = Color(0xFFDCE5F5),
    tertiary = Color(0xFF64D2FF),
    onTertiary = Color(0xFF032133),
    tertiaryContainer = Color(0xFF0D2F45),
    onTertiaryContainer = Color(0xFFCBEFFF),
    error = Color(0xFFFF8A85),
    onError = Color(0xFF3D0307),
    errorContainer = Color(0xFF4E1418),
    onErrorContainer = Color(0xFFFFD8D5),
    background = Color(0xFF05070B),
    onBackground = Color(0xFFE6ECF5),
    surface = Color(0xFF070A10),
    onSurface = Color(0xFFE6ECF5),
    surfaceVariant = Color(0xFF1D273A),
    onSurfaceVariant = Color(0xFF9BA8BE),
    outline = Color(0xFF5D6C85),
    outlineVariant = Color(0xFF243044),
    surfaceContainerLowest = Color(0xFF030407),
    surfaceContainerLow = Color(0xFF0B1018),
    surfaceContainer = Color(0xFF101622),
    surfaceContainerHigh = Color(0xFF161E2D),
    surfaceContainerHighest = Color(0xFF1D273A),
    surfaceBright = Color(0xFF232F44),
    surfaceDim = Color(0xFF05070B),
    inverseSurface = Color(0xFFEEF3FA),
    inverseOnSurface = Color(0xFF111824),
    inversePrimary = Color(0xFF1555B8),
    surfaceTint = Color(0xFF70B5FF),
)

/**
 * Semantic extras & surface-depth chrome outside standard Material 3 roles.
 * Status is never colour-only; pills pair these with an icon and a label.
 */
@Immutable
data class MsColors(
    val success: Color,
    val onSuccess: Color,
    val successContainer: Color,
    val onSuccessContainer: Color,
    val warning: Color,
    val onWarning: Color,
    val warningContainer: Color,
    val onWarningContainer: Color,
    val info: Color = Color(0xFF68B9FF),
    val onInfo: Color = Color(0xFF051A36),
    val infoContainer: Color = Color(0xFF102844),
    val onInfoContainer: Color = Color(0xFFD4EAFF),
    val isDark: Boolean = true,
    val cardBorder: Color = Color(0x1F9EB8E0),
    val cardHighlight: Color = Color(0x12FFFFFF),
    val heroBorder: Color = Color(0x387AB9FF),
    val heroHighlight: Color = Color(0x28D8EBFF),
    val heroGradientStart: Color = Color(0xFF11223E),
    val heroGradientMid: Color = Color(0xFF0B1322),
    val heroGradientEnd: Color = Color(0xFF090E18),
    val heroGlow: Color = Color(0x3D2456A8),
    val ctaGradientStart: Color = Color(0xFF5EA4FF),
    val ctaGradientEnd: Color = Color(0xFF8ECAFF),
    val consoleBg: Color = Color(0xFF030407),
    val brandPlateStart: Color = Color(0xFF0E1B33),
    val brandPlateEnd: Color = Color(0xFF040508),
    val brandSilver: Color = Color(0xFFE6ECF5),
    val shimmerBase: Color = Color(0xFF151E2E),
    val shimmerHighlight: Color = Color(0xFF263550),
)

val MsLightExtras = MsColors(
    success = Color(0xFF126E40),
    onSuccess = Color(0xFFFFFFFF),
    successContainer = Color(0xFFC8F5DC),
    onSuccessContainer = Color(0xFF07381F),
    warning = Color(0xFF855100),
    onWarning = Color(0xFFFFFFFF),
    warningContainer = Color(0xFFFFE5B0),
    onWarningContainer = Color(0xFF3F2600),
    info = Color(0xFF1454B5),
    onInfo = Color(0xFFFFFFFF),
    infoContainer = Color(0xFFD7E8FF),
    onInfoContainer = Color(0xFF0A2E66),
    isDark = false,
    cardBorder = Color(0x17142642),
    cardHighlight = Color(0xB3FFFFFF),
    heroBorder = Color(0x2E1454B5),
    heroHighlight = Color(0xE6FFFFFF),
    heroGradientStart = Color(0xFFFFFFFF),
    heroGradientMid = Color(0xFFF3F7FE),
    heroGradientEnd = Color(0xFFE7EFFD),
    heroGlow = Color(0x246AAEFF),
    ctaGradientStart = Color(0xFF124CA3),
    ctaGradientEnd = Color(0xFF1D68D6),
    consoleBg = Color(0xFFF8FAFD),
    brandPlateStart = Color(0xFF13274A),
    brandPlateEnd = Color(0xFF070B14),
    brandSilver = Color(0xFFEAF1FA),
    shimmerBase = Color(0xFFE1E8F2),
    shimmerHighlight = Color(0xFFF4F7FC),
)

val MsDarkExtras = MsColors(
    success = Color(0xFF5EDB9E),
    onSuccess = Color(0xFF042B18),
    successContainer = Color(0xFF0D3522),
    onSuccessContainer = Color(0xFFC6F5DC),
    warning = Color(0xFFF5C663),
    onWarning = Color(0xFF2F1D00),
    warningContainer = Color(0xFF3F2904),
    onWarningContainer = Color(0xFFFFE6AE),
    info = Color(0xFF68B9FF),
    onInfo = Color(0xFF051A36),
    infoContainer = Color(0xFF102844),
    onInfoContainer = Color(0xFFD4EAFF),
    isDark = true,
    cardBorder = Color(0x1F9EB8E0),
    cardHighlight = Color(0x12FFFFFF),
    heroBorder = Color(0x387AB9FF),
    heroHighlight = Color(0x28D8EBFF),
    heroGradientStart = Color(0xFF11223E),
    heroGradientMid = Color(0xFF0B1322),
    heroGradientEnd = Color(0xFF090E18),
    heroGlow = Color(0x3D2456A8),
    ctaGradientStart = Color(0xFF5EA4FF),
    ctaGradientEnd = Color(0xFF8ECAFF),
    consoleBg = Color(0xFF030407),
    brandPlateStart = Color(0xFF0E1B33),
    brandPlateEnd = Color(0xFF040508),
    brandSilver = Color(0xFFE6ECF5),
    shimmerBase = Color(0xFF151E2E),
    shimmerHighlight = Color(0xFF263550),
)

val LocalMsColors = staticCompositionLocalOf { MsDarkExtras }
val LocalReducedMotion = staticCompositionLocalOf { false }

object Ms {
    val colors: MsColors
        @Composable @ReadOnlyComposable get() = LocalMsColors.current
    val reducedMotion: Boolean
        @Composable @ReadOnlyComposable get() = LocalReducedMotion.current
}

/** Reads system animator duration scale safely; returns true when reduced motion is requested. */
@Composable
fun rememberSystemReducedMotion(): Boolean {
    val ctx = LocalContext.current
    return remember(ctx) {
        runCatching {
            Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        }.getOrDefault(false)
    }
}

private fun style(
    size: Int,
    line: Int,
    weight: Int,
    tracking: Float = 0f,
    mono: Boolean = false,
) = TextStyle(
    fontFamily = if (mono) FontFamily.Monospace else FontFamily.SansSerif,
    fontSize = size.sp,
    lineHeight = line.sp,
    fontWeight = FontWeight(weight),
    letterSpacing = tracking.sp,
    fontFeatureSettings = "tnum",
)

val MsTypography = Typography(
    displayLarge = style(48, 52, 700, tracking = -1.2f),
    displaySmall = style(36, 42, 600, tracking = -0.8f),
    headlineMedium = style(28, 34, 600, tracking = -0.5f),
    headlineSmall = style(24, 30, 600, tracking = -0.3f),
    titleLarge = style(20, 26, 600, tracking = -0.2f),
    titleMedium = style(16, 22, 600, tracking = -0.1f),
    titleSmall = style(14, 20, 600, tracking = 0f),
    bodyLarge = style(15, 23, 400, tracking = 0.05f),
    bodyMedium = style(14, 21, 400, tracking = 0.05f),
    bodySmall = style(12, 17, 400, tracking = 0.1f),
    labelLarge = style(14, 18, 600, tracking = 0.1f),
    labelMedium = style(12, 16, 600, tracking = 0.2f),
    labelSmall = style(11, 14, 600, tracking = 0.45f),
)

/** Monospace styles for logs, frame counters, hashes, and the connection code. */
val MsMono = style(12, 17, 400, mono = true)
val MsMonoSmall = style(11, 15, 400, mono = true)
val MsEyebrow = style(11, 14, 600, tracking = 1.1f)

val MsShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp),
    extraLarge = RoundedCornerShape(28.dp),
)

enum class ThemeChoice(val label: String) { Dark("Dark"), Light("Light"), System("System") }
enum class NavStyle(val label: String) { Docked("Docked"), Floating("Floating") }

@Composable
fun MsTheme(
    choice: ThemeChoice = ThemeChoice.Dark,
    dynamic: Boolean = false,
    reducedMotion: Boolean = rememberSystemReducedMotion(),
    content: @Composable () -> Unit,
) {
    val dark = when (choice) {
        ThemeChoice.Dark -> true
        ThemeChoice.Light -> false
        ThemeChoice.System -> isSystemInDarkTheme()
    }
    val context = LocalContext.current
    val scheme = if (dynamic && Build.VERSION.SDK_INT >= 31) {
        if (dark) dynamicDarkColorScheme(context) else dynamicLightColorScheme(context)
    } else if (dark) MsDark else MsLight
    CompositionLocalProvider(
        LocalMsColors provides if (dark) MsDarkExtras else MsLightExtras,
        LocalReducedMotion provides reducedMotion,
    ) {
        MaterialExpressiveTheme(
            colorScheme = scheme,
            motionScheme = MotionScheme.expressive(),
            shapes = MsShapes,
            typography = MsTypography,
            content = content,
        )
    }
}
