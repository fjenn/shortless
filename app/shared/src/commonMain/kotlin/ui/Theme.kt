package tech.opena.sanscroll.ui

import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.IndicationNodeFactory
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.interaction.InteractionSource
import androidx.compose.foundation.interaction.PressInteraction
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalRippleConfiguration
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.ContentDrawScope
import androidx.compose.ui.node.DelegatableNode
import androidx.compose.ui.node.DrawModifierNode
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.Font
import tech.opena.sanscroll.res.*

/** Ink on bone paper by day, cream on near-black by night. Colour comes from the app icons only. */
@Immutable
data class Palette(
    val background: Color,
    val surface: Color,
    /** Text and marks. */
    val ink: Color,
    val warning: Color,
    val danger: Color,
    val isDark: Boolean,
) {
    val muted: Color get() = ink.copy(alpha = 0.62f)
    val hairline: Color get() = ink.copy(alpha = 0.12f)
}

private val Day = Palette(
    background = Color(0xFFF7F4EC),
    surface = Color(0xFFEEEAE0),
    ink = Color(0xFF141411),
    warning = Color(0xFF8A5A00),
    danger = Color(0xFFD4301F),
    isDark = false,
)

private val Night = Palette(
    background = Color(0xFF161512),
    surface = Color(0xFF201F1B),
    ink = Color(0xFFFFFFF9),
    warning = Color(0xFFFFD166),
    danger = Color(0xFFFF7A6B),
    isDark = true,
)

private class Fonts(val sans: FontFamily, val serif: FontFamily)

private val LocalPalette = staticCompositionLocalOf { Day }
private val LocalFonts = staticCompositionLocalOf { Fonts(FontFamily.SansSerif, FontFamily.Serif) }

object Theme {
    val colors: Palette
        @Composable @ReadOnlyComposable get() = LocalPalette.current

    /** Only for switches, where a state colour is needed. */
    val Green = Color(0xFF36A55A)

    @Composable @ReadOnlyComposable
    fun serif(size: TextUnit) = TextStyle(fontFamily = LocalFonts.current.serif, fontSize = display(size), fontFeatureSettings = "lnum, tnum")

    /** Already large, so it follows the phone's text size only up to 1.15 times, the same on both phones. */
    @Composable @ReadOnlyComposable
    fun display(size: TextUnit): TextUnit = with(LocalDensity.current) {
        (size.value * fontScale.coerceAtMost(1.15f)).dp.toSp()
    }

    @Composable @ReadOnlyComposable
    fun text(size: TextUnit, medium: Boolean = false) = TextStyle(
        fontFamily = LocalFonts.current.sans,
        fontSize = size,
        fontWeight = if (medium) FontWeight.Medium else FontWeight.Normal,
        letterSpacing = (-0.011).em,
    )

    /** The wide lowercase wordmark. */
    val wordmark: TextStyle
        @Composable @ReadOnlyComposable get() = TextStyle(
            fontFamily = LocalFonts.current.sans,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            letterSpacing = 0.08.em,
        )

    /** Small uppercase label for section headers. */
    val eyebrow: TextStyle
        @Composable @ReadOnlyComposable get() = TextStyle(
            fontFamily = LocalFonts.current.sans,
            fontWeight = FontWeight.SemiBold,
            fontSize = 10.sp,
            letterSpacing = 0.2.em,
        )
}

/** Rows darken a little under a finger, the same on both systems. */
private data class PressTint(private val ink: Color) : IndicationNodeFactory {
    override fun create(interactionSource: InteractionSource): DelegatableNode = Node(interactionSource, ink)

    private class Node(private val touches: InteractionSource, private val ink: Color) : Modifier.Node(), DrawModifierNode {
        private val strength = Animatable(0f)

        override fun onAttach() {
            coroutineScope.launch {
                touches.interactions.collect {
                    when (it) {
                        is PressInteraction.Press -> launch { strength.animateTo(1f, tween(60)) }
                        is PressInteraction.Release, is PressInteraction.Cancel -> launch { strength.animateTo(0f, tween(220)) }
                    }
                }
            }
        }

        override fun ContentDrawScope.draw() {
            drawContent()
            if (strength.value > 0f) drawRect(ink.copy(alpha = 0.07f * strength.value))
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SanscrollTheme(dark: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    val p = if (dark) Night else Day
    val sans = FontFamily(
        Font(Res.font.inter_regular, FontWeight.Normal),
        Font(Res.font.inter_medium, FontWeight.Medium),
        Font(Res.font.inter_semibold, FontWeight.SemiBold),
        Font(Res.font.inter_bold, FontWeight.Bold),
    )
    val fonts = Fonts(sans, FontFamily(Font(Res.font.newsreader_display)))
    fun style(size: Int, line: Int, weight: FontWeight = FontWeight.Normal) =
        TextStyle(fontFamily = sans, fontWeight = weight, fontSize = size.sp, lineHeight = line.sp)

    val scheme = (if (dark) darkColorScheme() else lightColorScheme()).copy(
        primary = p.ink,
        onPrimary = p.background,
        background = p.background,
        onBackground = p.ink,
        surface = p.background,
        onSurface = p.ink,
        surfaceVariant = p.surface,
        onSurfaceVariant = p.muted,
        surfaceTint = p.surface,
        surfaceContainerLow = p.surface,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surface,
        surfaceContainerHighest = p.surface,
        outline = p.muted,
        outlineVariant = p.hairline,
        error = p.danger,
        onError = p.background,
    )
    val type = Typography(
        titleLarge = style(20, 26, FontWeight.Medium),
        titleMedium = style(17, 22, FontWeight.Medium),
        titleSmall = style(16, 22, FontWeight.Medium),
        bodyLarge = style(16, 22),
        bodyMedium = style(14, 20),
        bodySmall = style(13, 18),
        labelLarge = style(16, 20, FontWeight.Medium),
        labelMedium = style(13, 17, FontWeight.Medium),
        labelSmall = style(12, 16, FontWeight.Medium),
    )
    CompositionLocalProvider(LocalPalette provides p, LocalFonts provides fonts) {
        MaterialTheme(colorScheme = scheme, typography = type) {
            CompositionLocalProvider(
                LocalIndication provides PressTint(p.ink),
                LocalRippleConfiguration provides null,
                content = content,
            )
        }
    }
}
