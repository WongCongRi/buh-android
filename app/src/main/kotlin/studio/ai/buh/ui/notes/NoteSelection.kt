package studio.ai.buh.ui.notes

import android.os.SystemClock
import android.view.InputDevice
import android.view.MotionEvent
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.platform.ViewConfiguration
import androidx.compose.ui.text.input.TextFieldValue
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The note editor's text toolbar. Each block is its own text field, so the system "Select all" would only
 * select one block: in a body field it selects every block (the title is left out), and while they're all
 * selected, Copy / Cut / Paste act on the whole body. The title's own menu is left as it is.
 */
internal class NoteTextToolbar(private val base: TextToolbar) : TextToolbar {
    var wholeNoteSelected: () -> Boolean = { false }
    /** The title field has focus: its menu is left alone (Select all = the title only). */
    var inTitle: () -> Boolean = { false }
    var canSelectWholeNote: () -> Boolean = { false }
    var selectWholeNote: () -> Unit = {}
    var copyWholeNote: () -> Unit = {}
    var cutWholeNote: () -> Unit = {}
    var pasteOverWholeNote: () -> Unit = {}

    override val status: TextToolbarStatus get() = base.status

    override fun hide() = base.hide()

    override fun showMenu(
        rect: Rect,
        onCopyRequested: (() -> Unit)?,
        onPasteRequested: (() -> Unit)?,
        onCutRequested: (() -> Unit)?,
        onSelectAllRequested: (() -> Unit)?,
    ) {
        if (inTitle()) {
            base.showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, onSelectAllRequested)
            return
        }
        if (wholeNoteSelected()) {
            base.showMenu(rect, copyWholeNote, pasteOverWholeNote, cutWholeNote, null)
            return
        }
        val selectAll: (() -> Unit)? = when {
            // Flag first: the field's own select-all re-shows this menu straight away.
            onSelectAllRequested != null -> { { selectWholeNote(); onSelectAllRequested() } }
            canSelectWholeNote() -> selectWholeNote
            else -> null
        }
        base.showMenu(rect, onCopyRequested, onPasteRequested, onCutRequested, selectAll)
    }
}

/** While [fast] is on, a long press registers almost at once (used to turn a double tap into a hold). */
internal class HoldOnDoubleTap {
    var fast by mutableStateOf(false)
}

private class QuickLongPress(base: ViewConfiguration) : ViewConfiguration by base {
    override val longPressTimeoutMillis: Long get() = 20L
    // The injected press comes right after the real double tap: it must count as a new press, not a third tap.
    override val doubleTapTimeoutMillis: Long get() = 1L
    override val doubleTapMinTimeMillis: Long get() = 0L
}

/** Wrap a text field so [HoldOnDoubleTap] can shorten its long-press timeout for a moment. */
@Composable
internal fun ProvideHoldOnDoubleTap(holder: HoldOnDoubleTap, content: @Composable () -> Unit) {
    val base = LocalViewConfiguration.current
    val fast = holder.fast
    val config = remember(base, fast) { if (fast) QuickLongPress(base) else base }
    CompositionLocalProvider(LocalViewConfiguration provides config, content = content)
}

private fun touch(downTime: Long, at: Long, action: Int, p: Offset): MotionEvent {
    val props = MotionEvent.PointerProperties().apply {
        id = 0
        toolType = MotionEvent.TOOL_TYPE_FINGER
    }
    val coords = MotionEvent.PointerCoords().apply {
        x = p.x
        y = p.y
        pressure = 1f
        size = 1f
    }
    return MotionEvent.obtain(downTime, at, action, 1, arrayOf(props), arrayOf(coords), 0, 0, 1f, 1f, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0)
}

/**
 * Double-tap behaves exactly like touch & hold: on the second tap the field gets a press-and-hold at the
 * same spot, so its own selection runs (word selected, handles, magnifier, Copy / Cut / Paste / Select all).
 * Skipped when the field already selected something itself.
 */
@Composable
internal fun Modifier.doubleTapHolds(value: TextFieldValue, onValueChange: (TextFieldValue) -> Unit, holder: HoldOnDoubleTap): Modifier {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val scope = rememberCoroutineScope()
    val view = LocalView.current
    val normalLongPress = LocalViewConfiguration.current.longPressTimeoutMillis
    val doubleTapWindow = LocalViewConfiguration.current.doubleTapTimeoutMillis
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var injecting by remember { mutableStateOf(false) }

    fun holdAt(local: Offset, tapAt: Long) {
        if (injecting) return
        scope.launch {
            delay(40) // the field's own tap handling lands first
            val c = coords?.takeIf { it.isAttached } ?: return@launch
            val p = c.localToRoot(local)
            injecting = true
            holder.fast = true
            try {
                // The field's built-in double tap leaves a half-made selection (one handle, no menu):
                // clear it, so the hold below starts clean and we can tell when its selection lands.
                val v = current
                if (!v.selection.collapsed) change(v.copy(selection = androidx.compose.ui.text.TextRange(v.selection.min)))
                withFrameNanos { }
                withFrameNanos { } // the shorter timeouts and the cleared selection have reached the field
                // Fallback if they haven't: start the hold only once the real double tap's window is over.
                val sinceTap = SystemClock.uptimeMillis() - tapAt
                if (sinceTap < doubleTapWindow) delay(doubleTapWindow - sinceTap + 10)
                val t0 = SystemClock.uptimeMillis()
                touch(t0, t0, MotionEvent.ACTION_DOWN, p).also { view.dispatchTouchEvent(it); it.recycle() }
                val limit = t0 + normalLongPress + 250
                while (current.selection.collapsed && SystemClock.uptimeMillis() < limit) delay(16)
                delay(32) // let the hold's own start finish before lifting
                val t1 = SystemClock.uptimeMillis()
                touch(t0, t1, MotionEvent.ACTION_UP, p).also { view.dispatchTouchEvent(it); it.recycle() }
            } finally {
                holder.fast = false
                injecting = false
            }
        }
    }

    return this
        .onGloballyPositioned { coords = it }
        .pointerInput(Unit) {
            var lastUpTime = 0L
            var lastUpPos = Offset.Zero
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Final)
                val second = lastUpTime != 0L &&
                    down.uptimeMillis - lastUpTime <= viewConfiguration.doubleTapTimeoutMillis &&
                    (down.position - lastUpPos).getDistance() <= viewConfiguration.touchSlop * 3
                var up: PointerInputChange? = null
                while (true) {
                    val ev = awaitPointerEvent(PointerEventPass.Final)
                    val ch = ev.changes.firstOrNull { it.id == down.id } ?: break
                    if (!ch.pressed) {
                        up = ch
                        break
                    }
                    if ((ch.position - down.position).getDistance() > viewConfiguration.touchSlop) break // a drag or scroll
                }
                val u = up
                when {
                    injecting || u == null || u.uptimeMillis - down.uptimeMillis >= normalLongPress -> lastUpTime = 0L
                    second -> {
                        lastUpTime = 0L
                        holdAt(u.position, down.uptimeMillis)
                    }
                    else -> {
                        lastUpTime = u.uptimeMillis
                        lastUpPos = u.position
                    }
                }
            }
        }
}
