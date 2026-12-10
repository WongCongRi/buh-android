@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.input.OffsetMapping
import androidx.compose.ui.text.input.TransformedText
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.QuickAdd
import studio.ai.buh.logic.QuickAddParser
import studio.ai.buh.logic.ReminderLabels
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.model.DefaultHome
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TimeFormat
import java.time.ZonedDateTime
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.foundation.layout.ime
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import studio.ai.buh.logic.DateLabels
import studio.ai.buh.logic.Recurrence
import studio.ai.buh.model.INBOX
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.ScreenId
import studio.ai.buh.model.TaskItem
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.EllipsisText
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

private val SheetEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

@Composable
private fun Scrim(visible: Boolean, alpha: Float = 0.35f, onClick: () -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = alpha)).plainClickable(onClick = onClick))
    }
}

@Composable
private fun BottomSheetFrame(visible: Boolean, onDismiss: () -> Unit, content: @Composable () -> Unit) {
    val c = Buh.colors
    // While the sheet slides in or the keyboard opens, the sheet moves up under the finger: a tap aimed
    // at its text box can land on the backdrop. Ignore backdrop taps until things have settled.
    val imeBottom = androidx.compose.foundation.layout.WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current)
    var settledAt by remember { androidx.compose.runtime.mutableLongStateOf(0L) }
    LaunchedEffect(visible, imeBottom) { settledAt = android.os.SystemClock.uptimeMillis() + 450 }
    Box(Modifier.fillMaxSize()) {
        Scrim(visible, onClick = { if (android.os.SystemClock.uptimeMillis() >= settledAt) onDismiss() })
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(220, easing = SheetEasing)) { it },
            exit = slideOutVertically(tween(220, easing = SheetEasing)) { it },
        ) {
            Column(
                Modifier.widthIn(max = 640.dp).fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp)).background(c.card)
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) { content() }
        }
    }
}

/**
 * NlpTaskInput.tsx — single-line field whose recognised tokens (dates, times, lists, priority,
 * reminders, repeats) are highlighted in place as you type.
 */
@Composable
fun NlpTextField(
    value: String,
    onValueChange: (String) -> Unit,
    nlpEnabled: Boolean,
    lists: List<String>,
    placeholder: String,
    onDone: () -> Unit,
    modifier: Modifier = Modifier,
    focusRequester: FocusRequester? = null,
) {
    val c = Buh.colors
    val style = bodyStyle(14.5f, c.text900, leading = 20f / 14.5f)
    val highlight = SpanStyle(background = c.accentSoft, color = c.accentText)
    val transformation = remember(nlpEnabled, lists, highlight) {
        if (!nlpEnabled) {
            VisualTransformation.None
        } else {
            VisualTransformation { text ->
                val annotated = buildAnnotatedString {
                    for (seg in QuickAddParser.tokenize(text.text, true, lists)) {
                        if (seg.kind == QuickAddParser.TokenKind.Text) append(seg.text) else withStyle(highlight) { append(seg.text) }
                    }
                }
                TransformedText(annotated, OffsetMapping.Identity)
            }
        }
    }
    Box(modifier) {
        if (value.isEmpty()) Text(placeholder, style = style.copy(color = c.text400), maxLines = 1, overflow = TextOverflow.Ellipsis)
        BasicTextField(
            value = value,
            onValueChange = onValueChange,
            singleLine = true,
            textStyle = style,
            cursorBrush = SolidColor(c.text900),
            visualTransformation = transformation,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth().then(if (focusRequester != null) Modifier.focusRequester(focusRequester) else Modifier),
        )
    }
}

/** FoldDeviceFrame quick-capture sheet (the + button). */
@Composable
fun QuickAddSheet(state: UiState, inner: Boolean, vm: BuhViewModel) {
    val c = Buh.colors
    var text by rememberSaveable { mutableStateOf("") }
    var listChoice by rememberSaveable { mutableStateOf<String?>(null) }
    var repeatChoice by rememberSaveable { mutableStateOf<Recurrence.Preset?>(null) }
    val focus = remember { FocusRequester() }
    val nlp = state.settings.nlpQuickParse
    val timeFormat = state.settings.timeFormat ?: TimeFormat.H24
    val defaultInbox = state.decisions.defaultHome == DefaultHome.Inbox
    val today = remember(state.todayKey) { DateKeys.parse(state.todayKey) }

    // fabParsedPreview
    val parsed = remember(text, listChoice, nlp, state.taskLists, defaultInbox, state.todayKey) {
        val now = ZonedDateTime.now()
        QuickAdd.adoptReminderTime(
            QuickAdd.nextOccurrence(QuickAddParser.parse(text, nlp, defaultInbox, state.taskLists, listChoice, now) { "preview" }, now),
        )
    }
    val effectiveList = listChoice ?: parsed.category
    val effectiveRecurrence = if (repeatChoice != null) Recurrence.ruleFromPreset(repeatChoice!!, parsed.dateKey, today) else parsed.recurrence
    val activePreset = repeatChoice ?: Recurrence.presetForRule(parsed.recurrence)

    val close = { vm.setQuickAddOpen(false) }
    val submit = {
        if (vm.addQuickTask(text, listChoice, repeatChoice)) {
            text = ""
            listChoice = null
            repeatChoice = null
        }
    }

    BottomSheetFrame(state.quickAddOpen, onDismiss = close) {
        LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Quick capture", style = bodyStyle(15f, c.text900, FontWeight.SemiBold, Leading.TIGHT), modifier = Modifier.weight(1f))
            Box(Modifier.clip(Buh.shapes.button).plainClickable(onClick = close).padding(6.dp)) {
                Icon(Lucide.X, "Close capture", Modifier.size(20.dp), tint = c.text400)
            }
        }
        NlpTextField(
            value = text,
            onValueChange = { text = it },
            nlpEnabled = nlp,
            lists = state.taskLists,
            placeholder = "e.g. Gym every mon, wed 7am remind 15m before #personal",
            onDone = { submit() },
            modifier = Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 14.dp, vertical = 12.dp),
            focusRequester = focus,
        )

        PickerRow("List:", inner) {
            for (opt in (state.taskLists + INBOX).distinct()) {
                Chip(opt, if (effectiveList == opt) ChipTone.AccentSoftBordered else ChipTone.Subtle, { listChoice = opt },
                    size = 12.5f, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
            }
        }
        PickerRow("Repeat:", inner) {
            for (p in Recurrence.PRESETS) {
                Chip(p.label, if (activePreset == p) ChipTone.AccentSoftBordered else ChipTone.Subtle, { repeatChoice = p },
                    size = 12.5f, padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp))
            }
        }

        val reminderChips = if (nlp) parsed.reminders else emptyList()
        if (reminderChips.isNotEmpty() || effectiveRecurrence != null) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                effectiveRecurrence?.let { PreviewChip(Lucide.Repeat, Recurrence.formatLabel(it, today = today)) }
                for (rem in reminderChips) PreviewChip(Lucide.Bell, ReminderLabels.label(rem, timeFormat, today))
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            val summary = when {
                nlp && text.isNotBlank() -> buildString {
                    append(effectiveList)
                    if (effectiveList == INBOX && !parsed.explicitDate && effectiveRecurrence == null) append(" · No date")
                    else append(" · ").append(DateLabels.formatRelativeTaskDate(parsed.dateKey, today = today).label)
                    if (parsed.timeLabel.isNotEmpty() && parsed.timeLabel != NO_TIME_SET) {
                        append(" · ").append(TimeFormats.formatTimeDisplay(parsed.timeLabel, timeFormat))
                    }
                    if (parsed.priority != TaskPriority.Normal) append(" · ").append(parsed.priority.name)
                }
                !nlp -> "Plain capture"
                else -> ""
            }
            Text(summary, style = bodyStyle(12.5f, c.text400, tabular = true), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Chip("Save task", ChipTone.Accent, { submit() }, size = 14f, padding = PaddingValues(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

@Composable
private fun PickerRow(label: String, wrap: Boolean, chips: @Composable () -> Unit) {
    val c = Buh.colors
    if (wrap) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(label, style = bodyStyle(12.5f, c.text400), modifier = Modifier.padding(top = 4.dp, end = 4.dp))
            chips()
        }
    } else {
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(label, style = bodyStyle(12.5f, c.text400), modifier = Modifier.padding(end = 4.dp))
            chips()
        }
    }
}

@Composable
private fun PreviewChip(icon: ImageVector, label: String) {
    val c = Buh.colors
    Row(
        Modifier.clip(Buh.shapes.button).background(c.accentSoft).border(1.dp, c.accentBorder, Buh.shapes.button)
            .padding(horizontal = 8.dp, vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Icon(icon, null, Modifier.size(14.dp), tint = c.accentText)
        Text(label, style = bodyStyle(12f, c.accentText, FontWeight.Medium, Leading.TIGHT, tabular = true), maxLines = 1)
    }
}

/** Persistent quick-capture bar under the header (decisions.quickCapture = bar | both). */
@Composable
fun QuickCaptureBar(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    var text by rememberSaveable { mutableStateOf("") }
    val add = { if (vm.addQuickTask(text, null, null)) text = "" }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            NlpTextField(
                value = text,
                onValueChange = { text = it },
                nlpEnabled = state.settings.nlpQuickParse,
                lists = state.taskLists,
                placeholder = "Quick add (e.g. Memo 3pm remind 10m before #work)...",
                onDone = { add() },
                modifier = Modifier.weight(1f).clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 12.dp, vertical = 8.dp),
            )
            Chip("Add", ChipTone.Accent, { add() }, size = 13.5f, padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
        }
        Hairline()
    }
}

/** Four-tab mode "More" drawer. */
@Composable
fun MoreDrawer(open: Boolean, openTaskCount: Int, onClose: () -> Unit, onOpen: (ScreenId) -> Unit) {
    val c = Buh.colors
    BottomSheetFrame(open, onDismiss = onClose) {
        Text("More workspace views", style = bodyStyle(15f, c.text900, FontWeight.SemiBold))
        Column(Modifier.fillMaxWidth().buhCard()) {
            Row(Modifier.fillMaxWidth().plainClickable { onOpen(ScreenId.Tasks) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.SquareCheckBig, null, Modifier.size(18.dp), tint = c.text600)
                Spacer(Modifier.width(10.dp))
                Text("All Tasks & Lists", style = bodyStyle(14.5f, c.text900, FontWeight.Medium), modifier = Modifier.weight(1f))
                Text("$openTaskCount", style = bodyStyle(12.5f, c.text400, tabular = true))
            }
            Hairline()
            Row(Modifier.fillMaxWidth().plainClickable { onOpen(ScreenId.Settings) }.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lucide.Settings, null, Modifier.size(18.dp), tint = c.text600)
                Spacer(Modifier.width(10.dp))
                Text("Settings & Export", style = bodyStyle(14.5f, c.text900, FontWeight.Medium))
            }
        }
    }
}

private sealed interface SearchHit {
    val key: String
    data class TaskHit(val task: TaskItem, val snippet: String?) : SearchHit { override val key get() = "t:" + task.id }
    data class NoteHit(val note: NoteItem, val snippet: String?) : SearchHit { override val key get() = "n:" + note.id }
}

private fun search(state: UiState, raw: String): List<SearchHit> {
    val q = raw.trim()
    if (q.isEmpty()) return emptyList()
    fun has(s: String) = s.contains(q, ignoreCase = true)
    val tasks = state.visibleTasks.mapNotNull { t ->
        val sub = t.subtasks.firstOrNull { has(it.title) }
        when {
            has(t.title) -> SearchHit.TaskHit(t, t.notes.takeIf { it.isNotBlank() })
            has(t.notes) -> SearchHit.TaskHit(t, t.notes)
            sub != null -> SearchHit.TaskHit(t, "Subtask: ${sub.title}")
            else -> null
        }
    }
    val notes = state.notes.mapNotNull { n ->
        val block = n.blocks.firstOrNull { has(it.text) }
        when {
            has(n.title) -> SearchHit.NoteHit(n, n.blocks.firstOrNull { it.text.isNotBlank() }?.text)
            block != null -> SearchHit.NoteHit(n, block.text)
            else -> null
        }
    }
    return tasks + notes
}

/** GlobalSearchModal.tsx — top card over a 40% scrim; tasks listed before notes. */
@Composable
fun SearchOverlay(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    var query by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val hits = search(state, query)
    fun open(hit: SearchHit) {
        when (hit) {
            is SearchHit.TaskHit -> vm.openTaskFromSearch(hit.task.id)
            is SearchHit.NoteHit -> vm.openNoteFromSearch(hit.note.id)
        }
        query = ""
    }
    Box(Modifier.fillMaxSize()) {
        Scrim(state.searchOpen, alpha = 0.40f) { vm.setSearchOpen(false) }
        AnimatedVisibility(state.searchOpen, modifier = Modifier.align(Alignment.TopCenter), enter = fadeIn(tween(150)), exit = fadeOut(tween(120))) {
            LaunchedEffect(Unit) { focus.requestFocus() }
            Column(
                Modifier.padding(12.dp).widthIn(max = 640.dp).fillMaxWidth().fillMaxHeight(0.88f).buhCard(),
            ) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Lucide.Search, null, Modifier.size(18.dp), tint = c.text400)
                    Spacer(Modifier.width(10.dp))
                    Box(Modifier.weight(1f)) {
                        if (query.isEmpty()) Text("Search tasks and notes...", style = bodyStyle(15f, c.text400))
                        BasicTextField(
                            query, { query = it }, singleLine = true, cursorBrush = SolidColor(c.accentText), textStyle = bodyStyle(15f, c.text900),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { hits.firstOrNull()?.let { open(it) } }),
                            modifier = Modifier.fillMaxWidth().focusRequester(focus),
                        )
                    }
                }
                Hairline()
                LazyColumn(Modifier.fillMaxWidth()) {
                    items(hits, key = { it.key }) { hit -> SearchRow(hit) { open(hit) } }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(hit: SearchHit, onClick: () -> Unit) {
    val c = Buh.colors
    Row(Modifier.fillMaxWidth().plainClickable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        val icon = if (hit is SearchHit.TaskHit) Lucide.SquareCheckBig else Lucide.FileText
        Icon(icon, null, Modifier.padding(top = 2.dp).size(16.dp), tint = c.text400)
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            when (hit) {
                is SearchHit.TaskHit -> {
                    EllipsisText(hit.task.title, bodyStyle(14.5f, c.text900, FontWeight.Medium, Leading.SNUG))
                    hit.snippet?.let { EllipsisText(it, bodyStyle(12.5f, c.text500, leading = Leading.TIGHT)) }
                    val date = if (hit.task.dateKey.isNotEmpty() && !hit.task.isInbox) DateLabels.formatRelativeTaskDate(hit.task.dateKey).label else "No date"
                    EllipsisText("Task · $date · ${hit.task.category}", bodyStyle(12f, c.text400, leading = Leading.TIGHT))
                }
                is SearchHit.NoteHit -> {
                    EllipsisText(hit.note.title, bodyStyle(14.5f, c.text900, FontWeight.Medium, Leading.SNUG))
                    hit.snippet?.let {
                        val style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT)
                        if (hit.note.markdownEnabled == true) studio.ai.buh.ui.notes.MarkdownPreviewText(it, style, c) else EllipsisText(it, style)
                    }
                    EllipsisText("Note ·${hit.note.folder} · ${hit.note.updatedAt}", bodyStyle(12f, c.text400, leading = Leading.TIGHT))
                }
            }
        }
    }
}

/** Toast: stone-900/95, 12dp radius; 70dp above the bottom on Cover, 16dp on Inner. */
@Composable
fun ToastHost(message: String?, bottomOffset: Dp, onUndo: (() -> Unit)? = null) {
    val c = Buh.colors
    var last by remember { mutableStateOf(message) }
    if (message != null) last = message
    Box(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, bottom = bottomOffset), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(message != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
            Row(
                Modifier.clip(RoundedCornerShape(12.dp)).background(c.toastBg).padding(start = 14.dp, end = if (onUndo != null) 6.dp else 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    last ?: "", style = bodyStyle(13.5f, Color.White, FontWeight.Medium), maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false).padding(vertical = 10.dp),
                )
                if (onUndo != null) {
                    Text(
                        "Undo", style = bodyStyle(13.5f, c.accent, FontWeight.SemiBold),
                        modifier = Modifier.clip(RoundedCornerShape(8.dp)).plainClickable(onClick = onUndo).padding(horizontal = 10.dp, vertical = 10.dp),
                    )
                }
            }
        }
    }
}
