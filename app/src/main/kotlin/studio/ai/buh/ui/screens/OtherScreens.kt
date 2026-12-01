@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.screens

import androidx.compose.foundation.background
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
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.headingStyle

@Composable
private fun NotPortedYet(title: String, body: String) {
    val c = Buh.colors
    Column(Modifier.fillMaxWidth().buhCard().padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Text(title, style = bodyStyle(14.5f, c.text700, FontWeight.Medium))
        Text(body, style = bodyStyle(13f, c.text400))
    }
}

/** Lookup (QuickCheckScreen.tsx) — AI web lookup via the existing server; milestone 5. */
@Composable
fun LookupScreen(inner: Boolean) {
    val c = Buh.colors
    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Icon(Lucide.CircleHelp, null, Modifier.size(28.dp), tint = c.text600)
        NotPortedYet(
            "Lookup isn't ported yet",
            "Live web answers with sources call the buh. server's /api/agent/check. This screen is scheduled after sync and reminders.",
        )
    }
}

/** Notes (NotesScreen.tsx) — read-only folder list in milestone 1; the block editor is next. */
@Composable
fun NotesScreen(state: UiState, inner: Boolean) {
    val c = Buh.colors
    Column(
        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text("Notes", style = headingStyle(Buh.shapes.headingSize, c.text900))
        for (folder in state.noteFolders) {
            val notes = state.notes.filter { it.folder == folder }.sortedBy { it.sortOrder ?: Int.MAX_VALUE }
            Column(Modifier.fillMaxWidth().buhCard()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Icon(Lucide.ChevronDown, null, Modifier.size(16.dp), tint = c.text400)
                    Spacer(Modifier.width(10.dp))
                    Text(folder, style = bodyStyle(15f, c.text900, FontWeight.SemiBold))
                    Spacer(Modifier.width(8.dp))
                    Text("${notes.size}", style = bodyStyle(12.5f, c.text400, tabular = true))
                }
                for (note in notes) {
                    Hairline()
                    Column(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            EllipsisText(note.title, bodyStyle(15f, c.text900, FontWeight.SemiBold, Leading.SNUG), Modifier.weight(1f))
                            if (note.pinned) Text("Pinned", style = bodyStyle(11.5f, c.accentText, FontWeight.Medium))
                        }
                        val preview = note.blocks.firstOrNull { it.type != NoteBlockType.Heading && it.text.isNotBlank() }?.text
                            ?: note.blocks.firstOrNull { it.text.isNotBlank() }?.text ?: ""
                        if (preview.isNotEmpty()) EllipsisText(preview, bodyStyle(13.5f, c.text500, leading = Leading.SNUG), Modifier.padding(top = 2.dp))
                    }
                }
            }
        }
        NotPortedYet("Editing notes isn't ported yet", "Opening, editing, pinning and Shift reorder arrive with the notes milestone.")
    }
}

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
    val appearance: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Appearance & Display")
            Column(Modifier.fillMaxWidth().buhCard()) {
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
                SettingRow("Accent colour", state.decisions.accentColor) {}
                FlowRow(
                    Modifier.padding(start = 14.dp, end = 14.dp, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    for (p in AccentColors.PRESETS) {
                        val rgb = AccentColors.hexToRgb(p.hex)
                        val selected = AccentColors.normalizeHex(state.decisions.accentColor) == p.hex
                        var m = Modifier.size(32.dp).clip(CircleShape).background(Color(rgb.r, rgb.g, rgb.b))
                        if (selected) m = m.border(2.dp, c.text900, CircleShape)
                        Box(m.plainClickable { vm.setAccent(p.hex) })
                    }
                }
                Hairline()
                SettingRow("Hinge-aware two-pane split", "Wider gutter between panes when unfolded") {
                    Toggle(state.settings.hingeAwareSplit) { vm.setHingeAwareSplit(it) }
                }
            }
        }
    }
    val pending: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            SectionLabel("Coming next")
            NotPortedYet(
                "Not ported yet",
                "Task lists & note folders, natural language parse, completed-task history, notifications, buh. Cloud sync, Google Calendar & Tasks, and TickTick export.",
            )
        }
    }

    Column(Modifier.fillMaxSize().padding(start = if (inner) 16.dp else 14.dp, end = if (inner) 16.dp else 14.dp, top = 10.dp)) {
        Text("Settings", style = headingStyle(Buh.shapes.headingSize, c.text900), modifier = Modifier.padding(bottom = 10.dp))
        if (inner) {
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { appearance() }
                Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState())) { pending() }
            }
        } else {
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(bottom = 96.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                appearance()
                pending()
            }
        }
    }
}
