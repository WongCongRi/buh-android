package studio.ai.buh.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Web sizes are CSS px; on Android they map 1:1 to sp (Chrome on the Fold renders 1 CSS px = 1 dp).
 * Line heights follow Tailwind: snug = 1.375, tight = 1.25, none = 1.0, default = 1.5.
 */
object Leading {
    const val NONE = 1.0f
    const val TIGHT = 1.25f
    const val SNUG = 1.375f
    const val NORMAL = 1.5f
    const val RELAXED = 1.625f
}

fun bodyStyle(
    size: Float,
    color: Color,
    weight: FontWeight = FontWeight.Normal,
    leading: Float = Leading.NORMAL,
    tabular: Boolean = false,
    family: FontFamily = BuhFonts.body,
): TextStyle = TextStyle(
    fontFamily = family,
    fontSize = size.sp,
    fontWeight = weight,
    color = color,
    lineHeight = (size * leading).sp,
    fontFeatureSettings = if (tabular) "tnum" else null,
)

/** "font-display font-semibold tracking-[-0.02em] leading-tight" */
fun headingStyle(size: Float, color: Color): TextStyle = TextStyle(
    fontFamily = BuhFonts.display,
    fontSize = size.sp,
    fontWeight = FontWeight.SemiBold,
    color = color,
    lineHeight = (size * Leading.TIGHT).sp,
    letterSpacing = (-0.02).em,
)
