package studio.ai.buh.ui.theme

import android.content.Context
import android.graphics.Typeface
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.AndroidFont
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontLoadingStrategy
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.ai.buh.R
import studio.ai.buh.logic.AccentColors
import studio.ai.buh.model.VisualStyle

/** Tailwind stone palette used throughout the web app. */
object Stone {
    val s50 = Color(0xFFFAFAF9)
    val s100 = Color(0xFFF5F5F4)
    val s200 = Color(0xFFE7E5E4)
    val s300 = Color(0xFFD6D3D1)
    val s400 = Color(0xFFA8A29E)
    val s500 = Color(0xFF78716C)
    val s600 = Color(0xFF57534E)
    val s700 = Color(0xFF44403C)
    val s800 = Color(0xFF292524)
    val s900 = Color(0xFF1C1917)
}

@Immutable
data class BuhColors(
    val isDark: Boolean,
    val surface: Color,
    val card: Color,
    val cardBorder: Color,
    val subtle: Color,
    val divider: Color,
    /** "text-stone-900 dark:text-stone-100" */
    val text900: Color,
    /** "text-stone-700 dark:text-stone-300" */
    val text700: Color,
    /** "text-stone-600 dark:text-stone-300" */
    val text600: Color,
    /** "text-stone-500 dark:text-stone-400" */
    val text500: Color,
    /** "text-stone-400 dark:text-stone-500" */
    val text400: Color,
    /** "text-stone-300 dark:text-stone-600" */
    val text300: Color,
    /** Chips inside a subtle panel: "bg-white/80 dark:bg-stone-900/50" */
    val chipOnSubtle: Color,
    val accent: Color,
    val accentFg: Color,
    val accentText: Color,
    val accentSoft: Color,
    val accentBorder: Color,
    val overdue: Color,
    val danger: Color,
    val priorityHigh: Color,
    val scrim: Color,
    val toastBg: Color,
)

/** Markdown code chips and blocks: "bg-stone-200/80 dark:bg-stone-700/75". */
val BuhColors.codeBg: Color
    get() = if (isDark) Stone.s700.copy(alpha = 0.75f) else Stone.s200.copy(alpha = 0.8f)

@Immutable
data class BuhShapes(
    val cardRadius: Dp,
    val buttonRadius: Dp,
    val rowPaddingH: Dp,
    val rowPaddingV: Dp,
    val headingSize: Float,
) {
    val card = RoundedCornerShape(cardRadius)
    val button = RoundedCornerShape(buttonRadius)
}

/**
 * One weight of a bundled variable font. Compose's own `Font(res, weight, variationSettings)` applies
 * the 'wght' axis through a shared Paint that skips the call when the settings string matches the
 * previous one, so a second family loaded at the same weight silently fell back to Regular (titles
 * that should be SemiBold rendered regular). Building the instance with the platform Font.Builder
 * pins the axis for each weight.
 */
@OptIn(ExperimentalTextApi::class)
private class VariableFont(val res: Int, override val weight: FontWeight) :
    AndroidFont(FontLoadingStrategy.Blocking, VariableFontLoader, FontVariation.Settings()) {
    override val style: FontStyle = FontStyle.Normal
    override fun equals(other: Any?) = other is VariableFont && other.res == res && other.weight == weight
    override fun hashCode() = res * 31 + weight.weight
    override fun toString() = "VariableFont(res=$res, weight=${weight.weight})"
}

private object VariableFontLoader : AndroidFont.TypefaceLoader {
    override fun loadBlocking(context: Context, font: AndroidFont): Typeface? {
        val f = font as VariableFont
        val w = f.weight.weight
        val platform = android.graphics.fonts.Font.Builder(context.resources, f.res)
            .setWeight(w)
            .setFontVariationSettings("'wght' $w")
            .build()
        val family = android.graphics.fonts.FontFamily.Builder(platform).build()
        return Typeface.CustomFallbackBuilder(family)
            .setStyle(android.graphics.fonts.FontStyle(w, android.graphics.fonts.FontStyle.FONT_SLANT_UPRIGHT))
            .build()
    }

    override suspend fun awaitLoad(context: Context, font: AndroidFont): Typeface? = loadBlocking(context, font)
}

private fun variableFont(res: Int, weight: Int): Font = VariableFont(res, FontWeight(weight))

object BuhFonts {
    /** Plus Jakarta Sans — headings and the wordmark */
    val display = FontFamily(
        variableFont(R.font.plus_jakarta_sans, 400),
        variableFont(R.font.plus_jakarta_sans, 500),
        variableFont(R.font.plus_jakarta_sans, 600),
        variableFont(R.font.plus_jakarta_sans, 700),
    )

    /** DM Sans — body */
    val body = FontFamily(
        variableFont(R.font.dm_sans, 400),
        variableFont(R.font.dm_sans, 500),
        variableFont(R.font.dm_sans, 600),
        variableFont(R.font.dm_sans, 700),
    )

    /** JetBrains Mono — tabular numbers */
    val mono = FontFamily(
        variableFont(R.font.jetbrains_mono, 400),
        variableFont(R.font.jetbrains_mono, 500),
    )
}

private fun hexColor(hex: String, alpha: Float = 1f): Color {
    val rgb = AccentColors.hexToRgb(hex)
    return Color(rgb.r, rgb.g, rgb.b).copy(alpha = alpha)
}

fun buildColors(style: VisualStyle, isDark: Boolean, accentHex: String): BuhColors {
    val palette = AccentColors.buildPalette(accentHex)
    val accent = hexColor(palette.solidBg)

    // getDeviceSurfaceHex + getDeviceStyleTokens (themeTokens.ts)
    val surface: Color
    val card: Color
    val cardBorder: Color
    val subtle: Color
    val divider: Color
    when (style) {
        VisualStyle.Samsung -> {
            surface = if (isDark) Color(0xFF0D1014) else Color(0xFFF4F6F9)
            card = if (isDark) Color(0xFF191E24) else Color.White
            cardBorder = if (isDark) Color(0xFF1E293B).copy(alpha = 0.8f) else Color(0xFFE2E8F0).copy(alpha = 0.7f)
            subtle = if (isDark) Color(0xFF222831) else Color(0xFFE9EEF5)
            divider = cardBorder
        }
        VisualStyle.Professional -> {
            surface = if (isDark) Color(0xFF0E1113) else Color(0xFFF8F9FA)
            card = if (isDark) Color(0xFF161A1D) else Color.White
            cardBorder = if (isDark) Color(0xFF27272A) else Color(0xFFE4E4E7)
            subtle = if (isDark) Color(0xFF27272A).copy(alpha = 0.7f) else Color(0xFFF4F4F5)
            divider = cardBorder
        }
        VisualStyle.Minimal -> {
            surface = if (isDark) Color(0xFF111312) else Color(0xFFFAFAF8)
            card = if (isDark) Color(0xFF181B19) else Color.White
            cardBorder = if (isDark) Stone.s800 else Stone.s200.copy(alpha = 0.8f)
            subtle = if (isDark) Stone.s800.copy(alpha = 0.6f) else Stone.s100.copy(alpha = 0.8f)
            divider = if (isDark) Stone.s800.copy(alpha = 0.8f) else Stone.s200.copy(alpha = 0.75f)
        }
    }

    return BuhColors(
        isDark = isDark,
        surface = surface,
        card = card,
        cardBorder = cardBorder,
        subtle = subtle,
        divider = divider,
        text900 = if (isDark) Stone.s100 else Stone.s900,
        text700 = if (isDark) Stone.s300 else Stone.s700,
        text600 = if (isDark) Stone.s300 else Stone.s600,
        text500 = if (isDark) Stone.s400 else Stone.s500,
        text400 = if (isDark) Stone.s500 else Stone.s400,
        text300 = if (isDark) Stone.s600 else Stone.s300,
        chipOnSubtle = if (isDark) Stone.s900.copy(alpha = 0.5f) else Color.White.copy(alpha = 0.8f),
        accent = accent,
        accentFg = hexColor(palette.solidFg),
        accentText = hexColor(if (isDark) palette.textDark else palette.textLight),
        accentSoft = accent.copy(alpha = if (isDark) palette.softAlphaDark else palette.softAlphaLight),
        accentBorder = accent.copy(alpha = palette.borderAlpha),
        overdue = if (isDark) Color(0xFFFCD34D).copy(alpha = 0.75f) else Color(0xFFB45309).copy(alpha = 0.8f),
        danger = if (isDark) Color(0xFFFB7185) else Color(0xFFE11D48),
        priorityHigh = Color(0xFFD97706),
        scrim = Color.Black.copy(alpha = 0.35f),
        toastBg = Stone.s900.copy(alpha = 0.95f),
    )
}

fun buildShapes(style: VisualStyle): BuhShapes = when (style) {
    VisualStyle.Samsung -> BuhShapes(20.dp, 12.dp, 14.dp, 10.dp, 20f)
    VisualStyle.Professional -> BuhShapes(8.dp, 6.dp, 12.dp, 8.dp, 19f)
    VisualStyle.Minimal -> BuhShapes(16.dp, 12.dp, 14.dp, 10.dp, 20f)
}

val LocalBuhColors = staticCompositionLocalOf { buildColors(VisualStyle.Minimal, false, AccentColors.DEFAULT_ACCENT) }
val LocalBuhShapes = staticCompositionLocalOf { buildShapes(VisualStyle.Minimal) }

object Buh {
    val colors: BuhColors
        @Composable get() = LocalBuhColors.current
    val shapes: BuhShapes
        @Composable get() = LocalBuhShapes.current
}

@Composable
fun BuhTheme(style: VisualStyle, isDark: Boolean, accentHex: String, content: @Composable () -> Unit) {
    val colors = remember(style, isDark, accentHex) { buildColors(style, isDark, accentHex) }
    val shapes = remember(style) { buildShapes(style) }
    CompositionLocalProvider(LocalBuhColors provides colors, LocalBuhShapes provides shapes, content = content)
}
