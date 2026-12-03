package studio.ai.buh.ui.lookup

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import coil.compose.AsyncImage
import kotlinx.coroutines.launch
import studio.ai.buh.logic.Lookup
import studio.ai.buh.model.LookupEntry
import studio.ai.buh.model.LookupMedia
import studio.ai.buh.model.LookupMediaType
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

/**
 * Lookup (QuickCheckScreen.tsx): live web answers with sources from the buh. server, an offline
 * search of saved tasks/notes/schedule, "Agenda on/off", save as task / note, and a sources pane
 * beside the chat when unfolded.
 */
@Composable
fun LookupScreen(state: UiState, inner: Boolean, vm: BuhViewModel) {
    val entries = state.lookupEntries
    val active = entries.firstOrNull { it.id == state.lookupSelectedId } ?: entries.lastOrNull()
    val suggestions = remember(state.visibleTasks, state.events, state.notes, state.settings.timeFormat, state.todayKey) {
        Lookup.suggestions(state.visibleTasks, state.events, state.notes, state.settings.timeFormat ?: studio.ai.buh.model.TimeFormat.H24, state.todayKey)
    }
    var lightbox by remember { mutableStateOf<LookupMedia?>(null) }
    val failed = remember { mutableStateMapOf<String, Boolean>() }

    if (inner) {
        val gap = if (state.settings.hingeAwareSplit) 20.dp else 12.dp
        studio.ai.buh.ui.shell.HingeSplitRow(
            state.settings.hingeAwareSplit, gap, Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp),
            left = {
                Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Header(state, vm)
                    Feed(state, vm, suggestions, compact = false, active = active, failed = failed, onImage = { lightbox = it }, modifier = Modifier.weight(1f))
                    Composer(state, vm)
                }
            },
        ) {
            SourcesPane(state, vm, active, suggestions, failed, onImage = { lightbox = it }, modifier = Modifier.fillMaxSize())
        }
    } else {
        Column(Modifier.fillMaxSize().padding(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Header(state, vm)
            Feed(state, vm, suggestions, compact = true, active = active, failed = failed, onImage = { lightbox = it }, modifier = Modifier.weight(1f))
            Composer(state, vm)
        }
    }
    lightbox?.let { img -> Lightbox(img) { lightbox = null } }
}

// ---- header + composer -------------------------------------------------------------------------

@Composable
private fun Header(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Icon(studio.ai.buh.ui.icons.BuhMark, "Lookup", Modifier.size((17 * studio.ai.buh.ui.icons.BUH_MARK_ASPECT).dp, 17.dp), tint = c.text900)
        Spacer(Modifier.weight(1f))
        val on = state.lookupIncludeAgenda
        Box(
            Modifier.clip(Buh.shapes.button)
                .background(if (on) c.accentSoft else c.subtle)
                .border(1.dp, if (on) c.accentBorder else Color.Transparent, Buh.shapes.button)
                .plainClickable { vm.setLookupIncludeAgenda(!on) }
                .padding(horizontal = 10.dp, vertical = 6.dp),
        ) {
            Text(if (on) "Agenda on" else "Agenda off", style = bodyStyle(13f, if (on) c.accentText else c.text600, FontWeight.Medium, Leading.TIGHT))
        }
        if (state.lookupEntries.isNotEmpty()) {
            Spacer(Modifier.width(8.dp))
            Box(
                Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable { vm.clearLookupEntries() }.padding(8.dp),
            ) { Icon(Lucide.Trash2, "Clear Lookup history", Modifier.size(16.dp), tint = c.text400) }
        }
    }
}

@Composable
private fun Composer(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val focus = LocalFocusManager.current
    var text by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(state.lookupRetryPrompt) {
        state.lookupRetryPrompt?.let { text = it; vm.consumeLookupRetryPrompt() }
    }
    val loading = state.lookupLoading
    fun submit() {
        if (text.isBlank() || loading) return
        vm.runLookup(text)
        text = ""
        focus.clearFocus()
    }
    Column {
        Hairline()
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.weight(1f).clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 12.dp, vertical = 11.dp)
                    .graphicsLayer { alpha = if (loading) 0.6f else 1f },
            ) {
                if (text.isEmpty()) {
                    Text(
                        if (state.online) "Ask anything on the live web..." else "Search saved tasks, notes & schedule offline...",
                        style = bodyStyle(14.5f, c.text400, leading = Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = text,
                    onValueChange = { text = it },
                    enabled = !loading,
                    singleLine = true,
                    textStyle = bodyStyle(14.5f, c.text900, leading = Leading.TIGHT),
                    cursorBrush = SolidColor(c.accentText),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                    keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.width(8.dp))
            val enabled = !loading && text.isNotBlank()
            Box(
                Modifier.clip(Buh.shapes.button).background(c.accent).graphicsLayer { alpha = if (enabled || loading) 1f else 0.45f }
                    .plainClickable(enabled = enabled) { submit() }.padding(horizontal = 14.dp, vertical = 11.dp),
                contentAlignment = Alignment.Center,
            ) {
                if (loading) Spinner(c.accentFg) else Icon(Lucide.Send, "Run lookup", Modifier.size(16.dp), tint = c.accentFg)
            }
        }
    }
}

@Composable
private fun Spinner(tint: Color, size: Int = 16) {
    val t = rememberInfiniteTransition(label = "spin")
    val angle by t.animateFloat(0f, 360f, infiniteRepeatable(tween(900, easing = LinearEasing), RepeatMode.Restart), label = "angle")
    Icon(Lucide.Loader2, null, Modifier.size(size.dp).rotate(angle), tint = tint)
}

// ---- feed ----------------------------------------------------------------------------------------

private fun LazyListState.atBottom(): Boolean {
    val info = layoutInfo
    val last = info.visibleItemsInfo.lastOrNull() ?: return true
    return last.index >= info.totalItemsCount - 1 && last.offset + last.size <= info.viewportEndOffset + 100
}

@Composable
private fun Feed(
    state: UiState,
    vm: BuhViewModel,
    suggestions: List<Lookup.Suggestion>,
    compact: Boolean,
    active: LookupEntry?,
    failed: MutableMap<String, Boolean>,
    onImage: (LookupMedia) -> Unit,
    modifier: Modifier,
) {
    val c = Buh.colors
    val entries = state.lookupEntries
    val list = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // Number of rows above the entries (feedback / offline / error banners).
    val lead = listOfNotNull(state.lookupFeedback, if (!state.online) "offline" else null, state.lookupError).size
    val totalRows = lead + (if (entries.isEmpty() && !state.lookupLoading) 1 else entries.size + (if (state.lookupLoading) 1 else 0))

    // Open at the bottom (the latest answer), like the web.
    LaunchedEffect(Unit) { if (totalRows > 0) list.scrollToItem(totalRows - 1) }
    // Keep the "Checking…" card in view when a lookup starts at the bottom.
    LaunchedEffect(state.lookupLoading) {
        if (state.lookupLoading) list.animateScrollToItem((totalRows - 1).coerceAtLeast(0))
    }
    // A new answer arrives: snap to the top of it (web: pendingSnapEntryIdRef).
    var lastCount by remember { mutableStateOf(entries.size) }
    LaunchedEffect(entries.size) {
        if (entries.size > lastCount && entries.isNotEmpty()) list.animateScrollToItem(lead + entries.lastIndex)
        lastCount = entries.size
    }
    val showJump by remember { derivedStateOf { entries.isNotEmpty() && !list.atBottom() } }

    Box(modifier.fillMaxWidth()) {
        LazyColumn(state = list, modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            state.lookupFeedback?.let { msg ->
                item(key = "feedback") {
                    Notice(Lucide.Check, msg, c.accentSoft, c.accentText)
                }
            }
            if (!state.online) {
                item(key = "offline") {
                    Notice(
                        Lucide.WifiOff,
                        "Offline — live web search resumes when connected. You can search saved tasks, notes, and schedule below or review past lookups.",
                        c.subtle, c.text600, iconTint = Color(0xFFF59E0B),
                    )
                }
            }
            state.lookupError?.let { err ->
                item(key = "error") {
                    Notice(Lucide.CircleAlert, err, c.danger.copy(alpha = 0.10f), c.danger, border = c.danger.copy(alpha = 0.3f))
                }
            }
            if (entries.isEmpty() && !state.lookupLoading) {
                item(key = "starters") { Starters(suggestions, state.lookupLoading) { vm.runLookup(it) } }
            } else {
                items(entries, key = { it.id }) { entry ->
                    EntryCard(state, vm, entry, compact, highlighted = !compact && active?.id == entry.id, failed = failed, onImage = onImage)
                }
                if (state.lookupLoading) {
                    item(key = "loading") {
                        Row(Modifier.fillMaxWidth().buhCard().padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Spinner(c.accentText)
                            Spacer(Modifier.width(10.dp))
                            Text("Checking live web results...", style = bodyStyle(14f, c.text500))
                        }
                    }
                }
            }
        }
        AnimatedVisibility(showJump, Modifier.align(Alignment.BottomEnd).padding(10.dp), enter = fadeIn(), exit = fadeOut()) {
            Box(
                Modifier.size(32.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(c.card).border(1.dp, c.divider, CircleShape)
                    .plainClickable { scope.launch { list.animateScrollToItem((totalRows - 1).coerceAtLeast(0), Int.MAX_VALUE / 2) } },
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.ArrowDown, "Scroll to bottom", Modifier.size(16.dp), tint = c.text700) }
        }
    }
}

@Composable
private fun Notice(icon: ImageVector, text: String, bg: Color, fg: Color, iconTint: Color = fg, border: Color? = null) {
    var m = Modifier.fillMaxWidth().clip(Buh.shapes.button).background(bg)
    if (border != null) m = m.border(1.dp, border, Buh.shapes.button)
    Row(m.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.Top) {
        Icon(icon, null, Modifier.padding(top = 1.dp).size(16.dp), tint = iconTint)
        Spacer(Modifier.width(10.dp))
        Text(text, style = bodyStyle(13f, fg, FontWeight.Medium, Leading.SNUG))
    }
}

@Composable
private fun Starters(suggestions: List<Lookup.Suggestion>, loading: Boolean, onRun: (String) -> Unit) {
    val c = Buh.colors
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text("Instant live checks", style = bodyStyle(12.5f, c.text500, FontWeight.Medium))
        for (s in suggestions) {
            Row(
                Modifier.fillMaxWidth().buhCard().plainClickable(enabled = !loading) { onRun(s.prompt) }.padding(horizontal = 12.dp, vertical = 11.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    s.prompt, style = bodyStyle(14f, c.text700, FontWeight.Medium, Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                Text(s.badge, style = bodyStyle(11.5f, c.text400, tabular = true, family = studio.ai.buh.ui.theme.BuhFonts.mono))
            }
        }
    }
}

// ---- entry card ------------------------------------------------------------------------------------

@Composable
private fun EntryCard(
    state: UiState,
    vm: BuhViewModel,
    entry: LookupEntry,
    compact: Boolean,
    highlighted: Boolean,
    failed: MutableMap<String, Boolean>,
    onImage: (LookupMedia) -> Unit,
) {
    val c = Buh.colors
    val uri = LocalUriHandler.current
    var m = Modifier.fillMaxWidth().buhCard()
    if (highlighted) m = m.border(1.dp, c.accentBorder, Buh.shapes.card)
    Column(
        m.plainClickable { vm.selectLookupEntry(entry.id) }.padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Text(entry.prompt, style = bodyStyle(15f, c.text900, FontWeight.SemiBold, Leading.SNUG), modifier = Modifier.weight(1f))
            Spacer(Modifier.width(8.dp))
            Text(entry.timestamp, style = bodyStyle(12f, c.text400, tabular = true, family = studio.ai.buh.ui.theme.BuhFonts.mono))
        }
        SelectionContainer { LookupMarkdownView(entry.answer) }

        if (compact) {
            MediaSection(entry, pane = false, failed = failed, onImage = onImage)
            if (entry.sources.isNotEmpty()) {
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Hairline()
                    Text("Web sources (${entry.sources.size})", style = bodyStyle(12f, c.text400, FontWeight.Medium))
                    for (src in entry.sources.take(3)) {
                        Row(
                            Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle)
                                .plainClickable { runCatching { uri.openUri(src.uri) } }.padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${src.title} · ${Lookup.formatDomain(src.uri)}", style = bodyStyle(12.5f, c.text700, leading = Leading.TIGHT),
                                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                            )
                            Spacer(Modifier.width(8.dp))
                            Icon(Lucide.ExternalLink, null, Modifier.size(14.dp), tint = c.text400)
                        }
                    }
                }
            }
        }

        Hairline()
        val linkedTask = entry.savedTaskId?.let { id -> state.tasks.firstOrNull { it.id == id } }
            ?: if (entry.savedTask == true) state.tasks.firstOrNull { it.title == entry.prompt && it.notes == entry.answer } else null
        val linkedNote = entry.savedNoteId?.let { id -> state.notes.firstOrNull { it.id == id } }
            ?: if (entry.savedNote == true) state.notes.firstOrNull { n -> n.title == entry.prompt && n.blocks.any { it.text == entry.answer } } else null
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            SaveButton(
                done = linkedTask != null, label = if (linkedTask != null) "Added task" else "Add task", icon = Lucide.SquareCheck,
            ) { if (linkedTask != null) vm.removeLookupTask(entry.id, linkedTask.id) else vm.saveLookupAsTask(entry.id) }
            SaveButton(
                done = linkedNote != null, label = if (linkedNote != null) "Saved note" else "Save note", icon = Lucide.FileText,
            ) { if (linkedNote != null) vm.removeLookupNote(entry.id, linkedNote.id) else vm.saveLookupAsNote(entry.id) }
            Spacer(Modifier.weight(1f))
            Box(Modifier.clip(Buh.shapes.button).plainClickable { vm.deleteLookupEntry(entry.id) }.padding(6.dp)) {
                Icon(Lucide.Trash2, "Delete lookup chat", Modifier.size(15.dp), tint = c.text400)
            }
        }
    }
}

@Composable
private fun SaveButton(done: Boolean, label: String, icon: ImageVector, onClick: () -> Unit) {
    val c = Buh.colors
    Row(
        Modifier.clip(Buh.shapes.button).background(if (done) c.accent else c.subtle).plainClickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(if (done) Lucide.Check else icon, null, Modifier.size(14.dp), tint = if (done) c.accentFg else c.text700)
        Spacer(Modifier.width(6.dp))
        Text(label, style = bodyStyle(12.5f, if (done) c.accentFg else c.text700, FontWeight.Medium, Leading.TIGHT))
    }
}

// ---- media -----------------------------------------------------------------------------------------

@Composable
private fun MediaSection(entry: LookupEntry, pane: Boolean, failed: MutableMap<String, Boolean>, onImage: (LookupMedia) -> Unit) {
    val c = Buh.colors
    val uri = LocalUriHandler.current
    val images = entry.media.filter { it.type == LookupMediaType.Image && failed["${entry.id}:${it.id}"] != true }
        .take(if (pane) 4 else 3)
    val videos = entry.media.filter { it.type == LookupMediaType.Video }.take(if (pane) 2 else 1)
    if (images.isEmpty() && videos.isEmpty()) return
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (images.isNotEmpty()) {
            val perRow = when (images.size) { 1 -> 1; 2 -> 2; else -> if (pane && images.size == 4) 2 else 3 }
            for (row in images.chunked(perRow)) {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (img in row) {
                        Box(
                            Modifier.weight(1f).aspectRatio(if (images.size == 1) 16f / 9f else 4f / 3f).clip(Buh.shapes.button)
                                .background(c.subtle).plainClickable { onImage(img) },
                        ) {
                            AsyncImage(
                                model = img.thumbnailUrl ?: img.url,
                                contentDescription = img.title,
                                contentScale = ContentScale.Crop,
                                onError = { failed["${entry.id}:${img.id}"] = true },
                                modifier = Modifier.fillMaxSize(),
                            )
                            Box(
                                Modifier.align(Alignment.BottomStart).fillMaxWidth()
                                    .background(Brush.verticalGradient(listOf(Color.Transparent, Color.Black.copy(alpha = 0.75f))))
                                    .padding(horizontal = 8.dp, vertical = 5.dp),
                            ) {
                                Text(img.title, style = bodyStyle(11.5f, Color.White, FontWeight.Medium, Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                    repeat(perRow - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
        }
        for (vid in videos) {
            val thumbKey = "thumb:${entry.id}:${vid.id}"
            val open = { runCatching { uri.openUri(vid.sourceUrl ?: vid.url) }; Unit }
            Column(Modifier.fillMaxWidth().clip(Buh.shapes.button).border(1.dp, c.divider, Buh.shapes.button)) {
                Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(Color(0xFF0C0A09)).plainClickable(onClick = open)) {
                    if (vid.thumbnailUrl != null && failed[thumbKey] != true) {
                        AsyncImage(
                            model = vid.thumbnailUrl, contentDescription = vid.title, contentScale = ContentScale.Crop,
                            onError = { failed[thumbKey] = true }, modifier = Modifier.fillMaxSize().graphicsLayer { alpha = 0.9f },
                        )
                    } else {
                        Icon(Lucide.Film, null, Modifier.align(Alignment.Center).size(32.dp), tint = Color(0xFF78716C))
                    }
                    Box(
                        Modifier.align(Alignment.Center).size(48.dp).shadow(6.dp, CircleShape).clip(CircleShape).background(c.accent),
                        contentAlignment = Alignment.Center,
                    ) { Icon(Lucide.Play, "Play video: ${vid.title}", Modifier.padding(start = 2.dp).size(20.dp), tint = c.accentFg) }
                }
                Row(Modifier.fillMaxWidth().background(c.subtle).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(vid.title, style = bodyStyle(12f, c.text700, FontWeight.Medium, Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Spacer(Modifier.width(8.dp))
                    Text(vid.sourceName ?: "Video", style = bodyStyle(11.5f, c.text400, leading = Leading.TIGHT))
                }
            }
        }
    }
}

@Composable
private fun Lightbox(img: LookupMedia, onClose: () -> Unit) {
    val c = Buh.colors
    val uri = LocalUriHandler.current
    Dialog(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().clip(Buh.shapes.card).background(c.card)) {
            Box(Modifier.fillMaxWidth().heightIn(max = 480.dp).background(Color(0xFF0C0A09)), contentAlignment = Alignment.Center) {
                AsyncImage(model = img.url, contentDescription = img.title, contentScale = ContentScale.Fit, modifier = Modifier.fillMaxWidth())
                Box(
                    Modifier.align(Alignment.TopEnd).padding(10.dp).size(32.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.6f))
                        .plainClickable(onClick = onClose),
                    contentAlignment = Alignment.Center,
                ) { Icon(Lucide.X, "Close image preview", Modifier.size(16.dp), tint = Color.White) }
            }
            Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(img.title, style = bodyStyle(14.5f, c.text900, FontWeight.SemiBold, Leading.SNUG), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        img.sourceName ?: Lookup.formatDomain(img.sourceUrl ?: img.url), style = bodyStyle(12f, c.text400, leading = Leading.TIGHT),
                        maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                Row(
                    Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable { runCatching { uri.openUri(img.sourceUrl ?: img.url) } }
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("Open", style = bodyStyle(12.5f, c.accentText, FontWeight.Medium, Leading.TIGHT))
                    Spacer(Modifier.width(6.dp))
                    Icon(Lucide.ExternalLink, null, Modifier.size(14.dp), tint = c.accentText)
                }
            }
        }
    }
}

// ---- sources pane (unfolded) -----------------------------------------------------------------------

@Composable
private fun SourcesPane(
    state: UiState,
    vm: BuhViewModel,
    active: LookupEntry?,
    suggestions: List<Lookup.Suggestion>,
    failed: MutableMap<String, Boolean>,
    onImage: (LookupMedia) -> Unit,
    modifier: Modifier,
) {
    val c = Buh.colors
    val uri = LocalUriHandler.current
    Column(modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (active != null) {
            val imgCount = active.media.count { it.type == LookupMediaType.Image && failed["${active.id}:${it.id}"] != true }
            val vidCount = active.media.count { it.type == LookupMediaType.Video }
            if (imgCount > 0 || vidCount > 0) {
                Column(Modifier.fillMaxWidth().buhCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lucide.ImageIcon, null, Modifier.size(16.dp), tint = c.text400)
                        Spacer(Modifier.width(6.dp))
                        Text("Images & videos", style = bodyStyle(13.5f, c.text900, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                        val label = listOfNotNull(if (imgCount > 0) "$imgCount img" else null, if (vidCount > 0) "$vidCount vid" else null).joinToString(" · ")
                        Text(label, style = bodyStyle(12f, c.text400, tabular = true, family = studio.ai.buh.ui.theme.BuhFonts.mono))
                    }
                    MediaSection(active, pane = true, failed = failed, onImage = onImage)
                }
            }
        }
        Column(Modifier.fillMaxWidth().buhCard().padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Live web sources", style = bodyStyle(13.5f, c.text900, FontWeight.SemiBold), modifier = Modifier.weight(1f))
                Text(
                    if (active != null) "${active.sources.size} cited" else "Ready",
                    style = bodyStyle(12f, c.text400, tabular = true, family = studio.ai.buh.ui.theme.BuhFonts.mono),
                )
            }
            when {
                active == null -> Text(
                    "Run a lookup on the left to view embedded images, playable videos, and live web citations.",
                    style = bodyStyle(13.5f, c.text500, leading = Leading.RELAXED),
                )
                active.sources.isEmpty() -> Text("Answered directly without external citations.", style = bodyStyle(13.5f, c.text500))
                else -> for (src in active.sources) {
                    Row(
                        Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle)
                            .plainClickable { runCatching { uri.openUri(src.uri) } }.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(src.title, style = bodyStyle(13.5f, c.text900, FontWeight.Medium, Leading.SNUG), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(Lookup.formatDomain(src.uri), style = bodyStyle(12f, c.text400, leading = Leading.TIGHT), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Spacer(Modifier.width(8.dp))
                        Icon(Lucide.ExternalLink, null, Modifier.size(16.dp), tint = c.accentText)
                    }
                }
            }
            if (active != null && active.webSearchQueries.isNotEmpty()) {
                Hairline()
                Text("Search queries used", style = bodyStyle(12f, c.text400, FontWeight.Medium))
                Text(active.webSearchQueries.joinToString(" · "), style = bodyStyle(13f, c.text600, leading = Leading.SNUG))
            }
        }
        if (state.lookupEntries.isNotEmpty()) Starters(suggestions, state.lookupLoading) { vm.runLookup(it) }
    }
}
