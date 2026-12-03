package studio.ai.buh.ui.shell

import androidx.compose.foundation.layout.Box
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import kotlin.math.roundToInt

/** A vertical hinge (or fold) in window pixels, from androidx.window's FoldingFeature. */
data class Hinge(val left: Float, val right: Float)

/** Set by MainActivity from WindowInfoTracker; null when there's no vertical fold (cover screen, folded). */
val LocalHinge = compositionLocalOf<Hinge?> { null }

/**
 * Two-pane split (port plan "Hinge"): with [hingeAware] on and a vertical hinge, the gap sits on the hinge
 * and is the hinge's width, at least [gap]. Otherwise the panes are equal with [gap] between them. If the
 * hinge would leave either pane under a quarter of the width, the equal split is used instead.
 */
@Composable
fun HingeSplitRow(
    hingeAware: Boolean,
    gap: Dp,
    modifier: Modifier = Modifier,
    left: @Composable () -> Unit,
    right: @Composable () -> Unit,
) {
    val hinge = if (hingeAware) LocalHinge.current else null
    var originX by remember { mutableFloatStateOf(0f) }
    Layout(
        contents = listOf<@Composable () -> Unit>({ Box { left() } }, { Box { right() } }),
        modifier = modifier.onGloballyPositioned { originX = it.positionInWindow().x },
    ) { (l, r), constraints ->
        val w = constraints.maxWidth
        val minGap = gap.roundToPx()
        var gapPx = minGap
        var leftW = (w - gapPx) / 2
        if (hinge != null && constraints.hasBoundedWidth) {
            val hl = hinge.left - originX
            val hr = hinge.right - originX
            val g = maxOf(minGap, (hr - hl).roundToInt())
            val lw = ((hl + hr) / 2f - g / 2f).roundToInt()
            if (lw >= w / 4 && w - lw - g >= w / 4) {
                gapPx = g
                leftW = lw
            }
        }
        val rightW = maxOf(0, w - leftW - gapPx)
        fun fixed(width: Int) = if (constraints.hasBoundedHeight) {
            Constraints.fixed(width, constraints.maxHeight)
        } else {
            Constraints(minWidth = width, maxWidth = width)
        }
        val lp = l.map { it.measure(fixed(leftW)) }
        val rp = r.map { it.measure(fixed(rightW)) }
        val h = if (constraints.hasBoundedHeight) constraints.maxHeight else (lp + rp).maxOfOrNull { it.height } ?: 0
        layout(w, h) {
            lp.forEach { it.placeRelative(0, 0) }
            rp.forEach { it.placeRelative(leftW + gapPx, 0) }
        }
    }
}
