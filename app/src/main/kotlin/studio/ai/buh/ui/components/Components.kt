package studio.ai.buh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

/** `${tokens.cardBg} ${tokens.cardRadius}` — white card with a hairline border. */
@Composable
fun Modifier.buhCard(): Modifier {
    val c = Buh.colors
    val shape = Buh.shapes.card
    return this.clip(shape).background(c.card).border(1.dp, c.cardBorder, shape)
}

/** Click without the Material ripple (the web app uses colour/opacity hover states only). */
@Composable
fun Modifier.plainClickable(enabled: Boolean = true, onClick: () -> Unit): Modifier =
    this.clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = null,
        enabled = enabled,
        onClick = onClick,
    )

@Composable
fun Divider() = HorizontalDivider(thickness = 1.dp, color = Buh.colors.divider)

enum class ChipTone { Subtle, OnSubtle, Accent, AccentSoft, AccentSoftBordered, Priority }

/** Small rounded button used for filters, presets and actions. */
@Composable
fun Chip(
    label: String,
    tone: ChipTone,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    size: Float = 12f,
    weight: FontWeight = FontWeight.Medium,
    padding: PaddingValues = PaddingValues(horizontal = 8.dp, vertical = 4.dp),
    leadingIcon: ImageVector? = null,
    shape: Shape? = null,
    tabular: Boolean = false,
) {
    val c = Buh.colors
    val (bg, fg) = when (tone) {
        ChipTone.Subtle -> c.subtle to c.text600
        ChipTone.OnSubtle -> c.chipOnSubtle to c.text600
        ChipTone.Accent -> c.accent to c.accentFg
        ChipTone.AccentSoft -> c.accentSoft to c.accentText
        ChipTone.AccentSoftBordered -> c.accentSoft to c.accentText
        ChipTone.Priority -> c.priorityHigh to Color.White
    }
    val chipShape = shape ?: Buh.shapes.button
    var m = modifier.clip(chipShape).background(bg)
    if (tone == ChipTone.AccentSoftBordered) m = m.border(1.dp, c.accentBorder, chipShape)
    Row(
        modifier = m.plainClickable(onClick = onClick).padding(padding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (leadingIcon != null) Icon(leadingIcon, null, Modifier.size(14.dp), tint = fg)
        Text(label, style = bodyStyle(size, fg, weight, Leading.TIGHT, tabular), maxLines = 1, softWrap = false)
    }
}

/** Section header: "Tasks ........ 3 remaining" */
@Composable
fun SectionHeader(title: String, trailing: String?, modifier: Modifier = Modifier, trailingContent: (@Composable () -> Unit)? = null) {
    val c = Buh.colors
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = bodyStyle(13.5f, c.text700, FontWeight.SemiBold, Leading.TIGHT))
        Spacer(Modifier.weight(1f))
        if (trailingContent != null) trailingContent()
        if (trailing != null) Text(trailing, style = bodyStyle(12f, c.text400, tabular = true, leading = Leading.TIGHT))
    }
}

@Composable
fun IconAction(icon: ImageVector, contentDescription: String, onClick: () -> Unit, tint: Color, iconSize: Dp = 16.dp, padding: Dp = 6.dp) {
    Box(
        Modifier.clip(Buh.shapes.button).plainClickable(onClick = onClick).padding(padding),
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, contentDescription, Modifier.size(iconSize), tint = tint)
    }
}

/** Empty-state text inside a card. */
@Composable
fun CardEmpty(text: String, size: Float = 13.5f) {
    Box(Modifier.fillMaxWidth().padding(14.dp), contentAlignment = Alignment.Center) {
        Text(text, style = bodyStyle(size, Buh.colors.text400))
    }
}

@Composable
fun Hairline(modifier: Modifier = Modifier) {
    Spacer(modifier.fillMaxWidth().height(1.dp).background(Buh.colors.divider))
}

@Composable
fun VerticalHairline(modifier: Modifier = Modifier) {
    Spacer(modifier.width(1.dp).background(Buh.colors.divider))
}

@Composable
fun EllipsisText(text: String, style: androidx.compose.ui.text.TextStyle, modifier: Modifier = Modifier) {
    Text(text, modifier, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis)
}

@Composable
fun Column2(content: @Composable () -> Unit) = Column { content() }
