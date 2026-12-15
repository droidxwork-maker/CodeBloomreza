package com.example.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import com.example.localization.AppLanguage
import com.example.localization.LocalAppStrings
import com.example.localization.LocalizationRegistry

enum class ThemeMode { SYSTEM, LIGHT, DARK }
enum class FontScalePreset(val multiplier: Float) { SMALL(0.9f), MEDIUM(1.0f), LARGE(1.15f) }

@Immutable
data class AgentSemanticColors(
    val verified: Color,
    val warning: Color,
    val destructive: Color,
    val info: Color,
    val codeBackground: Color,
    val cardBorder: Color,
    val cardElevated: Color
)

val LocalIsDarkTheme = compositionLocalOf { false }

val LocalAgentColors = staticCompositionLocalOf {
    AgentSemanticColors(
        verified = VerifiedEmerald,
        warning = WarningAmber,
        destructive = DestructiveCoral,
        info = InfoCyan,
        codeBackground = CodeBgDark,
        cardBorder = SlateBorderDark,
        cardElevated = SlateCardElevatedDark
    )
}

private val AgentDarkColorScheme = darkColorScheme(
    primary = Teal80,
    onPrimary = Color(0xFF042F2E),
    primaryContainer = TealContainerDark,
    onPrimaryContainer = Color(0xFF99F6E4),
    secondary = Sky80,
    onSecondary = Color(0xFF082F49),
    secondaryContainer = Color(0xFF0C4A6E),
    onSecondaryContainer = Color(0xFFE0F2FE),
    tertiary = WarningAmber,
    background = SlateBgDark,
    onBackground = TextPrimaryDark,
    surface = SlateSurfaceDark,
    onSurface = TextPrimaryDark,
    surfaceVariant = SlateCardDark,
    onSurfaceVariant = TextSecondaryDark,
    outline = SlateBorderDark,
    error = DestructiveCoral,
    onError = Color.White
)

private val AgentLightColorScheme = lightColorScheme(
    primary = Teal40,
    onPrimary = Color.White,
    primaryContainer = TealContainerLight,
    onPrimaryContainer = Color(0xFF134E4A),
    secondary = Sky40,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF0C4A6E),
    tertiary = Color(0xFFD97706),
    background = AlabasterBgLight,
    onBackground = TextPrimaryLight,
    surface = PureWhiteSurface,
    onSurface = TextPrimaryLight,
    surfaceVariant = SlateCardLight,
    onSurfaceVariant = TextSecondaryLight,
    outline = SlateBorderLight,
    error = Color(0xFFDC2626),
    onError = Color.White
)

private val AgentShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(22.dp)
)

@Composable
private fun animateThemeColor(target: Color, animate: Boolean, label: String): Color {
    if (!animate) return target
    val color by animateColorAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 280, easing = FastOutSlowInEasing),
        label = label
    )
    return color
}

@Composable
private fun animateColorScheme(target: ColorScheme, animate: Boolean): ColorScheme {
    if (!animate) return target
    return target.copy(
        primary = animateThemeColor(target.primary, true, "primary"),
        onPrimary = animateThemeColor(target.onPrimary, true, "onPrimary"),
        primaryContainer = animateThemeColor(target.primaryContainer, true, "primaryContainer"),
        onPrimaryContainer = animateThemeColor(target.onPrimaryContainer, true, "onPrimaryContainer"),
        secondary = animateThemeColor(target.secondary, true, "secondary"),
        onSecondary = animateThemeColor(target.onSecondary, true, "onSecondary"),
        secondaryContainer = animateThemeColor(target.secondaryContainer, true, "secondaryContainer"),
        onSecondaryContainer = animateThemeColor(target.onSecondaryContainer, true, "onSecondaryContainer"),
        tertiary = animateThemeColor(target.tertiary, true, "tertiary"),
        background = animateThemeColor(target.background, true, "background"),
        onBackground = animateThemeColor(target.onBackground, true, "onBackground"),
        surface = animateThemeColor(target.surface, true, "surface"),
        onSurface = animateThemeColor(target.onSurface, true, "onSurface"),
        surfaceVariant = animateThemeColor(target.surfaceVariant, true, "surfaceVariant"),
        onSurfaceVariant = animateThemeColor(target.onSurfaceVariant, true, "onSurfaceVariant"),
        surfaceContainerLowest = animateThemeColor(target.surfaceContainerLowest, true, "scLowest"),
        surfaceContainerLow = animateThemeColor(target.surfaceContainerLow, true, "scLow"),
        surfaceContainer = animateThemeColor(target.surfaceContainer, true, "sc"),
        surfaceContainerHigh = animateThemeColor(target.surfaceContainerHigh, true, "scHigh"),
        surfaceContainerHighest = animateThemeColor(target.surfaceContainerHighest, true, "scHighest"),
        outline = animateThemeColor(target.outline, true, "outline"),
        outlineVariant = animateThemeColor(target.outlineVariant, true, "outlineVariant"),
        error = animateThemeColor(target.error, true, "error"),
        onError = animateThemeColor(target.onError, true, "onError")
    )
}

@Composable
fun MyPersonalAgentTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    language: AppLanguage = AppLanguage.SYSTEM_DEFAULT,
    fontScale: FontScalePreset = FontScalePreset.MEDIUM,
    animationsEnabled: Boolean = true,
    content: @Composable () -> Unit
) {
    val darkTheme = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val effectiveLanguage = AppLanguage.resolveEffective(language)
    val layoutDirection = if (effectiveLanguage.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val strings = LocalizationRegistry.getStrings(effectiveLanguage)
    val typography = buildAgentTypography(effectiveLanguage.isRtl, fontScale.multiplier)

    val targetSemantic = if (darkTheme) {
        AgentSemanticColors(
            verified = VerifiedEmerald,
            warning = WarningAmber,
            destructive = DestructiveCoral,
            info = InfoCyan,
            codeBackground = CodeBgDark,
            cardBorder = SlateBorderDark,
            cardElevated = SlateCardElevatedDark
        )
    } else {
        AgentSemanticColors(
            verified = Color(0xFF059669),
            warning = Color(0xFFD97706),
            destructive = Color(0xFFDC2626),
            info = Color(0xFF0284C7),
            codeBackground = CodeBgLight,
            cardBorder = SlateBorderLight,
            cardElevated = Color(0xFFFFFFFF)
        )
    }

    val animatedSemantic = AgentSemanticColors(
        verified = animateThemeColor(targetSemantic.verified, animationsEnabled, "verified"),
        warning = animateThemeColor(targetSemantic.warning, animationsEnabled, "warning"),
        destructive = animateThemeColor(targetSemantic.destructive, animationsEnabled, "destructive"),
        info = animateThemeColor(targetSemantic.info, animationsEnabled, "info"),
        codeBackground = animateThemeColor(targetSemantic.codeBackground, animationsEnabled, "codeBg"),
        cardBorder = animateThemeColor(targetSemantic.cardBorder, animationsEnabled, "cardBorder"),
        cardElevated = animateThemeColor(targetSemantic.cardElevated, animationsEnabled, "cardElevated")
    )

    val animatedColorScheme = animateColorScheme(
        target = if (darkTheme) AgentDarkColorScheme else AgentLightColorScheme,
        animate = animationsEnabled
    )

    CompositionLocalProvider(
        LocalLayoutDirection provides layoutDirection,
        LocalAppStrings provides strings,
        LocalAgentColors provides animatedSemantic,
        LocalIsDarkTheme provides darkTheme
    ) {
        MaterialTheme(
            colorScheme = animatedColorScheme,
            typography = typography,
            shapes = AgentShapes,
            content = content
        )
    }
}
