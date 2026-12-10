package studio.ai.buh.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Drag-to-reorder by a grip handle (the web's drag handles). Rows report where they are; while a
 * handle is dragged, a lifted copy of the row follows the finger above the list and a line
 * shows where it will land. The caller decides what "landing" means.
 */
class DragReorderState {
    var draggingKey by mutableStateOf<Any?>(null)
        private set
    var offsetY by mutableFloatStateOf(0f)
        private set
    private val bounds = HashMap<Any, Rect>()
    private var container: Rect = Rect.Zero
    private var start: Rect = Rect.Zero

    /** The dragged row's centre, in the container's coordinates. */
    val pointerY: Float get() = start.center.y + offsetY - container.top

    /** A row's bounds, in the container's coordinates. */
    fun boundsOf(key: Any): Rect? = bounds[key]?.translate(-container.left, -container.top)

    internal fun setContainer(r: Rect) { container = r }

    internal fun setItem(key: Any, r: Rect) { bounds[key] = r }

    internal fun begin(key: Any) {
        start = bounds[key] ?: return
        offsetY = 0f
        draggingKey = key
    }

    internal fun move(dy: Float) { offsetY += dy }

    internal fun end() {
        draggingKey = null
        offsetY = 0f
    }

    /** Where the dragged row's top is drawn now, in the container's coordinates. */
    internal val liftedTop: Float get() = start.top + offsetY - container.top
    internal val liftedLeft: Float get() = start.left - container.left
    internal val liftedWidth: Float get() = start.width

    /**
     * Index the dragged row would take among [keysInOrder] (the other rows of a list, dragged
     * row excluded): the number of rows whose centre is above the finger.
     */
    fun insertionIndex(keysInOrder: List<Any>): Int =
        keysInOrder.count { k -> boundsOf(k)?.let { it.center.y < pointerY } == true }

    /** The y of the drop line for [index] among [keysInOrder], or null when unknown. */
    fun lineY(keysInOrder: List<Any>, index: Int): Float? = when {
        keysInOrder.isEmpty() -> null
        index < keysInOrder.size -> boundsOf(keysInOrder[index])?.top
        else -> boundsOf(keysInOrder.last())?.bottom
    }

    /** The key (of [keys]) whose bounds contain the finger, else the nearest one. */
    fun groupAt(keys: List<Any>): Any? {
        val y = pointerY
        return keys.firstOrNull { k -> boundsOf(k)?.let { y >= it.top && y <= it.bottom } == true }
            ?: keys.minByOrNull { k -> boundsOf(k)?.let { minOf(abs(y - it.top), abs(y - it.bottom)) } ?: Float.MAX_VALUE }
    }
}

/** The grip a row is dragged by. [onDrop] runs when the finger lifts. */
@Composable
fun DragHandle(state: DragReorderState, key: Any, description: String, onDrop: () -> Unit) {
    val c = Buh.colors
    val haptics = LocalHapticFeedback.current
    val drop by rememberUpdatedState(onDrop)
    Box(
        Modifier.size(width = 28.dp, height = 40.dp).pointerInput(key) {
            detectDragGestures(
                onDragStart = {
                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                    state.begin(key)
                },
                onDragEnd = {
                    if (state.draggingKey == key) drop()
                    state.end()
                },
                onDragCancel = { state.end() },
            ) { change, amount ->
                change.consume()
                state.move(amount.y)
            }
        },
        contentAlignment = Alignment.Center,
    ) {
        Icon(Lucide.GripVertical, description, Modifier.size(16.dp), tint = c.text400)
    }
}

/**
 * Draw inside the list's container Box (after the list): the drop line at [lineY] and a lifted
 * copy of the dragged row ([row]) under the finger. Takes no space of its own.
 */
@Composable
fun BoxScope.DragOverlay(state: DragReorderState, lineY: Float?, row: @Composable () -> Unit) {
    if (state.draggingKey == null) return
    val c = Buh.colors
    val density = LocalDensity.current
    Box(Modifier.matchParentSize()) {
        if (lineY != null) {
            Box(
                Modifier.offset { IntOffset((state.liftedLeft).roundToInt(), (lineY - 1.dp.toPx()).roundToInt()) }
                    .width(with(density) { state.liftedWidth.toDp() }).padding(horizontal = 8.dp)
                    .height(2.dp).clip(CircleShape).background(c.accent),
            )
        }
        Box(
            Modifier.offset { IntOffset(state.liftedLeft.roundToInt(), state.liftedTop.roundToInt()) }
                .width(with(density) { state.liftedWidth.toDp() })
                .shadow(8.dp, Buh.shapes.button)
                .clip(Buh.shapes.button)
                .background(c.card),
        ) { row() }
    }
}

/** On the Box that holds the list and its [DragOverlay]. */
fun Modifier.dragContainer(state: DragReorderState): Modifier = onGloballyPositioned { state.setContainer(it.rootRect()) }

/** Full bounds even when scrolled partly out of view (boundsInRoot would clip them). */
private fun LayoutCoordinates.rootRect() = Rect(positionInRoot(), size.toSize())

/** On each draggable row (and on each group a row can be dropped into). */
fun Modifier.dragItem(state: DragReorderState, key: Any): Modifier = onGloballyPositioned { state.setItem(key, it.rootRect()) }

/** Faded while its lifted copy is being dragged. */
fun Modifier.draggedPlaceholder(state: DragReorderState, key: Any): Modifier =
    if (state.draggingKey == key) this.alpha(0.3f) else this
