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
    Box(Modifier.fillMaxSize()) {
        Scrim(visible, onClick = onDismiss)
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

/** Quick capture sheet (FAB). NLP highlighting arrives with the quickAddParser port. */
@Composable
fun QuickAddSheet(state: UiState, inner: Boolean, vm: BuhViewModel) {
    val c = Buh.colors
    var text by rememberSaveable { mutableStateOf("") }
    var list by rememberSaveable { mutableStateOf<String?>(null) }
    var repeat by rememberSaveable { mutableStateOf<Recurrence.Preset?>(null) }
    val focus = remember { FocusRequester() }
    val submit = {
        if (vm.addQuickTask(text, list, repeat)) {
            text = ""; list = null; repeat = null
        }
    }
    BottomSheetFrame(state.quickAddOpen, onDismiss = { vm.setQuickAddOpen(false) }) {
        LaunchedEffect(Unit) { focus.requestFocus() }
        Text("Quick capture", style = bodyStyle(15f, c.text900, FontWeight.SemiBold, Leading.TIGHT))
        Box(Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 12.dp, vertical = 10.dp)) {
            if (text.isEmpty()) Text("What needs doing?", style = bodyStyle(15f, c.text400))
            BasicTextField(
                text, { text = it }, singleLine = true, cursorBrush = SolidColor(c.accentText),
                textStyle = bodyStyle(15f, c.text900),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                keyboardActions = KeyboardActions(onDone = { submit() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
        }
        Text("List", style = bodyStyle(12.5f, c.text500, FontWeight.Medium))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (l in (state.taskLists + INBOX).distinct()) {
                Chip(l, if (list == l) ChipTone.AccentSoftBordered else ChipTone.Subtle, { list = if (list == l) null else l },
                    size = 13f, padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
            }
        }
        Text("Repeat", style = bodyStyle(12.5f, c.text500, FontWeight.Medium))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in Recurrence.PRESETS) {
                val active = (repeat ?: Recurrence.Preset.None) == p
                Chip(p.label, if (active) ChipTone.Accent else ChipTone.Subtle, { repeat = p },
                    size = 13f, padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
            }
        }
        Box(
            Modifier.fillMaxWidth().clip(Buh.shapes.button).background(if (text.isBlank()) c.accent.copy(alpha = 0.45f) else c.accent)
                .plainClickable(enabled = text.isNotBlank()) { submit() }.padding(vertical = 10.dp),
            contentAlignment = Alignment.Center,
        ) { Text("Save task", style = bodyStyle(14f, c.accentFg, FontWeight.Medium)) }
    }
}

/** Persistent quick-capture bar under the header (decisions.quickCapture = bar | both). */
@Composable
fun QuickCaptureBar(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    var text by rememberSaveable { mutableStateOf("") }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(Modifier.weight(1f).clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 12.dp, vertical = 8.dp)) {
                if (text.isEmpty()) Text("Quick add...", style = bodyStyle(14f, c.text400), maxLines = 1)
                BasicTextField(
                    text, { text = it }, singleLine = true, cursorBrush = SolidColor(c.accentText), textStyle = bodyStyle(14f, c.text900),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { if (vm.addQuickTask(text, null, null)) text = "" }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Chip("Add", ChipTone.Accent, { if (vm.addQuickTask(text, null, null)) text = "" }, size = 13.5f,
                padding = PaddingValues(horizontal = 14.dp, vertical = 8.dp))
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
    data class TaskHit(val task: TaskItem, val snippet: String?) : SearchHit
    data class NoteHit(val note: NoteItem, val snippet: String?) : SearchHit
}

private fun search(state: UiState, raw: String): List<SearchHit> {
    val q = raw.trim()
    if (q.isEmpty()) return emptyList()
    fun has(s: String) = s.contains(q, ignoreCase = true)
    val tasks = state.tasks.mapNotNull { t ->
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
                    items(hits) { hit -> SearchRow(hit, state) { open(hit) } }
                }
            }
        }
    }
}

@Composable
private fun SearchRow(hit: SearchHit, state: UiState, onClick: () -> Unit) {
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
                    hit.snippet?.let { EllipsisText(it, bodyStyle(12.5f, c.text500, leading = Leading.TIGHT)) }
                    EllipsisText("Note · ${hit.note.folder} · ${hit.note.updatedAt}", bodyStyle(12f, c.text400, leading = Leading.TIGHT))
                }
            }
        }
    }
}

/** Toast: stone-900/95, 12dp radius; 70dp above the bottom on Cover, 16dp on Inner. */
@Composable
fun ToastHost(message: String?, bottomOffset: Dp) {
    val c = Buh.colors
    var last by remember { mutableStateOf(message) }
    if (message != null) last = message
    Box(Modifier.fillMaxSize().padding(bottom = bottomOffset), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(message != null, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
            Box(Modifier.clip(RoundedCornerShape(12.dp)).background(c.toastBg).padding(horizontal = 14.dp, vertical = 10.dp)) {
                Text(last ?: "", style = bodyStyle(13.5f, Color.White, FontWeight.Medium))
            }
        }
    }
}
