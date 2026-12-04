package studio.ai.buh.ui.notes

import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalTextToolbar
import androidx.compose.ui.platform.TextToolbar
import androidx.compose.ui.platform.TextToolbarStatus
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The note editor's text toolbar. Each block is its own text field, so the system "Select all" would only
 * select one block: here it selects the whole note (title + every block), and while the whole note is
 * selected, Copy / Cut / Paste act on all of it.
 */
internal class NoteTextToolbar(private val base: TextToolbar) : TextToolbar {
    var wholeNoteSelected: () -> Boolean = { false }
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

private fun isWordChar(ch: Char) = ch.isLetterOrDigit() || ch == '_' || ch == '\''

/** The word around [index] in [text], or null on whitespace / punctuation. */
internal fun wordRangeAt(text: String, index: Int): TextRange? {
    var s = index.coerceIn(0, text.length)
    var e = s
    while (s > 0 && isWordChar(text[s - 1])) s--
    while (e < text.length && isWordChar(text[e])) e++
    while (s < e && text[s] == '\'') s++
    while (e > s && text[e - 1] == '\'') e--
    return if (s < e) TextRange(s, e) else null
}

/**
 * Double-tap selects a word, as in other Android text fields, then shows the Copy / Cut / Paste / Select
 * all toolbar. The field's own gestures run first; this only steps in when the double tap left the
 * selection collapsed. Long-press selection with handles is unchanged.
 */
@Composable
internal fun Modifier.doubleTapSelectsWord(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    visualTransformation: VisualTransformation,
    singleLine: Boolean,
    layout: () -> TextLayoutResult?,
): Modifier {
    val current by rememberUpdatedState(value)
    val change by rememberUpdatedState(onValueChange)
    val transform by rememberUpdatedState(visualTransformation)
    val scope = rememberCoroutineScope()
    val toolbar = LocalTextToolbar.current
    val clipboard = LocalClipboardManager.current
    var coords by remember { mutableStateOf<LayoutCoordinates?>(null) }
    var menuShown by remember { mutableStateOf(false) }

    LaunchedEffect(value.selection.collapsed) {
        if (value.selection.collapsed && menuShown) {
            menuShown = false
            toolbar.hide()
        }
    }

    fun closeMenu() {
        menuShown = false
        toolbar.hide()
    }

    fun selectWordAt(pos: Offset) {
        val v = current
        if (!v.selection.collapsed || v.text.isEmpty()) return
        val l = layout() ?: return
        val mapping = transform.filter(AnnotatedString(v.text)).offsetMapping
        val visLen = l.layoutInput.text.length
        val raw = mapping.transformedToOriginal(l.getOffsetForPosition(pos).coerceIn(0, visLen)).coerceIn(0, v.text.length)
        val range = wordRangeAt(v.text, raw) ?: return
        change(v.copy(selection = range))

        val c = coords?.takeIf { it.isAttached } ?: return
        val a = l.getCursorRect(mapping.originalToTransformed(range.start).coerceIn(0, visLen))
        val b = l.getCursorRect(mapping.originalToTransformed(range.end).coerceIn(0, visLen))
        val topLeft = c.localToRoot(Offset(minOf(a.left, b.left), minOf(a.top, b.top)))
        val bottomRight = c.localToRoot(Offset(maxOf(a.right, b.right), maxOf(a.bottom, b.bottom)))
        menuShown = true
        toolbar.showMenu(
            Rect(topLeft, bottomRight),
            onCopyRequested = {
                val s = current
                clipboard.setText(AnnotatedString(s.text.substring(s.selection.min, s.selection.max)))
                closeMenu()
                change(s.copy(selection = TextRange(s.selection.max)))
            },
            onPasteRequested = {
                val s = current
                val clip = clipboard.getText()?.text
                closeMenu()
                if (clip != null) {
                    val insert = if (singleLine) clip.replace('\n', ' ') else clip
                    change(TextFieldValue(s.text.replaceRange(s.selection.min, s.selection.max, insert), TextRange(s.selection.min + insert.length)))
                }
            },
            onCutRequested = {
                val s = current
                clipboard.setText(AnnotatedString(s.text.substring(s.selection.min, s.selection.max)))
                closeMenu()
                change(TextFieldValue(s.text.removeRange(s.selection.min, s.selection.max), TextRange(s.selection.min)))
            },
            onSelectAllRequested = {
                val s = current
                change(s.copy(selection = TextRange(0, s.text.length)))
            },
        )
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
                if (u == null || u.uptimeMillis - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis) {
                    lastUpTime = 0L
                } else if (second) {
                    lastUpTime = 0L
                    val pos = u.position
                    // Let the field's own tap handling (cursor placement) land first.
                    scope.launch {
                        delay(40)
                        selectWordAt(pos)
                    }
                } else {
                    lastUpTime = u.uptimeMillis
                    lastUpPos = u.position
                }
            }
        }
}
