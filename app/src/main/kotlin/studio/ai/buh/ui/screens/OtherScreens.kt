@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.screens

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import studio.ai.buh.notify.Notifications
import studio.ai.buh.notify.ReminderScheduler
import androidx.compose.foundation.border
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import studio.ai.buh.logic.AccentColors
import studio.ai.buh.model.NoteBlockType
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.EllipsisText
import studio.ai.buh.ui.components.DragHandle
import studio.ai.buh.ui.components.DragOverlay
import studio.ai.buh.ui.components.DragReorderState
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.dragContainer
import studio.ai.buh.ui.components.dragItem
import studio.ai.buh.ui.components.draggedPlaceholder
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.headingStyle

@Composable
private fun SettingRow(title: String, subtitle: String, trailing: @Composable () -> Unit) {
    val c = Buh.colors
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
            Text(subtitle, style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT))
        }
        trailing()
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(
        text.uppercase(),
        style = bodyStyle(12f, Buh.colors.text400, FontWeight.SemiBold).copy(letterSpacing = 0.08.em),
        modifier = Modifier.padding(start = 4.dp, top = 4.dp),
    )
}

@Composable
private fun Toggle(on: Boolean, onChange: (Boolean) -> Unit) {
    val c = Buh.colors
    Box(
        Modifier.size(width = 44.dp, height = 24.dp).clip(CircleShape).background(if (on) c.accent else c.text300)
            .plainClickable { onChange(!on) }.padding(2.dp),
        contentAlignment = if (on) Alignment.CenterEnd else Alignment.CenterStart,
    ) {
        Box(Modifier.size(20.dp).clip(CircleShape).background(Color.White))
    }
}

/** Settings (SettingsScreen.tsx) — Appearance & Display works in milestone 1. */
@Composable
fun SettingsScreen(state: UiState, inner: Boolean, vm: BuhViewModel) {
    val c = Buh.colors
    // Condensed: one card per section, one-line subtitles, accent swatches under their own title.
    val appearance: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            OrganizationSection(state, vm)
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionLabel("Capture & Display")
                Column(Modifier.fillMaxWidth().buhCard()) {
                    SettingRow("Natural language parse", "Pick out times and lists as you type") {
                        Toggle(state.settings.nlpQuickParse) { vm.setNlpQuickParse(it) }
                    }
                    Hairline()
                    CompletedHistoryRow(state, vm)
                    Hairline()
                    SettingRow("Theme mode", if (state.isDark) "Dark evening comfort" else "Light daylight clarity") {
                        Chip(if (state.isDark) "Dark" else "Light", ChipTone.Subtle, { vm.setDark(!state.isDark) }, size = 13f,
                            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                    }
                    Hairline()
                    val fmt = state.settings.timeFormat ?: TimeFormat.H24
                    SettingRow("Time format", if (fmt == TimeFormat.H24) "24-hour clock (14:30)" else "12-hour clock (2:30 PM)") {
                        Row(Modifier.clip(Buh.shapes.button).background(c.subtle).padding(2.dp)) {
                            Chip("24h", if (fmt == TimeFormat.H24) ChipTone.Accent else ChipTone.Subtle, { vm.setTimeFormat(TimeFormat.H24) }, size = 13f)
                            Chip("12h", if (fmt == TimeFormat.H12) ChipTone.Accent else ChipTone.Subtle, { vm.setTimeFormat(TimeFormat.H12) }, size = 13f)
                        }
                    }
                    Hairline()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("Accent colour", style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                            for (p in AccentColors.PRESETS) {
                                val rgb = AccentColors.hexToRgb(p.hex)
                                val selected = AccentColors.normalizeHex(state.decisions.accentColor) == p.hex
                                var m = Modifier.size(32.dp).clip(CircleShape).background(Color(rgb.r, rgb.g, rgb.b))
                                if (selected) m = m.border(2.dp, c.text900, CircleShape)
                                Box(m.plainClickable { vm.setAccent(p.hex) })
                            }
                        }
                        AccentCustomRow(state, vm)
                    }
                    Hairline()
                    SettingRow("Hinge-aware split", "Wider gutter between panes") {
                        Toggle(state.settings.hingeAwareSplit) { vm.setHingeAwareSplit(it) }
                    }
                }
            }
        }
    }
    val notifications: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
            NotificationsSection(state, vm)
            SyncSection(state, vm)
            GoogleSection(state, vm)
        }
    }

    Column(Modifier.fillMaxSize().padding(start = if (inner) 16.dp else 14.dp, end = if (inner) 16.dp else 14.dp, top = 10.dp)) {
        Text("Settings", style = headingStyle(Buh.shapes.headingSize, c.text900), modifier = Modifier.padding(bottom = 10.dp))
        if (inner) {
            // Web two-column split: left = capture + appearance, right = notifications + sync.
            studio.ai.buh.ui.shell.HingeSplitRow(
                state.settings.hingeAwareSplit, if (state.settings.hingeAwareSplit) 20.dp else 14.dp, Modifier.weight(1f).fillMaxWidth(),
                left = { Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { appearance() } },
            ) {
                Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    notifications()
                }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                appearance()
                notifications()
            }
        }
    }
}

/** SettingsScreen.tsx accent picker: a custom hex field plus the last 5 colours used (recentColors). */
@Composable
private fun AccentCustomRow(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val current = AccentColors.normalizeHex(state.decisions.accentColor)
    var hex by rememberSaveable(current) { mutableStateOf(current) }
    val valid = AccentColors.isValidHex(hex)
    val applyHex: () -> Unit = { if (valid) vm.setAccent(hex) }
    val presets = AccentColors.PRESETS.map { AccentColors.normalizeHex(it.hex) }.toSet()
    val recents = state.recentColors.map { AccentColors.normalizeHex(it) }.filter { it !in presets }.distinct().take(5)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            val preview = if (valid) AccentColors.hexToRgb(hex) else AccentColors.hexToRgb(current)
            Box(Modifier.size(24.dp).clip(CircleShape).background(Color(preview.r, preview.g, preview.b)).border(1.dp, c.cardBorder, CircleShape))
            Spacer(Modifier.width(8.dp))
            NameField(hex, { hex = it.take(7) }, "#RRGGBB", Modifier.width(104.dp), applyHex)
            Spacer(Modifier.width(6.dp))
            Chip("Apply", if (valid && AccentColors.normalizeHex(hex) != current) ChipTone.AccentSoft else ChipTone.Subtle, applyHex, size = 12.5f,
                padding = PaddingValues(horizontal = 10.dp, vertical = 5.dp))
        }
        if (recents.isNotEmpty()) {
            Row(Modifier.padding(top = 7.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (r in recents) {
                    val rgb = AccentColors.hexToRgb(r)
                    var m = Modifier.size(22.dp).clip(CircleShape).background(Color(rgb.r, rgb.g, rgb.b))
                    if (r == current) m = m.border(2.dp, c.text900, CircleShape)
                    Box(m.plainClickable { vm.setAccent(r) })
                }
            }
        }
    }
}

/**
 * SettingsScreen.tsx → Completed tasks history: presets (1m 3m 6m 1y All) plus year / month steppers in
 * place of the web's two selects. Older completed tasks are hidden from lists, search and Lookup.
 */
@Composable
private fun CompletedHistoryRow(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val years = maxOf(0, state.settings.completedTaskHistoryYears ?: 0)
    val months = maxOf(0, state.settings.completedTaskHistoryMonths ?: 0)
    val since = if (years == 0 && months == 0) "Showing all completed tasks" else {
        val today = runCatching { java.time.LocalDate.parse(state.todayKey) }.getOrElse { java.time.LocalDate.now() }
        val d = studio.ai.buh.logic.CompletedHistory.cutoffDate(years, months, today)
        "Showing completed tasks since %02d/%02d/%04d".format(d.dayOfMonth, d.monthValue, d.year)
    }
    val label = since + (if (state.hiddenCompletedCount > 0) " · ${state.hiddenCompletedCount} older hidden" else "")
    val pad = PaddingValues(horizontal = 10.dp, vertical = 5.dp)
    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column {
            Text("Completed tasks history", style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
            Text(label, style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT, tabular = true))
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((text, y, m) in listOf(Triple("1m", 0, 1), Triple("3m", 0, 3), Triple("6m", 0, 6), Triple("1y", 1, 0), Triple("All", 0, 0))) {
                Chip(text, if (years == y && months == m) ChipTone.Accent else ChipTone.Subtle, { vm.setCompletedHistory(y, m) }, size = 12.5f, padding = pad)
            }
            Spacer(Modifier.width(6.dp))
            Stepper("${years}y", "years", years > 0, years < 10, { vm.setCompletedHistory(years - 1, months) }) { vm.setCompletedHistory(years + 1, months) }
            Stepper("${months}m", "months", months > 0, months < 11, { vm.setCompletedHistory(years, months - 1) }) { vm.setCompletedHistory(years, months + 1) }
        }
    }
}

@Composable
private fun Stepper(value: String, unit: String, canDown: Boolean, canUp: Boolean, onDown: () -> Unit, onUp: () -> Unit) {
    val c = Buh.colors
    Row(Modifier.clip(Buh.shapes.button).background(c.subtle), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(28.dp).plainClickable(enabled = canDown, onClick = onDown), contentAlignment = Alignment.Center) {
            Icon(Lucide.Minus, "Fewer $unit", Modifier.size(13.dp), tint = if (canDown) c.text600 else c.text300)
        }
        Text(value, style = bodyStyle(12.5f, c.text900, FontWeight.Medium, Leading.TIGHT, tabular = true))
        Box(Modifier.size(28.dp).plainClickable(enabled = canUp, onClick = onUp), contentAlignment = Alignment.Center) {
            Icon(Lucide.Plus, "More $unit", Modifier.size(13.dp), tint = if (canUp) c.text600 else c.text300)
        }
    }
}

/** SettingsScreen.tsx → Sync & Backup (buh. Cloud part; Google Calendar/Tasks come later). */
@Composable
private fun SyncSection(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val context = LocalContext.current
    val cloud = state.cloud
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Sync & Backup")
        Column(Modifier.fillMaxWidth().buhCard()) {
            SettingRow("buh. Cloud Sync", "Tasks, notes, blocks & settings") {
                Toggle(state.settings.buhCloudSync != false) { vm.setCloudSyncEnabled(it) }
            }
            Hairline()
            Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when {
                    !cloud.configured -> Text(
                        "Cloud sync isn't set up in this build yet.",
                        style = bodyStyle(12.5f, c.text500, leading = Leading.SNUG),
                    )
                    cloud.signedIn -> Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(cloud.email ?: "Google Account", style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG), maxLines = 1)
                            val line = when {
                                !cloud.emailVerified -> "Email not verified · sync is paused"
                                state.settings.buhCloudSync == false -> "Sync is off"
                                cloud.syncing -> "Syncing…"
                                cloud.lastSyncedAt != null ->
                                    "Synced ${cloud.lastSyncedAt} · ${cloud.tasks} tasks · ${cloud.notes} notes · ${cloud.events} blocks"
                                else -> "Connecting…"
                            }
                            Text(line, style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT, tabular = true))
                        }
                        Spacer(Modifier.width(8.dp))
                        Chip("Sign out", ChipTone.Subtle, { vm.signOut() }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                    }
                    else -> {
                        Row(
                            Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.card).border(1.dp, c.cardBorder, Buh.shapes.button)
                                .plainClickable(enabled = !cloud.signingIn) { vm.signInWithGoogle(context) }
                                .padding(vertical = 10.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                if (cloud.signingIn) "Signing in…" else "Sign in with Google",
                                style = bodyStyle(14f, c.text900, FontWeight.Medium, Leading.TIGHT),
                            )
                        }
                        Text(
                            "One Google sign-in syncs buh. Cloud and your Google Calendar & Tasks in the background.",
                            style = bodyStyle(12.5f, c.text400, leading = Leading.SNUG),
                        )
                    }
                }
                cloud.error?.let { Text(it, style = bodyStyle(12.5f, c.danger, leading = Leading.SNUG)) }
            }
            Hairline()
            TickTickExportRow(state)
        }
    }
}

/** SettingsScreen.tsx → "TickTick CSV export": saved through Android's file picker (web: a download). */
@Composable
private fun TickTickExportRow(state: UiState) {
    val context = LocalContext.current
    val tasks = state.visibleTasks
    var result by remember { mutableStateOf<String?>(null) }
    val save = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("text/csv"),
    ) { uri ->
        if (uri == null) return@rememberLauncherForActivityResult
        result = runCatching {
            context.contentResolver.openOutputStream(uri)?.use { it.write(studio.ai.buh.logic.TickTickCsv.build(tasks).toByteArray(Charsets.UTF_8)) }
                ?: error("couldn't open the file")
            "Saved ${tasks.size} tasks"
        }.getOrElse { "Couldn't save: ${it.message}" }
    }
    SettingRow("TickTick CSV export", result ?: "Backup format (${tasks.size} tasks)") {
        Chip("Export", ChipTone.AccentSoft, { save.launch(studio.ai.buh.logic.TickTickCsv.FILE_NAME) }, size = 13f,
            padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
    }
}

/**
 * Google Calendar & Tasks. Connecting is the explicit opt-in; after that, sync runs by itself
 * (no manual reconnect or "push" needed — those were PWA limitations).
 */
@Composable
private fun GoogleSection(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val g = state.google
    val chipPad = PaddingValues(horizontal = 12.dp, vertical = 6.dp)
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Google Calendar & Tasks")
        Column(Modifier.fillMaxWidth().buhCard()) {
            if (!g.connected && state.cloud.configured && !state.cloud.signedIn) {
                // Combined sign-in: the Sync & Backup button above connects Calendar + Tasks too.
                Text(
                    if (state.cloud.signingIn || g.connecting) "Connecting…"
                    else "Uses the Google sign-in above",
                    style = bodyStyle(12.5f, c.text500, leading = Leading.SNUG),
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                )
            } else if (!g.connected) {
                Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        if (state.cloud.signedIn) "Allow access for ${state.cloud.email ?: "your Google account"} to keep Google Calendar and Google Tasks in sync in the background."
                        else "Connect once and buh. keeps Google Calendar and Google Tasks in sync in the background, even when the app is closed.",
                        style = bodyStyle(12.5f, c.text500, leading = Leading.SNUG),
                    )
                    Row(
                        Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.card).border(1.dp, c.cardBorder, Buh.shapes.button)
                            .plainClickable(enabled = !g.connecting) { vm.connectGoogle() }
                            .padding(vertical = 10.dp),
                        horizontalArrangement = Arrangement.Center,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            when {
                                g.connecting -> "Connecting…"
                                state.cloud.signedIn -> "Allow Calendar & Tasks access"
                                else -> "Connect Google Calendar & Tasks"
                            },
                            style = bodyStyle(14f, c.text900, FontWeight.Medium, Leading.TIGHT),
                        )
                    }
                }
            } else {
                val googleTasks = state.tasks.count { it.source == studio.ai.buh.model.ItemSource.Google }
                val googleEvents = state.events.count { it.source == studio.ai.buh.model.ItemSource.Google }
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(g.email ?: "Google account", style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG), maxLines = 1)
                        val line = when {
                            g.needsReconnect -> "Google needs you to approve access again"
                            g.syncing -> "Syncing…"
                            g.lastSyncedAtMs != null ->
                                "Synced ${syncClock(g.lastSyncedAtMs, state.settings.timeFormat ?: TimeFormat.H24)} · $googleTasks tasks · $googleEvents events"
                            else -> "Connecting…"
                        }
                        Text(line, style = bodyStyle(12.5f, if (g.needsReconnect) c.danger else c.text500, leading = Leading.TIGHT, tabular = true))
                    }
                    Spacer(Modifier.width(8.dp))
                    if (g.needsReconnect) {
                        Chip("Reconnect", ChipTone.Accent, { vm.connectGoogle() }, size = 13f, padding = chipPad)
                    } else {
                        Chip("Sync now", ChipTone.AccentSoft, { vm.syncGoogleNow() }, size = 13f, padding = chipPad)
                    }
                }
                Hairline()
                SettingRow("Google Tasks", "Two-way sync") {
                    Toggle(state.settings.googleTasksSync) { vm.setGoogleTasksSync(it) }
                }
                Hairline()
                SettingRow("Google Calendar", "Primary calendar beside your blocks") {
                    Toggle(state.settings.googleCalendarSync) { vm.setGoogleCalendarSync(it) }
                }
                Hairline()
                SettingRow("Notes in Google Drive", "One Doc per note in \"buh. Notes\"") {
                    Toggle(g.driveNotes) { vm.setDriveNotes(it) }
                }
                Hairline()
                SettingRow("Save new items to Google", "New tasks and blocks go to Google") {
                    Toggle(g.autoPush) { vm.setGoogleAutoPush(it) }
                }
                val localOpen = state.tasks.count { it.source != studio.ai.buh.model.ItemSource.Google && !it.completed }
                if (state.settings.googleTasksSync && localOpen > 0) {
                    Hairline()
                    SettingRow(
                        "Move existing tasks",
                        if (localOpen == 1) "1 open buh. task isn't in Google Tasks yet" else "$localOpen open buh. tasks aren't in Google Tasks yet",
                    ) {
                        Chip("Move", ChipTone.Subtle, { vm.moveOpenTasksToGoogle() }, size = 13f, padding = chipPad)
                    }
                }
                Hairline()
                SettingRow("Stop Google sync", "Nothing is deleted from Google") {
                    Chip("Turn off", ChipTone.Subtle, { vm.disconnectGoogle() }, size = 13f, padding = chipPad)
                }
            }
            g.error?.let {
                Text(it, style = bodyStyle(12.5f, c.danger, leading = Leading.SNUG), modifier = Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp))
            }
        }
    }
}

/** SettingsScreen.tsx → Organization: task lists and note folders (both collapsed by default). */
@Composable
private fun OrganizationSection(state: UiState, vm: BuhViewModel) {
    val folders = state.noteFolders
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Organization")
        Column(Modifier.fillMaxWidth().buhCard()) {
        NameListCard(
            title = "Task Lists",
            icon = Lucide.ListIcon,
            unit = "list" to "lists",
            reorderHint = "Drag or use arrows to reorder task lists",
            placeholder = "New list name...",
            names = state.taskLists,
            count = { name -> state.tasks.count { it.category == name } },
            onAdd = vm::addList,
            onRename = vm::renameList,
            onDelete = vm::deleteList,
            onMove = vm::reorderList,
        )
        Hairline()
        NameListCard(
            title = "Note Folders",
            icon = Lucide.Folder,
            unit = "folder" to "folders",
            reorderHint = "Drag or use arrows to reorder note folders",
            placeholder = "New folder name...",
            names = folders,
            count = { name -> state.notes.count { studio.ai.buh.logic.DriveNotes.resolveFolder(it.folder, folders) == name } },
            onAdd = vm::addNoteFolder,
            onRename = vm::renameNoteFolder,
            onDelete = vm::deleteNoteFolder,
            onMove = vm::reorderNoteFolder,
        )
        }
    }
}

@Composable
private fun NameListCard(
    title: String,
    icon: ImageVector,
    unit: Pair<String, String>,
    reorderHint: String,
    placeholder: String,
    names: List<String>,
    count: (String) -> Int,
    onAdd: (String) -> Unit,
    onRename: (String, String) -> Unit,
    onDelete: (String) -> Unit,
    onMove: (Int, Int) -> Unit,
) {
    val c = Buh.colors
    var expanded by rememberSaveable { mutableStateOf(false) }
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var draft by rememberSaveable { mutableStateOf("") }
    var newName by rememberSaveable { mutableStateOf("") }
    fun commitRename() {
        val old = editing ?: return
        if (draft.isNotBlank() && draft.trim() != old) onRename(old, draft)
        editing = null
    }
    fun commitAdd() {
        if (newName.isBlank()) return
        onAdd(newName)
        newName = ""
    }

    // Both lists share the Organization card; each is one collapsible row.
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().plainClickable { expanded = !expanded; editing = null }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(c.subtle), contentAlignment = Alignment.Center) {
                Icon(icon, null, Modifier.size(16.dp), tint = c.text500)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
                Text(
                    if (expanded) reorderHint
                    else "${names.size} ${if (names.size == 1) unit.first else unit.second} · ${names.joinToString(", ")}",
                    style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(if (expanded) Lucide.ChevronUp else Lucide.ChevronDown, if (expanded) "Collapse" else "Expand", Modifier.size(18.dp), tint = c.text400)
        }
        if (!expanded) return@Column
        Hairline()
        val drag = remember { DragReorderState() }
        val dragged = drag.draggingKey as? String
        val others: List<Any> = names.filter { it != dragged }
        val dropIndex = if (dragged != null) drag.insertionIndex(others) else -1
        Box(Modifier.fillMaxWidth().dragContainer(drag)) {
        Column {
        names.forEachIndexed { i, name ->
            if (i > 0) Hairline()
            Row(
                Modifier.fillMaxWidth().dragItem(drag, name).draggedPlaceholder(drag, name)
                    .padding(start = 4.dp, end = 6.dp, top = 2.dp, bottom = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (editing != name) {
                    DragHandle(drag, name, "Drag $name") {
                        val to = drag.insertionIndex(names.filter { it != name })
                        if (to != i) onMove(i, to)
                    }
                } else {
                    Spacer(Modifier.width(10.dp))
                }
                if (editing == name) {
                    val focus = remember { FocusRequester() }
                    NameField(draft, { draft = it }, name, Modifier.weight(1f).focusRequester(focus), ::commitRename)
                    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
                    IconAction(Lucide.Check, "Save name") { commitRename() }
                    IconAction(Lucide.X, "Cancel") { editing = null }
                } else {
                    // Name + count take the free width, so the controls always sit at the right edge.
                    Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            name,
                            style = bodyStyle(14.5f, c.text900, leading = Leading.SNUG),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("${count(name)}", style = bodyStyle(12.5f, c.text400, tabular = true))
                    }
                    IconAction(Lucide.ArrowUp, "Move $name up", enabled = i > 0) { onMove(i, i - 1) }
                    IconAction(Lucide.ArrowDown, "Move $name down", enabled = i < names.lastIndex) { onMove(i, i + 1) }
                    IconAction(Lucide.Pencil, "Rename $name") { editing = name; draft = name }
                    if (names.size > 1) IconAction(Lucide.Trash2, "Delete $name") { onDelete(name) }
                }
            }
        }
        }
        if (dragged != null) {
            DragOverlay(drag, drag.lineY(others, dropIndex)) {
                Row(Modifier.fillMaxWidth().padding(start = 4.dp, end = 14.dp, top = 2.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(width = 28.dp, height = 40.dp), contentAlignment = Alignment.Center) {
                        Icon(Lucide.GripVertical, null, Modifier.size(16.dp), tint = c.text600)
                    }
                    Text(dragged, style = bodyStyle(14.5f, c.text900, leading = Leading.SNUG), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.width(8.dp))
                    Text("${count(dragged)}", style = bodyStyle(12.5f, c.text400, tabular = true))
                }
            }
        }
        }
        Hairline()
        Row(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            NameField(newName, { newName = it }, placeholder, Modifier.weight(1f), ::commitAdd)
            Spacer(Modifier.width(8.dp))
            Chip("+ Add", if (newName.isBlank()) ChipTone.Subtle else ChipTone.AccentSoft, { commitAdd() }, size = 13f,
                padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
        }
    }
}

@Composable
private fun NameField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier, onDone: () -> Unit) {
    val c = Buh.colors
    Box(
        modifier.clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 10.dp, vertical = 8.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        if (value.isEmpty()) Text(placeholder, style = bodyStyle(14f, c.text400), maxLines = 1)
        BasicTextField(
            value = value,
            onValueChange = onChange,
            singleLine = true,
            textStyle = bodyStyle(14f, c.text900),
            cursorBrush = SolidColor(c.accentText),
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
            keyboardActions = KeyboardActions(onDone = { onDone() }),
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun IconAction(icon: ImageVector, description: String, enabled: Boolean = true, tint: Color? = null, onClick: () -> Unit) {
    val c = Buh.colors
    Box(
        Modifier.size(36.dp).clip(CircleShape).plainClickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center,
    ) {
        Icon(icon, description, Modifier.size(16.dp), tint = if (!enabled) c.text300 else tint ?: c.text500)
    }
}

private fun syncClock(ms: Long, format: TimeFormat): String {
    val t = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault()).toLocalTime()
    return studio.ai.buh.logic.TimeFormats.formatTimeDisplay(studio.ai.buh.logic.TimeFormats.toStoredLabel(t.hour, t.minute), format)
}

/** SettingsScreen.tsx → Notifications. */
@Composable
private fun NotificationsSection(state: UiState, vm: BuhViewModel) {
    val c = Buh.colors
    val context = LocalContext.current
    val allowed = remember(state.systemStatusVersion) { Notifications.canPost(context) }
    val exact = remember(state.systemStatusVersion) { ReminderScheduler.canScheduleExact(context) }
    var askedOnce by rememberSaveable { mutableStateOf(false) }
    fun open(intent: Intent) = runCatching { context.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        SectionLabel("Notifications")
        Column(Modifier.fillMaxWidth().buhCard()) {
            SettingRow(
                "System notifications",
                if (allowed) "Allowed" else "Not allowed · needed for reminders",
            ) {
                if (allowed) {
                    Chip("Send test", ChipTone.AccentSoft, { vm.sendTestNotification() }, size = 13f,
                        padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                } else {
                    Chip("Enable", ChipTone.Accent, {
                        if (!askedOnce) {
                            askedOnce = true
                            vm.requestNotificationPermission()
                        } else {
                            // Android stops showing the prompt after two refusals: open the app's notification settings.
                            open(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
                        }
                    }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            Hairline()
            SettingRow("Task reminder alerts", "Offsets and exact reminder times") {
                Toggle(state.settings.taskRemindersEnabled) { vm.setTaskRemindersEnabled(it) }
            }
            Hairline()
            SettingRow("Alert sound chime", "Soft chime when a reminder fires") {
                Toggle(state.settings.reminderSound) { vm.setReminderSound(it) }
            }
            Hairline()
            SettingRow(
                "Exact alarm timing",
                if (exact) "On · reminders fire on the minute" else "Off · may be a few minutes late",
            ) {
                if (!exact) {
                    Chip("Allow", ChipTone.Subtle, {
                        open(Intent(Settings.ACTION_REQUEST_SCHEDULE_EXACT_ALARM, Uri.parse("package:${context.packageName}")))
                    }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
                }
            }
            Hairline()
            SettingRow("Battery usage", "Unrestricted keeps reminders on time") {
                Chip("Open", ChipTone.Subtle, {
                    open(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
                }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            }
            Hairline()
            PushRow(state)
        }
    }
}

/**
 * "Reminders from other devices" (native FCM push) with its debug log, the native counterpart of the
 * web's notification debug logs: tap the row for this phone's last registration result, the last push
 * received, the server's upcoming reminders and its push log. "Test" asks the server to push to this phone.
 */
@Composable
private fun PushRow(state: UiState) {
    val c = Buh.colors
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val cloudOn = state.cloud.signedIn && state.cloud.emailVerified
    val canTest = cloudOn && studio.ai.buh.notify.Push.available
    var expanded by rememberSaveable { mutableStateOf(false) }
    var refresh by remember { mutableIntStateOf(0) }
    var testing by remember { mutableStateOf(false) }
    var testResult by remember { mutableStateOf<String?>(null) }
    var diag by remember { mutableStateOf<Result<studio.ai.buh.notify.Push.Diagnostics>?>(null) }
    val status = remember(state.systemStatusVersion, cloudOn, state.cloud.lastSyncedAt, refresh) {
        studio.ai.buh.notify.pushStatusLabel(context, cloudOn)
    }
    LaunchedEffect(expanded, refresh, cloudOn) {
        if (expanded && cloudOn) diag = studio.ai.buh.notify.Push.fetchDiagnostics(context)
    }
    val fmt = state.settings.timeFormat ?: TimeFormat.H24
    fun clock(ms: Long): String {
        val z = java.time.Instant.ofEpochMilli(ms).atZone(java.time.ZoneId.systemDefault())
        val today = java.time.LocalDate.now()
        val day = when (z.toLocalDate()) {
            today -> ""
            today.minusDays(1) -> "Yesterday "
            else -> "${z.dayOfMonth} ${z.month.getDisplayName(java.time.format.TextStyle.SHORT, java.util.Locale.getDefault())} "
        }
        return day + syncClock(ms, fmt)
    }

    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().plainClickable { expanded = !expanded }.padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text("Reminders from other devices", style = bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
                Text(status, style = bodyStyle(12.5f, c.text500, leading = Leading.TIGHT), maxLines = if (expanded) 4 else 1, overflow = TextOverflow.Ellipsis)
            }
            if (canTest) {
                Spacer(Modifier.width(8.dp))
                Chip(if (testing) "Sending…" else "Test", ChipTone.AccentSoft, {
                    if (!testing) scope.launch {
                        testing = true
                        testResult = studio.ai.buh.notify.Push.sendServerTest(context)
                        testing = false
                        expanded = true
                        refresh++
                    }
                }, size = 13f, padding = PaddingValues(horizontal = 12.dp, vertical = 6.dp))
            }
            Spacer(Modifier.width(4.dp))
            Icon(if (expanded) Lucide.ChevronUp else Lucide.ChevronDown, if (expanded) "Hide push log" else "Show push log", Modifier.size(18.dp), tint = c.text400)
        }
        if (!expanded) return@Column
        val small = bodyStyle(12.5f, c.text500, leading = Leading.SNUG, tabular = true)
        Column(
            Modifier.fillMaxWidth().padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            testResult?.let { Text(it, style = bodyStyle(12.5f, c.text900, FontWeight.Medium, Leading.SNUG)) }
            studio.ai.buh.notify.Push.lastNote(context)?.let { (text, at) -> Text("This phone · ${clock(at)} · $text", style = small) }
            Text(
                studio.ai.buh.notify.Push.lastPush(context)?.let { (text, at) -> "Last push received · ${clock(at)} · $text" }
                    ?: "No push received on this phone yet",
                style = small,
            )
            when (val r = diag) {
                null -> if (cloudOn) Text("Loading server log…", style = small)
                else -> r.fold(
                    onSuccess = { d ->
                        Text(
                            "Server · ${d.ownedDevices} ${if (d.ownedDevices == 1) "device" else "devices"} on your account · " +
                                "${d.scheduledCount} upcoming" + if (d.registeredHere) "" else " · this phone isn't registered",
                            style = small,
                        )
                        for (u in d.upcoming) Text("  ${clock(u.triggerAtMs)} · ${u.title}", style = small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    },
                    onFailure = { e ->
                        Text("Couldn't load the server log: ${(e as? studio.ai.buh.notify.Push.HttpFailure)?.let { "HTTP ${it.status} ${it.body}" } ?: e.message}", style = bodyStyle(12.5f, c.danger, leading = Leading.SNUG))
                    },
                )
            }
            val serverLogs = diag?.getOrNull()?.logs.orEmpty().map { LogRow(it.ts, it.level, "server", it.message, it.detail) }
            val deviceLogs = remember(refresh, expanded) { studio.ai.buh.notify.DeviceLog.load(context) }
                .map { LogRow(it.ts, it.level, it.source, it.message, it.detail) }
            NotificationLog((serverLogs + deviceLogs).sortedByDescending { it.ts }, ::clock) {
                studio.ai.buh.notify.DeviceLog.clear(context)
                refresh++
            }
        }
    }
}

private data class LogRow(val ts: Long, val level: String, val source: String, val message: String, val detail: String?)

private enum class LogFilter(val label: String) { All("All"), Issues("Issues"), Server("Server"), Device("Device"), App("App") }

/** Web "Notification debug logs": server + this phone's log merged, newest first, with the web's filters. */
@Composable
private fun NotificationLog(rows: List<LogRow>, clock: (Long) -> String, onClear: () -> Unit) {
    val c = Buh.colors
    var filter by rememberSaveable { mutableStateOf(LogFilter.All) }
    var showAll by rememberSaveable { mutableStateOf(false) }
    val shown = rows.filter {
        when (filter) {
            LogFilter.All -> true
            LogFilter.Issues -> it.level == "error" || it.level == "warn"
            LogFilter.Server -> it.source == "server"
            LogFilter.Device -> it.source == "device"
            LogFilter.App -> it.source == "app"
        }
    }
    val pad = PaddingValues(horizontal = 9.dp, vertical = 4.dp)
    Spacer(Modifier.size(4.dp))
    Hairline()
    Spacer(Modifier.size(6.dp))
    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (f in LogFilter.entries) Chip(f.label, if (filter == f) ChipTone.Accent else ChipTone.Subtle, { filter = f }, size = 12f, padding = pad)
        Chip("Clear", ChipTone.Subtle, onClear, size = 12f, padding = pad)
    }
    Spacer(Modifier.size(4.dp))
    if (shown.isEmpty()) {
        Text("No log entries", style = bodyStyle(12.5f, c.text400, leading = Leading.SNUG))
        return
    }
    val mono = studio.ai.buh.ui.theme.BuhFonts.mono
    for (l in if (showAll) shown else shown.take(25)) {
        Text(
            "${clock(l.ts)} · ${l.source} · ${l.message}" + (l.detail?.let { " · $it" } ?: ""),
            style = bodyStyle(
                11.5f,
                when (l.level) { "error" -> c.danger; "warn" -> Color(0xFFD97706); else -> c.text500 },
                leading = Leading.SNUG, family = mono,
            ),
        )
    }
    if (!showAll && shown.size > 25) {
        Chip("Show all ${shown.size}", ChipTone.Subtle, { showAll = true }, size = 12f, padding = pad)
    }
}
