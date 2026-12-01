package studio.ai.buh.ui.components

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.InlineTextContent
import androidx.compose.foundation.text.appendInlineContent
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.Placeholder
import androidx.compose.ui.text.PlaceholderVerticalAlign
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import studio.ai.buh.logic.DateLabels
import studio.ai.buh.logic.Recurrence
import studio.ai.buh.logic.TaskSort
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import java.time.LocalDate

private val EaseOutExpo = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)
private val EaseOutQuint = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)

/**
 * useTaskCompletionAnimation: ids completed in the last 380ms keep their place
 * (sorted as if still open) while the checkbox/strike animation plays.
 */
@Composable
fun rememberCelebratingIds(tasks: List<TaskItem>): Set<String> {
    var celebrating by remember { mutableStateOf(emptySet<String>()) }
    var previous by remember { mutableStateOf<Set<String>?>(null) }
    val scope = rememberCoroutineScope()
    val completedNow = tasks.filter { it.completed }.map { it.id }.toSet()
    LaunchedEffect(completedNow) {
        val prev = previous
        previous = completedNow
        if (prev != null) {
            val newly = completedNow - prev
            if (newly.isNotEmpty()) {
                celebrating = celebrating + newly
                scope.launch {
                    delay(380)
                    celebrating = celebrating - newly
                }
            }
        }
    }
    return celebrating
}

fun sortWithCompletionHold(tasks: List<TaskItem>, celebrating: Set<String>): List<TaskItem> =
    tasks.sortedWith { a, b ->
        val aa = if (a.id in celebrating) a.copy(completed = false) else a
        val bb = if (b.id in celebrating) b.copy(completed = false) else b
        TaskSort.compareTasks(aa, bb)
    }

/** TaskCheckbox.tsx — 20dp circle (16dp small), accent fill when checked, pop + ripple on completion. */
@Composable
fun TaskCheckbox(
    checked: Boolean,
    celebrating: Boolean,
    onClick: () -> Unit,
    small: Boolean = false,
    projected: Boolean = false,
) {
    val c = Buh.colors
    val boxSize = if (small) 16.dp else 20.dp
    val scale = remember { Animatable(1f) }
    val ripple = remember { Animatable(1f) }
    LaunchedEffect(celebrating) {
        if (celebrating) {
            launch {
                ripple.snapTo(0f)
                ripple.animateTo(1f, tween(380, easing = EaseOutQuint))
            }
            scale.snapTo(0.82f)
            scale.animateTo(1.16f, tween(104, easing = EaseOutExpo))
            scale.animateTo(1f, tween(156, easing = EaseOutExpo))
        }
    }
    val check = remember { Animatable(1f) }
    LaunchedEffect(celebrating) {
        if (celebrating) {
            check.snapTo(0f)
            check.animateTo(1f, tween(220, easing = EaseOutQuint))
        }
    }

    Box(
        Modifier
            .size(boxSize + 8.dp)
            .plainClickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(Modifier.size(boxSize).graphicsLayer { scaleX = scale.value; scaleY = scale.value }) {
            val stroke = 2.dp.toPx()
            val r = size.minDimension / 2f
            // Ripple ring: scale .85 -> 1.9, opacity .72 -> 0
            if (ripple.value < 1f) {
                val p = ripple.value
                val rr = (r + 3.dp.toPx()) * (0.85f + 1.05f * p)
                drawCircle(c.accent.copy(alpha = 0.72f * (1f - p)), radius = rr, style = Stroke(stroke))
            }
            when {
                projected -> drawCircle(c.text300, radius = r - stroke / 2, style = Stroke(stroke, pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(3f, 3f))))
                checked -> {
                    drawCircle(c.accent, radius = r)
                    // M4.5 10.5 L8.2 14.2 L15.5 6.5 in a 20-unit box, drawn in a 12/20 sub-box (w-3)
                    val icon = size.minDimension * (if (small) 10f / 16f else 12f / 20f)
                    val off = (size.minDimension - icon) / 2f
                    val u = icon / 20f
                    val path = Path().apply {
                        moveTo(off + 4.5f * u, off + 10.5f * u)
                        lineTo(off + 8.2f * u, off + 14.2f * u)
                        lineTo(off + 15.5f * u, off + 6.5f * u)
                    }
                    val total = (3.7f * 1.414f + 10.6f) * u
                    val drawn = total * check.value
                    drawPath(
                        path,
                        color = c.accentFg,
                        style = Stroke(
                            width = 2.6f * u,
                            cap = StrokeCap.Round,
                            join = StrokeJoin.Round,
                            pathEffect = if (check.value < 1f) androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(drawn, total)) else null,
                        ),
                    )
                }
                else -> drawCircle(c.text300, radius = r - stroke / 2, style = Stroke(stroke))
            }
        }
        if (projected) Icon(Lucide.Repeat, null, Modifier.size(10.dp), tint = c.text400)
    }
}

/** TaskMetaRow.tsx — one line, switches to compact labels only when the full form overflows. */
@Composable
fun TaskMetaRow(
    task: TaskItem,
    timeFormat: TimeFormat,
    today: LocalDate,
    displayDateKey: String? = null,
    projected: Boolean = false,
) {
    val c = Buh.colors
    val baseStyle = bodyStyle(12f, c.text500, leading = Leading.TIGHT, tabular = true)
    val measurer = rememberTextMeasurer()
    val effectiveDateKey = if (!task.isInbox) (displayDateKey ?: task.dateKey) else ""
    val hasTime = task.timeLabel.isNotEmpty() && task.timeLabel != NO_TIME_SET
    val done = task.subtasks.count { it.done }
    val total = task.subtasks.size
    val reminderCount = task.reminders?.size ?: 0

    fun build(compact: Boolean): AnnotatedString = buildAnnotatedString {
        val sep = " · "
        var first = true
        fun dot() {
            if (!first) append(sep)
            first = false
        }
        if (effectiveDateKey.isNotEmpty()) {
            val info = DateLabels.formatRelativeTaskDate(effectiveDateKey, compact = compact, today = today)
            dot()
            when {
                !projected && info.isOverdue && !task.completed ->
                    withStyle(SpanStyle(color = c.overdue, fontWeight = FontWeight.Medium)) { append(info.label) }
                info.isToday && !task.completed ->
                    withStyle(SpanStyle(color = c.text700, fontWeight = FontWeight.Medium)) { append(info.label) }
                else -> append(info.label)
            }
        }
        if (hasTime) { dot(); append(TimeFormats.formatTimeDisplay(task.timeLabel, timeFormat, compact)) }
        dot(); append(task.category)
        if (total > 0) { dot(); append(if (compact) "$done/$total" else "$done/$total steps") }
        if (task.priority == TaskPriority.High) {
            dot(); withStyle(SpanStyle(color = c.accentText, fontWeight = FontWeight.Medium)) { append("High") }
        }
        if (reminderCount > 0) {
            dot(); appendInlineContent("bell", "�")
            if (reminderCount > 1) withStyle(SpanStyle(color = c.accentText)) { append("$reminderCount") }
        }
        task.recurrence?.let {
            dot(); appendInlineContent("repeat", "�")
            withStyle(SpanStyle(color = c.accentText, fontWeight = FontWeight.Medium)) { append(Recurrence.formatLabel(it, compact)) }
        }
        if (projected) { dot(); withStyle(SpanStyle(color = c.text400)) { append(if (compact) "Next" else "Upcoming") } }
        if (task.source == ItemSource.Google) {
            dot(); withStyle(SpanStyle(color = c.accentText, fontWeight = FontWeight.Medium)) { append(if (compact) "G" else "Google") }
        }
    }

    val inline = mapOf(
        "bell" to InlineTextContent(Placeholder(13.sp, 12.sp, PlaceholderVerticalAlign.Center)) {
            Icon(Lucide.Bell, null, Modifier.size(12.dp), tint = c.accentText)
        },
        "repeat" to InlineTextContent(Placeholder(14.sp, 12.sp, PlaceholderVerticalAlign.Center)) {
            Icon(Lucide.Repeat, null, Modifier.size(12.dp), tint = c.accentText)
        },
    )

    BoxWithConstraints(Modifier.fillMaxWidth().padding(top = 2.dp)) {
        val full = build(compact = false)
        val fullWidth = remember(full, baseStyle) {
            measurer.measure(full, baseStyle, maxLines = 1, softWrap = false,
                placeholders = emptyList()).size.width
        }
        val density = LocalDensity.current
        // Inline icons add ~14sp each; include them in the overflow check.
        val iconAllowance = with(density) { ((if (reminderCount > 0) 13 else 0) + (if (task.recurrence != null) 14 else 0)).sp.toPx() }
        val compact = fullWidth + iconAllowance > constraints.maxWidth
        Text(
            if (compact) build(true) else full,
            style = baseStyle,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
            inlineContent = inline,
        )
    }
}

/** Title with the left-to-right strike sweep (280ms, 45ms delay) while celebrating. */
@Composable
fun TaskTitle(title: String, completed: Boolean, celebrating: Boolean, modifier: Modifier = Modifier) {
    val c = Buh.colors
    val sweep = remember { Animatable(1f) }
    LaunchedEffect(celebrating) {
        if (celebrating) {
            sweep.snapTo(0f)
            delay(45)
            sweep.animateTo(1f, tween(280, easing = EaseOutQuint))
        }
    }
    val color = if (completed) c.text400 else c.text900
    val strike = c.text400
    Text(
        title,
        modifier = modifier.drawWithContent {
            drawContent()
            if (celebrating) {
                val y = size.height * 0.52f
                drawLine(strike, Offset(0f, y), Offset(size.width * sweep.value, y), strokeWidth = 1.5.dp.toPx())
            }
        },
        style = bodyStyle(15f, color, FontWeight.Medium, Leading.SNUG).copy(
            textDecoration = if (completed && !celebrating) TextDecoration.LineThrough else null,
        ),
        maxLines = 1,
        overflow = TextOverflow.Ellipsis,
    )
}

/** Shared task row (TasksScreen + HomeScreen renderTaskRow). */
@Composable
fun TaskRow(
    task: TaskItem,
    selected: Boolean,
    celebrating: Boolean,
    timeFormat: TimeFormat,
    today: LocalDate,
    onToggle: () -> Unit,
    onOpen: () -> Unit,
    projected: Boolean = false,
    displayDateKey: String? = null,
) {
    val c = Buh.colors
    val s = Buh.shapes
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (selected) c.accentSoft else Color.Transparent)
            .graphicsLayer { alpha = if (projected) 0.8f else 1f }
            .padding(start = s.rowPaddingH - 4.dp, end = s.rowPaddingH, top = s.rowPaddingV - 4.dp, bottom = s.rowPaddingV - 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TaskCheckbox(
            checked = task.completed,
            celebrating = celebrating,
            projected = projected,
            onClick = if (projected) onOpen else onToggle,
        )
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f).plainClickable(onClick = onOpen).padding(vertical = 4.dp)) {
            TaskTitle(task.title, task.completed, celebrating)
            TaskMetaRow(task, timeFormat, today, displayDateKey = displayDateKey, projected = projected)
        }
        IconAction(Lucide.ChevronRight, "Open task details", onOpen, tint = c.text300, iconSize = 16.dp, padding = 4.dp)
    }
}

/** A card containing rows separated by hairlines. */
@Composable
fun <T> RowsCard(items: List<T>, empty: @Composable () -> Unit, row: @Composable (T) -> Unit) {
    Column(Modifier.fillMaxWidth().buhCard()) {
        if (items.isEmpty()) {
            empty()
        } else {
            items.forEachIndexed { i, item ->
                row(item)
                if (i < items.lastIndex) Hairline()
            }
        }
    }
}

@Composable
fun Dot(color: Color, size: Int = 6) {
    Box(Modifier.size(size.dp).clip(CircleShape).background(color))
}

@Composable
fun Bar(color: Color) {
    Box(Modifier.width(12.dp).height(4.dp).clip(CircleShape).background(color))
}
