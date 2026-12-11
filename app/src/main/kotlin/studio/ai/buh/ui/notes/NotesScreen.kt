package studio.ai.buh.ui.notes

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.BringIntoViewSpec
import androidx.compose.foundation.gestures.LocalBringIntoViewSpec
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.LayoutCoordinates
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.requiredHeight
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import studio.ai.buh.logic.Ids
import studio.ai.buh.model.NoteBlock
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.NoteItem
import studio.ai.buh.notify.DeviceLog
import studio.ai.buh.state.UiState
import studio.ai.buh.state.activeNote
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.DragHandle
import studio.ai.buh.ui.components.DragOverlay
import studio.ai.buh.ui.components.DragReorderState
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.dragContainer
import studio.ai.buh.ui.components.dragItem
import studio.ai.buh.ui.components.draggedPlaceholder
import studio.ai.buh.ui.components.IconAction
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.components.searchHighlight
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.headingStyle

class NoteActions(
    val onCreate: (folder: String?) -> Unit,
    val onOpen: (id: String) -> Unit,
    val onUpdate: (NoteItem) -> Unit,
    /** Delete from the editor, then leave it. */
    val onDelete: (id: String) -> Unit,
    val onBack: () -> Unit,
    val onToggleFolder: (String) -> Unit,
    val onShiftMode: (Boolean) -> Unit,
    val onReorder: (noteId: String, folder: String, index: Int) -> Unit,
    val onFocusTitleConsumed: () -> Unit,
)

private const val UNTITLED = "Untitled Note"

/** NotesScreen.tsx */
@Composable
fun NotesScreen(state: UiState, inner: Boolean, actions: NoteActions) {
    val folders = state.noteFolders.ifEmpty { listOf("Work") }
    val active = state.activeNote
    // Hoisted so the list keeps its scroll position while a note is open (cover screen) and after back.
    val listScroll = rememberScrollState()

    if (inner) {
        val gap = if (state.settings.hingeAwareSplit) 20.dp else 12.dp
        studio.ai.buh.ui.shell.HingeSplitRow(
            state.settings.hingeAwareSplit, gap, Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp),
            left = {
                Box(Modifier.fillMaxSize().verticalScroll(listScroll)) {
                    NoteList(state, folders, actions)
                }
            },
        ) {
            Box(Modifier.fillMaxSize()) {
                NoteEditor(active, folders, showBack = state.noteReturnScreen != null, focusTitle = active != null && state.focusTitleNoteId == active.id, actions = actions)
            }
        }
    } else if (state.noteEditing && active != null) {
        Box(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp)) {
            NoteEditor(active, folders, showBack = true, focusTitle = state.focusTitleNoteId == active.id, actions = actions)
        }
    } else {
        Box(Modifier.fillMaxSize().verticalScroll(listScroll).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp)) {
            NoteList(state, folders, actions)
        }
    }
}

// ---- List --------------------------------------------------------------------------------------

private fun previewText(note: NoteItem): String =
    (note.blocks.firstOrNull { it.type != NoteBlockType.Heading && it.text.isNotBlank() }
        ?: note.blocks.firstOrNull { it.text.isNotBlank() })?.text ?: "Empty note"

private val WHITESPACE = Regex("\\s+")

@Composable
private fun NoteList(state: UiState, folders: List<String>, actions: NoteActions) {
    val c = Buh.colors
    val shift = state.noteShiftMode
    // Notes in an unknown folder are listed under the first one.
    val byFolder: Map<String, List<NoteItem>> = remember(state.notes, folders) {
        if (folders.isEmpty()) return@remember emptyMap()
        val known = folders.toHashSet()
        val grouped = state.notes.groupBy { if (it.folder in known) it.folder else folders.first() }
        folders.associateWith { grouped[it].orEmpty() }
    }

    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Notes", style = headingStyle(Buh.shapes.headingSize, c.text900))
            Spacer(Modifier.weight(1f))
            if (shift) {
                Chip("Done", ChipTone.Accent, { actions.onShiftMode(false) }, size = 13f,
                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), leadingIcon = Lucide.Check)
            } else {
                if (state.notes.isNotEmpty()) {
                    Chip("Shift", ChipTone.Subtle, { actions.onShiftMode(true) }, size = 13f,
                        padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp), leadingIcon = Lucide.ArrowUpDown)
                    Spacer(Modifier.width(6.dp))
                }
                Chip("New note", ChipTone.Accent, { actions.onCreate(null) }, size = 13f,
                    padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp), leadingIcon = Lucide.Plus)
            }
        }
        if (shift) {
            Text("Drag notes to shift their order or move between folders.", style = bodyStyle(12.5f, c.text500), modifier = Modifier.padding(horizontal = 2.dp))
        }

        // Shift mode: drag a note by its grip to another place or folder (arrows still work).
        val drag = remember { DragReorderState() }
        fun folderKey(f: String) = "folder:$f"
        /** Where the dragged note would land: (folder, index among that folder's other notes, drop line y). */
        fun dropTarget(): Triple<String, Int, Float?>? {
            val id = drag.draggingKey as? String ?: return null
            val folder = (drag.groupAt(folders.map(::folderKey)) as? String)?.removePrefix("folder:") ?: return null
            val others = byFolder[folder].orEmpty().filter { it.id != id }
            if (folder in state.collapsedFolders || others.isEmpty()) {
                return Triple(folder, others.size, drag.boundsOf(folderKey(folder))?.let { it.bottom - 6f })
            }
            val keys: List<Any> = others.map { it.id }
            val index = drag.insertionIndex(keys)
            return Triple(folder, index, drag.lineY(keys, index))
        }
        val target = dropTarget()

        Box(Modifier.fillMaxWidth().dragContainer(drag)) {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            folders.forEachIndexed { folderIdx, folder ->
                val notes = byFolder[folder].orEmpty()
                val collapsed = folder in state.collapsedFolders
                Column(
                    Modifier.fillMaxWidth().dragItem(drag, folderKey(folder)).buhCard()
                        .then(if (target?.first == folder) Modifier.border(1.dp, c.accent, Buh.shapes.card) else Modifier),
                ) {
                    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).plainClickable { actions.onToggleFolder(folder) },
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(if (collapsed) Lucide.ChevronRight else Lucide.ChevronDown, null, Modifier.size(16.dp), tint = c.text400)
                            Icon(
                                if (collapsed) Lucide.Folder else Lucide.FolderOpen, null, Modifier.size(16.dp),
                                tint = if (collapsed) c.text400 else c.accentText,
                            )
                            Text(
                                folder, style = bodyStyle(14.5f, c.text900, FontWeight.SemiBold, Leading.SNUG),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                            )
                            Text("${notes.size}", style = bodyStyle(12f, c.text400, tabular = true))
                        }
                        if (!shift) {
                            Box(
                                Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable { actions.onCreate(folder) }.padding(6.dp),
                            ) { Icon(Lucide.Plus, "New note in $folder", Modifier.size(14.dp), tint = c.text500) }
                        }
                    }
                    if (!collapsed) {
                        Hairline()
                        if (notes.isEmpty()) {
                            Text(
                                if (shift) "Drop a note here" else "No notes in this folder",
                                style = bodyStyle(13f, if (shift) c.text500 else c.text400),
                                modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
                            )
                        } else {
                            notes.forEachIndexed { idx, note ->
                                if (idx > 0) Hairline()
                                if (shift) {
                                    ShiftRow(
                                        note = note,
                                        drag = drag,
                                        onDrop = { dropTarget()?.let { (f, i, _) -> actions.onReorder(note.id, f, i) } },
                                        canUp = idx > 0 || folderIdx > 0,
                                        canDown = idx < notes.lastIndex || folderIdx < folders.lastIndex,
                                        onUp = {
                                            if (idx > 0) actions.onReorder(note.id, folder, idx - 1)
                                            else if (folderIdx > 0) {
                                                val prev = folders[folderIdx - 1]
                                                actions.onReorder(note.id, prev, byFolder[prev].orEmpty().size)
                                            }
                                        },
                                        onDown = {
                                            if (idx < notes.lastIndex) actions.onReorder(note.id, folder, idx + 1)
                                            else if (folderIdx < folders.lastIndex) actions.onReorder(note.id, folders[folderIdx + 1], 0)
                                        },
                                    )
                                } else {
                                    Box(Modifier.searchHighlight(note.id == state.highlightId)) {
                                        NoteRow(note) { actions.onOpen(note.id) }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
        val dragged = state.notes.firstOrNull { it.id == drag.draggingKey }
        if (shift && dragged != null) {
            DragOverlay(drag, target?.third) { DraggedNoteRow(dragged) }
        }
        }
    }
}

@Composable
private fun DraggedNoteRow(note: NoteItem) {
    val c = Buh.colors
    val s = Buh.shapes
    Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = s.rowPaddingH, top = s.rowPaddingV, bottom = s.rowPaddingV), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(width = 28.dp, height = 40.dp), contentAlignment = Alignment.Center) {
            Icon(Lucide.GripVertical, null, Modifier.size(16.dp), tint = c.text600)
        }
        Column(Modifier.weight(1f)) {
            NoteTitleLine(note)
            NotePreview(note, bodyStyle(13f, c.text500), Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun NoteTitleLine(note: NoteItem, modifier: Modifier = Modifier) {
    val c = Buh.colors
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(
            note.title.ifBlank { UNTITLED }, style = bodyStyle(15f, c.text900, FontWeight.SemiBold, Leading.SNUG),
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
        )
        if (note.pinned) Icon(Lucide.Pin, "Pinned", Modifier.size(14.dp), tint = c.accentText)
    }
}

@Composable
private fun NoteRow(note: NoteItem, onOpen: () -> Unit) {
    val s = Buh.shapes
    Column(Modifier.fillMaxWidth().plainClickable(onClick = onOpen).padding(horizontal = s.rowPaddingH, vertical = s.rowPaddingV)) {
        NoteTitleLine(note, Modifier.fillMaxWidth())
        NotePreview(note, bodyStyle(13f, Buh.colors.text500, leading = Leading.SNUG), Modifier.padding(top = 2.dp))
    }
}

/** Second line of a note row: formatted (syntax hidden) when the note has Markdown on, like the web. */
@Composable
private fun NotePreview(note: NoteItem, style: TextStyle, modifier: Modifier) {
    val text = previewText(note)
    if (note.markdownEnabled == true && note.blocks.any { it.text.isNotBlank() }) {
        MarkdownPreviewText(text, style, Buh.colors, modifier)
    } else {
        Text(text, style = style, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = modifier)
    }
}

@Composable
private fun ShiftRow(
    note: NoteItem,
    drag: DragReorderState,
    onDrop: () -> Unit,
    canUp: Boolean,
    canDown: Boolean,
    onUp: () -> Unit,
    onDown: () -> Unit,
) {
    val c = Buh.colors
    val s = Buh.shapes
    Row(
        Modifier.fillMaxWidth().dragItem(drag, note.id).draggedPlaceholder(drag, note.id)
            .padding(start = 4.dp, end = s.rowPaddingH, top = s.rowPaddingV, bottom = s.rowPaddingV),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        DragHandle(drag, note.id, "Drag ${note.title.ifBlank { UNTITLED }}", onDrop = onDrop)
        Column(Modifier.weight(1f)) {
            NoteTitleLine(note)
            NotePreview(note, bodyStyle(13f, c.text500), Modifier.padding(top = 2.dp))
        }
        Spacer(Modifier.width(8.dp))
        StepButton(Lucide.ArrowUp, "Move ${note.title.ifBlank { UNTITLED }} up", canUp, onUp)
        Spacer(Modifier.width(4.dp))
        StepButton(Lucide.ArrowDown, "Move ${note.title.ifBlank { UNTITLED }} down", canDown, onDown)
    }
}

@Composable
private fun StepButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val c = Buh.colors
    Box(
        Modifier.graphicsLayer { alpha = if (enabled) 1f else 0.3f }.clip(Buh.shapes.button).background(c.subtle)
            .plainClickable(enabled = enabled, onClick = onClick).padding(6.dp),
    ) { Icon(icon, label, Modifier.size(14.dp), tint = c.text600) }
}

// ---- Editor ------------------------------------------------------------------------------------

private fun newBlockId() = Ids.generic("b")

private fun Modifier.onBackspaceWhenEmpty(isEmpty: () -> Boolean, action: () -> Unit): Modifier =
    onPreviewKeyEvent { e ->
        if (e.type == KeyEventType.KeyDown && e.key == Key.Backspace && isEmpty()) {
            action()
            true
        } else {
            false
        }
    }

/**
 * The editor ignores the text fields' own "bring into view" requests (on focus, on typing, and when the
 * keyboard shrinks the editor): [CaretScroller] does all of that scrolling itself, so opening the
 * keyboard is a single motion rather than the system's scroll followed by a correction.
 */
@OptIn(ExperimentalFoundationApi::class)
private object NoAutoScroll : BringIntoViewSpec {
    override fun calculateScrollDistance(offset: Float, size: Float, containerSize: Float): Float = 0f
}

/** Scrolls the note editor so a caret is on screen; [viewport] is the editor's visible area. */
private class CaretScroller(val scroll: ScrollState) {
    var viewport: LayoutCoordinates? = null

    /**
     * Measured in window coordinates against what will be visible: the editor's on-screen area, cut off
     * at the top of the keyboard ([imeBottom] px up from the window's bottom, its final height). With
     * [animate] the scroll runs alongside the keyboard's slide-in, so the line rises with it.
     */
    suspend fun reveal(field: LayoutCoordinates, caret: Rect, margin: Float, imeBottom: Int, animate: Boolean) {
        val vp = viewport ?: return
        if (!vp.isAttached || !field.isAttached) return
        val area = vp.boundsInWindow()
        val windowHeight = vp.findRootCoordinates().size.height.toFloat()
        val visibleTop = area.top
        val visibleBottom = minOf(area.bottom, windowHeight - imeBottom)
        if (visibleBottom - visibleTop < 2 * margin) return
        val top = field.localToWindow(Offset(0f, caret.top)).y - margin
        val bottom = field.localToWindow(Offset(0f, caret.bottom)).y + margin
        val d = when {
            top < visibleTop -> top - visibleTop
            bottom > visibleBottom -> minOf(bottom - visibleBottom, top - visibleTop)
            else -> 0f
        }
        if (d == 0f) return
        if (animate) {
            scroll.animateScrollBy(d, androidx.compose.animation.core.tween(KEYBOARD_SLIDE_MS, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        } else {
            scroll.scrollBy(d)
        }
    }
}

/** About how long Android's keyboard takes to slide in. */
private const val KEYBOARD_SLIDE_MS = 280

/** How long after a tap on a table note a caret moved by something else is put back. */
private const val TAP_CARET_HOLD_MS = 700L

/**
 * While the keyboard slides in, the editor shrinks a little each frame; this fills the part it hasn't
 * shrunk yet, so the scroll to the caret (done once, up front) isn't cut short and nothing moves after.
 * Its own small scope, so only it recomposes each frame.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun KeyboardCatchUpSpace() {
    val density = LocalDensity.current
    val pending = WindowInsets.imeAnimationTarget.getBottom(density) - WindowInsets.ime.getBottom(density)
    if (pending > 0) Spacer(Modifier.height(with(density) { pending.toDp() }))
}

private val LocalCaretScroller =androidx.compose.runtime.staticCompositionLocalOf<CaretScroller?> { null }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PlaceholderField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    placeholder: String,
    style: TextStyle,
    placeholderColor: Color,
    singleLine: Boolean,
    modifier: Modifier,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    preview: (@Composable (startEditing: (caret: Int, windowY: Float) -> Unit) -> Unit)? = null,
) {
    // Window y of the tap that switched [preview] to editing: the caret's line is scrolled to sit there.
    val tapAnchor = remember { arrayOfNulls<Float>(1) }
    // Caret asked for by that tap, the text then, and when: anything moving the caret straight after
    // (focus, the keyboard connecting) is put back, and logged so it can be tracked down.
    val tapCaret = remember { arrayOfNulls<Pair<Int, String>>(1) }
    val tapTime = remember { LongArray(1) }
    val tapCorrections = remember { IntArray(1) }
    val context = androidx.compose.ui.platform.LocalContext.current
    val latestOnChange by androidx.compose.runtime.rememberUpdatedState(onValueChange)
    val hold = remember { HoldOnDoubleTap() }
    // Keep the caret (not the whole field) in view: after typing, moving it, and once the keyboard is up.
    val scroller = LocalCaretScroller.current
    val layout = remember { arrayOfNulls<TextLayoutResult>(1) }
    val coords = remember { arrayOfNulls<LayoutCoordinates>(1) }
    var focused by remember { mutableStateOf(false) }
    val density = LocalDensity.current
    // Where the keyboard will end up: known the moment it starts opening (it changes once, not per frame).
    val imeTarget = WindowInsets.imeAnimationTarget.getBottom(density)
    val margin = with(density) { 40.dp.toPx() }
    fun caretRect(): Pair<LayoutCoordinates, Rect>? {
        val l = layout[0] ?: return null
        val c = coords[0] ?: return null
        val end = value.selection.end
        val mapped = runCatching { visualTransformation.filter(AnnotatedString(value.text)).offsetMapping.originalToTransformed(end) }
            .getOrDefault(end).coerceIn(0, l.layoutInput.text.length)
        return c to l.getCursorRect(mapped)
    }
    // Keyboard opening: one scroll, started straight away and timed with the slide-in.
    LaunchedEffect(focused, imeTarget) {
        if (!focused || scroller == null || imeTarget == 0) return@LaunchedEffect
        // Leaving a preview: wait until the effect below has laid out the text and placed the tapped line.
        while (tapAnchor[0] != null) withFrameNanos { }
        val (c, r) = caretRect() ?: return@LaunchedEffect
        scroller.reveal(c, r, margin, imeTarget, animate = true)
    }
    // Typing or moving the caret: follow it as soon as the new text is laid out.
    LaunchedEffect(focused, value.text, value.selection) {
        if (!focused) return@LaunchedEffect
        val tapped = tapCaret[0]
        if (tapped != null) {
            val (want, textThen) = tapped
            if (android.os.SystemClock.uptimeMillis() - tapTime[0] > TAP_CARET_HOLD_MS || value.text != textThen) {
                tapCaret[0] = null
            } else if (value.selection != TextRange(want)) {
                if (tapCorrections[0]++ == 0) {
                    DeviceLog.add(
                        context, "Table note caret moved after tap",
                        "wanted $want, got ${value.selection.start}–${value.selection.end} · length ${value.text.length}", source = "app",
                    )
                }
                latestOnChange(value.copy(selection = TextRange(want)))
                return@LaunchedEffect
            }
        }
        if (scroller == null) return@LaunchedEffect
        withFrameNanos { }
        val anchor = tapAnchor[0]
        if (anchor != null) {
            // The preview just turned into the raw text (a table grid unravels and changes height):
            // keep the tapped line where the finger was instead of jumping.
            withFrameNanos { }
            tapAnchor[0] = null
            val moved = caretRect()?.let { (c, r) -> if (c.isAttached) scroller.scroll.scrollBy(c.localToWindow(Offset(0f, r.center.y)).y - anchor) else null }
            DeviceLog.add(context, "Table note tapped", "caret ${value.selection.start} of ${value.text.length} · scrolled ${moved?.toInt()} px", source = "app")
            withFrameNanos { }
        }
        val (c, r) = caretRect() ?: return@LaunchedEffect
        scroller.reveal(c, r, margin, imeTarget, animate = false)
    }
    // A read-only view (e.g. a Markdown table grid) while not editing; the field stays composed, at no
    // height, so it can still take focus. Tapping the view puts the caret there and starts editing.
    val fieldFocus = remember { FocusRequester() }
    val showPreview = preview != null && !focused
    Box(modifier) {
        if (showPreview) {
            preview!!.invoke { pos, windowY ->
                val caret = pos.coerceIn(0, value.text.length)
                tapAnchor[0] = windowY
                tapCaret[0] = caret to value.text
                tapTime[0] = android.os.SystemClock.uptimeMillis()
                tapCorrections[0] = 0
                onValueChange(value.copy(selection = TextRange(caret)))
                runCatching { fieldFocus.requestFocus() }
            }
        } else if (value.text.isEmpty() && placeholder.isNotEmpty()) {
            Text(placeholder, style = style.copy(color = placeholderColor, textDecoration = null), maxLines = 1)
        }
        ProvideHoldOnDoubleTap(hold) {
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = singleLine,
                textStyle = style,
                cursorBrush = SolidColor(Buh.colors.accentText),
                keyboardOptions = if (singleLine) KeyboardOptions(imeAction = ImeAction.Next) else KeyboardOptions.Default,
                keyboardActions = keyboardActions,
                visualTransformation = visualTransformation,
                onTextLayout = { layout[0] = it },
                modifier = Modifier.fillMaxWidth()
                    .then(if (showPreview) Modifier.requiredHeight(0.dp).graphicsLayer { alpha = 0f } else Modifier)
                    .focusRequester(fieldFocus)
                    .onGloballyPositioned { coords[0] = it }
                    .onFocusChanged { focused = it.isFocused }
                    .doubleTapHolds(value, hold),
            )
        }
    }
}

/** renderEditor() */
@Composable
private fun NoteEditor(note: NoteItem?, folders: List<String>, showBack: Boolean, focusTitle: Boolean, actions: NoteActions) {
    val c = Buh.colors
    if (note == null) {
        Box(Modifier.fillMaxSize().buhCard().padding(24.dp), contentAlignment = Alignment.Center) {
            Text("Create or select a note to begin editing.", style = bodyStyle(14f, c.text400))
        }
        return
    }
    key(note.id) { EditorBody(note, folders, showBack, focusTitle, actions) }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun EditorBody(note: NoteItem, folders: List<String>, showBack: Boolean, focusTitle: Boolean, actions: NoteActions) {
    val c = Buh.colors
    val fields = remember { mutableStateMapOf<String, TextFieldValue>() }
    val requesters = remember { mutableMapOf<String, FocusRequester>() }
    val titleRequester = remember { FocusRequester() }
    var title by remember { mutableStateOf(TextFieldValue(note.title, TextRange(note.title.length))) }
    var activeBlockId by remember { mutableStateOf<String?>(null) }
    var focusedBlockId by remember { mutableStateOf<String?>(null) }
    /** blockId to caretAtEnd */
    var pendingFocus by remember { mutableStateOf<Pair<String, Boolean>?>(null) }
    /** Exact caret for [pendingFocus] (e.g. the join point after two paragraphs merge). */
    var pendingCaret by remember { mutableStateOf<Int?>(null) }
    val markdownOn = note.markdownEnabled == true

    /** "Select all" covers the whole note (title + every block); see [NoteTextToolbar]. */
    var wholeNote by remember { mutableStateOf(false) }
    var titleFocused by remember { mutableStateOf(false) }
    val baseToolbar = androidx.compose.ui.platform.LocalTextToolbar.current
    val clipboard = androidx.compose.ui.platform.LocalClipboardManager.current
    val noteToolbar = remember(baseToolbar) { NoteTextToolbar(baseToolbar) }
    val editorScroll = rememberScrollState()
    val caretScroller = remember(editorScroll) { CaretScroller(editorScroll) }
    /** Text this editor last sent per block: until the note state catches up, the field keeps its own value (and caret). */
    val sent = remember { mutableMapOf<String, String>() }
    val context = androidx.compose.ui.platform.LocalContext.current

    fun requester(id: String) = requesters.getOrPut(id) { FocusRequester() }
    fun valueOf(b: NoteBlock): TextFieldValue {
        val v = fields[b.id] ?: return TextFieldValue(b.text, TextRange(b.text.length))
        if (v.text == b.text) {
            sent.remove(b.id)
            return v
        }
        if (v.text == sent[b.id]) return v
        // Changed elsewhere (e.g. from Drive): keep the caret where it was instead of jumping to the end.
        return TextFieldValue(b.text, TextRange(v.selection.start.coerceAtMost(b.text.length), v.selection.end.coerceAtMost(b.text.length)))
    }
    fun commit(blocks: List<NoteBlock>) = actions.onUpdate(note.copy(blocks = blocks, updatedAt = "Edited just now"))
    fun updateBlock(id: String, f: (NoteBlock) -> NoteBlock) = commit(note.blocks.map { if (it.id == id) f(it) else it })

    /** Two paragraphs left next to each other at [at] / [at]+1 become one, so no invisible split is left. */
    fun joinParagraphs(blocks: MutableList<NoteBlock>, at: Int): Int? {
        val a = blocks.getOrNull(at) ?: return null
        val b = blocks.getOrNull(at + 1) ?: return null
        if (a.type != NoteBlockType.Paragraph || b.type != NoteBlockType.Paragraph) return null
        val sep = if (a.text.isEmpty() || b.text.isEmpty()) "" else "\n"
        blocks[at] = a.copy(text = a.text + sep + b.text)
        blocks.removeAt(at + 1)
        fields.remove(a.id)
        return a.text.length + sep.length
    }

    fun removeBlock(id: String, focusPrevious: Boolean) {
        val idx = note.blocks.indexOfFirst { it.id == id }
        val remaining = note.blocks.filterNot { it.id == id }.toMutableList()
        if (remaining.isNotEmpty()) {
            val joinedAt = if (idx > 0) joinParagraphs(remaining, idx - 1) else null
            if (focusPrevious) {
                remaining.getOrNull(maxOf(0, idx - 1))?.let {
                    pendingFocus = it.id to true
                    pendingCaret = joinedAt
                }
            }
            commit(remaining)
        } else {
            val replacement = NoteBlock(newBlockId(), NoteBlockType.Paragraph, "")
            if (focusPrevious) pendingFocus = replacement.id to false
            commit(listOf(replacement))
        }
    }

    fun appendBlock(type: NoteBlockType, afterId: String?) {
        val nb = NoteBlock(newBlockId(), type, "", if (type == NoteBlockType.Checklist) false else null)
        pendingFocus = nb.id to true
        if (afterId != null) {
            val idx = note.blocks.indexOfFirst { it.id == afterId }
            commit(note.blocks.toMutableList().apply { add(idx + 1, nb) })
        } else {
            commit(note.blocks + nb)
        }
    }

    fun convertToParagraph(id: String) {
        pendingFocus = id to false
        commit(note.blocks.map { if (it.id == id) NoteBlock(it.id, NoteBlockType.Paragraph, "") else it })
    }

    /** handleStartFormattedBlock: Heading / Checklist / List toolbar buttons. */
    fun startFormatted(type: NoteBlockType) {
        val nb = NoteBlock(newBlockId(), type, "", if (type == NoteBlockType.Checklist) false else null)
        pendingFocus = nb.id to false
        val blocks = note.blocks
        if (blocks.isEmpty()) {
            commit(listOf(nb))
            return
        }
        var idx = blocks.indexOfFirst { it.id == activeBlockId }
        val caret: Int
        if (idx == -1) {
            idx = blocks.lastIndex
            caret = blocks[idx].text.length
        } else {
            caret = fields[blocks[idx].id]?.selection?.start ?: blocks[idx].text.length
        }
        val target = blocks[idx]
        val next = blocks.toMutableList()

        if (target.type == NoteBlockType.Paragraph) {
            val text = target.text
            val safe = caret.coerceIn(0, text.length)
            val lineStart = if (safe == 0) 0 else text.lastIndexOf('\n', safe - 1) + 1
            val nl = text.indexOf('\n', safe)
            val lineEnd = if (nl == -1) text.length else nl
            val currentLine = text.substring(lineStart, lineEnd)
            val replacement = mutableListOf<NoteBlock>()
            if (currentLine.isBlank()) {
                // Empty line inside the paragraph: the formatted block starts on that exact line.
                val before = if (lineStart > 0) text.substring(0, lineStart - 1) else ""
                val after = if (lineEnd < text.length) text.substring(lineEnd + 1) else ""
                if (before.isNotEmpty()) replacement += target.copy(text = before)
                replacement += nb
                if (after.isNotEmpty()) replacement += NoteBlock(newBlockId(), NoteBlockType.Paragraph, after)
            } else {
                // Non-empty line: insert right after the current line.
                val before = text.substring(0, lineEnd)
                val after = if (lineEnd < text.length) text.substring(lineEnd + 1) else ""
                replacement += target.copy(text = before)
                replacement += nb
                if (after.isNotEmpty()) replacement += NoteBlock(newBlockId(), NoteBlockType.Paragraph, after)
            }
            next.removeAt(idx)
            next.addAll(idx, replacement)
            commit(next)
            return
        }
        if (target.text.isBlank()) {
            next[idx] = nb // convert an empty heading/checklist/list row in place
        } else {
            next.add(idx + 1, nb)
        }
        commit(next)
    }

    // "Select all" in a body field selects every block (the title is left out); in the title it's the title only.
    fun selectWholeNote() {
        wholeNote = true
        for (b in note.blocks) fields[b.id] = TextFieldValue(b.text, TextRange(0, b.text.length))
    }

    /** Leave whole-note selection; every block except [keepId] collapses its selection. */
    fun exitWholeNote(keepId: String?) {
        wholeNote = false
        for (b in note.blocks) if (b.id != keepId) fields[b.id] = TextFieldValue(b.text, TextRange(b.text.length))
    }

    /** Typing, deleting or pasting over the whole selection: the body becomes one paragraph holding [body]. */
    fun replaceWholeNote(body: String, keepBlockId: String?) {
        wholeNote = false
        baseToolbar.hide()
        fields.clear()
        val id = keepBlockId ?: newBlockId()
        val blocks = listOf(NoteBlock(id, NoteBlockType.Paragraph, body))
        if (note.blocks.firstOrNull { it.id == keepBlockId }?.type != NoteBlockType.Paragraph) pendingFocus = id to true
        commit(blocks)
    }

    fun wholeNoteText(): String = studio.ai.buh.logic.DriveNotes.toPlainText(note)

    val activeId = { note.blocks.firstOrNull { it.id == activeBlockId }?.id }
    noteToolbar.wholeNoteSelected = { wholeNote }
    noteToolbar.inTitle = { titleFocused }
    noteToolbar.canSelectWholeNote = { note.blocks.size > 1 }
    noteToolbar.selectWholeNote = { selectWholeNote() }
    noteToolbar.copyWholeNote = {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(wholeNoteText()))
        baseToolbar.hide()
        exitWholeNote(activeId())
    }
    noteToolbar.cutWholeNote = {
        clipboard.setText(androidx.compose.ui.text.AnnotatedString(wholeNoteText()))
        replaceWholeNote("", activeId())
    }
    noteToolbar.pasteOverWholeNote = {
        replaceWholeNote(clipboard.getText()?.text.orEmpty(), activeId())
    }

    fun focusDefaultWritingArea() {
        val last = note.blocks.lastOrNull()
        if (last != null && last.type == NoteBlockType.Paragraph) {
            pendingFocus = last.id to true
        } else {
            appendBlock(NoteBlockType.Paragraph, null)
        }
    }

    LaunchedEffect(pendingFocus, note.blocks) {
        val p = pendingFocus ?: return@LaunchedEffect
        val b = note.blocks.firstOrNull { it.id == p.first } ?: return@LaunchedEffect
        val caret = pendingCaret?.coerceIn(0, b.text.length) ?: if (p.second) b.text.length else 0
        fields[b.id] = TextFieldValue(b.text, TextRange(caret))
        activeBlockId = b.id
        runCatching { requester(b.id).requestFocus() }
        pendingFocus = null
        pendingCaret = null
    }
    LaunchedEffect(focusTitle) {
        if (focusTitle) {
            runCatching { titleRequester.requestFocus() }
            actions.onFocusTitleConsumed()
        }
    }

    val wordCount = remember(note.blocks) { note.blocks.sumOf { b -> b.text.trim().split(WHITESPACE).count { it.isNotEmpty() } } }
    val bodyStyle15 = bodyStyle(15f, c.text700, leading = Leading.RELAXED)

    Column(Modifier.fillMaxSize().buhCard()) {
        // Header: back · folder · N words ........ Pin · delete
        Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (showBack) {
                IconAction(Lucide.ArrowLeft, "Back to notes", actions.onBack, tint = c.text500, iconSize = 20.dp)
                Spacer(Modifier.width(2.dp))
            }
            FolderDropdown(if (note.folder in folders) note.folder else folders.first(), folders) {
                actions.onUpdate(note.copy(folder = it))
            }
            Spacer(Modifier.width(8.dp))
            Text("$wordCount words", style = bodyStyle(12f, c.text400, tabular = true), maxLines = 1, modifier = Modifier.weight(1f))
            Chip(
                if (note.pinned) "Pinned" else "Pin",
                if (note.pinned) ChipTone.AccentSoft else ChipTone.Subtle,
                { actions.onUpdate(note.copy(pinned = !note.pinned)) },
                size = 12.5f, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), leadingIcon = Lucide.Pin,
            )
            Spacer(Modifier.width(4.dp))
            IconAction(Lucide.Trash2, "Delete note", { actions.onDelete(note.id) }, tint = c.text400)
        }
        Hairline()

        // Writing canvas
        androidx.compose.runtime.CompositionLocalProvider(
            androidx.compose.ui.platform.LocalTextToolbar provides noteToolbar,
            LocalBringIntoViewSpec provides NoAutoScroll,
            LocalCaretScroller provides caretScroller,
        ) {
        Column(
            Modifier.weight(1f).fillMaxWidth()
                .onGloballyPositioned { caretScroller.viewport = it }
                .verticalScroll(editorScroll).padding(14.dp),
        ) {
            PlaceholderField(
                value = title,
                onValueChange = { v ->
                    if (wholeNote) exitWholeNote(null)
                    title = v
                    if (v.text != note.title) actions.onUpdate(note.copy(title = v.text, updatedAt = "Edited just now"))
                },
                placeholder = "Title",
                style = bodyStyle(19f, c.text900, FontWeight.SemiBold, Leading.SNUG, family = BuhFonts.display),
                placeholderColor = c.text400,
                singleLine = true,
                modifier = Modifier.fillMaxWidth().focusRequester(titleRequester).onFocusChanged { titleFocused = it.hasFocus },
                keyboardActions = KeyboardActions(onNext = {
                    val first = note.blocks.firstOrNull()
                    if (first != null) pendingFocus = first.id to true else appendBlock(NoteBlockType.Paragraph, null)
                }),
            )
            Spacer(Modifier.size(10.dp))
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                note.blocks.forEachIndexed { blockIdx, block ->
                    key(block.id) {
                        val v = valueOf(block)
                        val isTable = remember(block.text) { hasMarkdownTable(block.text) }
                        val onChange: (TextFieldValue) -> Unit = { nv ->
                            if (wholeNote && nv.text != block.text) {
                                replaceWholeNote(nv.text, block.id)
                            } else {
                                if (wholeNote && nv.selection != TextRange(0, nv.text.length)) exitWholeNote(block.id)
                                fields[block.id] = nv
                                activeBlockId = block.id
                                if (nv.text != block.text) {
                                    val added = nv.text.count { it == '\n' } - block.text.count { it == '\n' }
                                    if (added >= 2) {
                                        DeviceLog.add(
                                            context, "Editor added $added line breaks at once",
                                            "${note.title.ifBlank { UNTITLED }.take(40)} · length ${block.text.length} → ${nv.text.length} · " +
                                                "caret ${v.selection.start} → ${nv.selection.start}" + if (focusedBlockId == block.id) "" else " · not focused",
                                            source = "app",
                                        )
                                    }
                                    sent[block.id] = nv.text
                                    updateBlock(block.id) { it.copy(text = nv.text) }
                                }
                            }
                        }
                        val fieldMod = Modifier
                            .focusRequester(requester(block.id))
                            .onFocusChanged {
                                if (it.isFocused) {
                                    activeBlockId = block.id
                                    focusedBlockId = block.id
                                } else if (focusedBlockId == block.id) {
                                    focusedBlockId = null
                                }
                            }
                        // MarkdownLiveField: paragraphs get block syntax (# > -), other rows inline only.
                        val md: VisualTransformation = if (markdownOn) {
                            MarkdownLiveTransformation(
                                v.selection.start, v.selection.end, focusedBlockId == block.id,
                                allowBlockSyntax = block.type == NoteBlockType.Paragraph, colors = c,
                            )
                        } else VisualTransformation.None
                        when (block.type) {
                            NoteBlockType.Heading -> PlaceholderField(
                                v, onChange, "Section heading...",
                                bodyStyle(16f, c.text900, FontWeight.SemiBold, Leading.SNUG, family = BuhFonts.display),
                                c.text400, singleLine = true,
                                modifier = fieldMod.fillMaxWidth().padding(top = 4.dp)
                                    .onBackspaceWhenEmpty({ block.text.isEmpty() }) { removeBlock(block.id, true) },
                                keyboardActions = KeyboardActions(onNext = { appendBlock(NoteBlockType.Paragraph, block.id) }),
                                visualTransformation = md,
                            )
                            NoteBlockType.Checklist -> Row(verticalAlignment = Alignment.Top) {
                                val checked = block.checked == true
                                val box = RoundedCornerShape(4.dp)
                                var bm = Modifier.padding(top = 4.dp).size(20.dp).clip(box).background(if (checked) c.accent else Color.Transparent)
                                if (!checked) bm = bm.border(2.dp, c.text300, box)
                                Box(bm.plainClickable { updateBlock(block.id) { it.copy(checked = !checked) } }, contentAlignment = Alignment.Center) {
                                    if (checked) Icon(Lucide.Check, "Toggle checklist item", Modifier.size(12.dp), tint = c.accentFg)
                                }
                                Spacer(Modifier.width(10.dp))
                                PlaceholderField(
                                    v, onChange, "To-do item...",
                                    bodyStyle15.copy(
                                        color = if (checked) c.text400 else c.text700,
                                        textDecoration = if (checked) TextDecoration.LineThrough else null,
                                    ),
                                    c.text400, singleLine = true,
                                    modifier = fieldMod.weight(1f)
                                        .onBackspaceWhenEmpty({ block.text.isEmpty() }) { removeBlock(block.id, true) },
                                    keyboardActions = KeyboardActions(onNext = {
                                        if (block.text.isBlank()) convertToParagraph(block.id) else appendBlock(NoteBlockType.Checklist, block.id)
                                    }),
                                    visualTransformation = md,
                                )
                                IconAction(Lucide.X, "Remove checklist row", { removeBlock(block.id, false) }, tint = c.text400, padding = 4.dp)
                            }
                            NoteBlockType.Bullet -> Row(Modifier.padding(start = 4.dp), verticalAlignment = Alignment.Top) {
                                Box(Modifier.padding(top = 10.dp).size(6.dp).clip(CircleShape).background(c.text400))
                                Spacer(Modifier.width(10.dp))
                                PlaceholderField(
                                    v, onChange, "List item...", bodyStyle15, c.text400, singleLine = true,
                                    modifier = fieldMod.weight(1f)
                                        .onBackspaceWhenEmpty({ block.text.isEmpty() }) { removeBlock(block.id, true) },
                                    keyboardActions = KeyboardActions(onNext = {
                                        if (block.text.isBlank()) convertToParagraph(block.id) else appendBlock(NoteBlockType.Bullet, block.id)
                                    }),
                                    visualTransformation = md,
                                )
                                IconAction(Lucide.X, "Remove list row", { removeBlock(block.id, false) }, tint = c.text400, padding = 4.dp)
                            }
                            NoteBlockType.Paragraph -> PlaceholderField(
                                v, onChange,
                                if (blockIdx == 0 && note.blocks.size == 1) {
                                    if (markdownOn) "Write in Markdown (**bold**, *italic*, # heading)..." else "Start writing..."
                                } else "",
                                bodyStyle15, c.text400, singleLine = false,
                                modifier = fieldMod.fillMaxWidth()
                                    .onBackspaceWhenEmpty({ block.text.isEmpty() && note.blocks.size > 1 }) { removeBlock(block.id, true) }
                                    // Backspace at the very start joins this paragraph onto a paragraph above it.
                                    .onBackspaceWhenEmpty({
                                        block.text.isNotEmpty() && v.selection.collapsed && v.selection.start == 0 &&
                                            note.blocks.getOrNull(blockIdx - 1)?.type == NoteBlockType.Paragraph
                                    }) {
                                        val list = note.blocks.toMutableList()
                                        val prev = list[blockIdx - 1]
                                        val caret = joinParagraphs(list, blockIdx - 1)
                                        if (caret != null) {
                                            pendingFocus = prev.id to true
                                            pendingCaret = caret
                                            commit(list)
                                        }
                                    },
                                visualTransformation = md,
                                // Markdown tables show as a grid (like Lookup) until the paragraph is tapped.
                                preview = if (markdownOn && !wholeNote && isTable) {
                                    { startEditing -> MarkdownTablePreview(block.text, bodyStyle15, c, startEditing) }
                                } else null,
                            )
                        }
                    }
                }
            }
            // Open writing canvas below the blocks: tapping continues in a paragraph.
            Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).plainClickable { focusDefaultWritingArea() })
            KeyboardCatchUpSpace()
        }
        }

        // Formatting toolbar, pinned above the keyboard
        Hairline()
        Row(Modifier.fillMaxWidth().background(c.subtle).padding(6.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
            ToolbarButton(Lucide.Heading2, "Heading", active = false, Modifier.weight(1f)) { startFormatted(NoteBlockType.Heading) }
            ToolbarButton(Lucide.SquareCheckBig, "Checklist", active = false, Modifier.weight(1f)) { startFormatted(NoteBlockType.Checklist) }
            ToolbarButton(Lucide.ListIcon, "List", active = false, Modifier.weight(1f)) { startFormatted(NoteBlockType.Bullet) }
            ToolbarButton(Lucide.Code2, "Markdown", active = markdownOn, Modifier.weight(1f)) {
                actions.onUpdate(note.copy(markdownEnabled = !markdownOn, updatedAt = "Edited just now"))
            }
        }
    }
}

@Composable
private fun ToolbarButton(icon: ImageVector, label: String, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Buh.colors
    val fg = if (active) c.accentFg else c.text600
    Row(
        modifier.clip(RoundedCornerShape(8.dp)).background(if (active) c.accent else Color.Transparent)
            .plainClickable(onClick = onClick).padding(horizontal = 6.dp, vertical = 6.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = fg)
        Text(label, style = bodyStyle(12f, fg, FontWeight.Medium, Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun FolderDropdown(current: String, folders: List<String>, onSelect: (String) -> Unit) {
    val c = Buh.colors
    var open by remember { mutableStateOf(false) }
    Box {
        Row(
            Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable { open = true }.padding(horizontal = 10.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(current, style = bodyStyle(13f, c.text700, FontWeight.Medium, Leading.TIGHT), maxLines = 1)
            Icon(Lucide.ChevronDown, "Note folder", Modifier.size(14.dp), tint = c.text700)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            for (f in folders) {
                DropdownMenuItem(text = { Text(f, style = bodyStyle(14f, c.text900)) }, onClick = { onSelect(f); open = false })
            }
        }
    }
}
