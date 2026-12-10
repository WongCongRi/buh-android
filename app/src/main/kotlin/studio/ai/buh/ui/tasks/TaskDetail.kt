@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.tasks

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.DateLabels
import studio.ai.buh.logic.Ids
import studio.ai.buh.logic.Recurrence
import studio.ai.buh.logic.ReminderLabels
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.model.INBOX
import studio.ai.buh.model.ItemSource
import studio.ai.buh.model.NO_TIME_SET
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.RecurrenceRule
import studio.ai.buh.model.ReminderMode
import studio.ai.buh.model.SubTask
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.model.TaskReminder
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.IconAction
import studio.ai.buh.ui.components.TaskCheckbox
import studio.ai.buh.ui.components.buhCard
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import java.time.LocalDate

private val QUICK_TIMES = listOf(Triple("9am", "09:00", "09:00 AM"), Triple("2pm", "14:00", "02:00 PM"), Triple("6pm", "18:00", "06:00 PM"))

/** TaskDetailPane.tsx */
@Composable
fun TaskDetailPane(
    task: TaskItem,
    taskLists: List<String>,
    timeFormat: TimeFormat,
    today: LocalDate,
    onToggle: () -> Unit,
    onUpdate: (TaskItem) -> Unit,
    onDelete: () -> Unit,
    onClose: (() -> Unit)?,
    modifier: Modifier = Modifier,
    framed: Boolean = true,
    onSendToGoogle: (() -> Unit)? = null,
) {
    val c = Buh.colors
    Column(modifier.fillMaxSize().then(if (framed) Modifier.buhCard() else Modifier)) {
        // Header: Mark complete · delete · close
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            val doneBg = if (task.completed) c.accentSoft else c.subtle
            val doneFg = if (task.completed) c.accentText else c.text700
            Row(
                Modifier.clip(Buh.shapes.button).background(doneBg).plainClickable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Icon(Lucide.Check, null, Modifier.size(16.dp), tint = doneFg)
                Text(if (task.completed) "Completed" else "Mark complete", style = bodyStyle(13.5f, doneFg, FontWeight.Medium, Leading.TIGHT))
            }
            Spacer(Modifier.weight(1f))
            if (onSendToGoogle != null) {
                // TaskDetailPane.tsx "Add to Google Tasks": moves the task into Google Tasks.
                Box(
                    Modifier.clip(Buh.shapes.button).background(c.accentSoft).plainClickable(onClick = onSendToGoogle)
                        .padding(horizontal = 10.dp, vertical = 6.dp),
                ) {
                    Text("Google", style = bodyStyle(12.5f, c.accentText, FontWeight.Medium, Leading.TIGHT), maxLines = 1)
                }
            }
            IconAction(Lucide.Trash2, "Delete task", onDelete, tint = c.text400, padding = 8.dp)
            if (onClose != null) IconAction(Lucide.X, "Close detail", onClose, tint = c.text400, padding = 8.dp)
        }
        Hairline()

        Column(
            Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            TitleBlock(task, timeFormat, today, onUpdate)
            ScheduleCard(task, timeFormat, today, onUpdate)
            ListAndPriority(task, taskLists, onUpdate)
            NotesField(task, onUpdate)
            Subtasks(task, onUpdate)
        }
    }
}

@Composable
private fun TitleBlock(task: TaskItem, timeFormat: TimeFormat, today: LocalDate, onUpdate: (TaskItem) -> Unit) {
    val c = Buh.colors
    var title by remember(task.id) { mutableStateOf(task.title) }
    Column {
        BasicTextField(
            value = title,
            onValueChange = { title = it; onUpdate(task.copy(title = it)) },
            singleLine = true,
            cursorBrush = SolidColor(c.accentText),
            textStyle = bodyStyle(17f, c.text900, FontWeight.SemiBold, Leading.SNUG, family = BuhFonts.display).copy(
                textDecoration = if (task.completed) TextDecoration.LineThrough else null,
            ),
            modifier = Modifier.fillMaxWidth().graphicsLayer { alpha = if (task.completed) 0.6f else 1f },
        )
        // flex-wrap on the web: the date · time · repeat line wraps instead of overflowing.
        FlowRow(
            Modifier.padding(top = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            val meta = bodyStyle(13f, c.text500, tabular = true, leading = Leading.TIGHT)
            val dateLabel = if (task.dateKey.isNotEmpty() && !task.isInbox)
                DateLabels.formatRelativeTaskDate(task.dateKey, includeMonthDayForRelative = true, today = today).label else "No date"
            Text(dateLabel, style = meta)
            Text("·", style = meta)
            Text(TimeFormats.formatTimeDisplay(task.timeLabel, timeFormat), style = meta)
            task.recurrence?.let {
                Text("·", style = meta)
                Icon(Lucide.Repeat, null, Modifier.size(14.dp), tint = c.accentText)
                Text(Recurrence.formatLabel(it), style = meta.copy(color = c.accentText, fontWeight = FontWeight.Medium))
            }
            if (task.source == ItemSource.Google) {
                Text("·", style = meta)
                Text("Google Tasks", style = meta.copy(color = c.accentText, fontWeight = FontWeight.Medium))
            }
        }
    }
}

@Composable
private fun RowLabel(icon: ImageVector, label: String, width: Int) {
    val c = Buh.colors
    // Minimum (not fixed) width: Android font metrics run slightly wider than the web's,
    // so a fixed w-11/w-14 box made "Time"/"Repeat"/"Notify" overflow.
    Row(Modifier.widthIn(min = width.dp).padding(end = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Icon(icon, null, Modifier.size(14.dp), tint = c.text500)
        Text(label, style = bodyStyle(12f, c.text500, FontWeight.Medium, Leading.TIGHT), maxLines = 1, softWrap = false)
    }
}

@Composable
private fun MonoButton(text: String, placeholder: Boolean, onClick: () -> Unit) {
    val c = Buh.colors
    Box(Modifier.clip(Buh.shapes.button).background(c.chipOnSubtle).plainClickable(onClick = onClick).padding(horizontal = 8.dp, vertical = 4.dp)) {
        Text(text, style = bodyStyle(12f, if (placeholder) c.text400 else c.text700, family = BuhFonts.mono, leading = Leading.TIGHT, tabular = true))
    }
}

private fun showDatePicker(context: android.content.Context, initial: LocalDate, onPick: (LocalDate) -> Unit) {
    DatePickerDialog(context, { _, y, m, d -> onPick(LocalDate.of(y, m + 1, d)) }, initial.year, initial.monthValue - 1, initial.dayOfMonth).show()
}

private fun showTimePicker(context: android.content.Context, hours: Int, minutes: Int, is24: Boolean, onPick: (Int, Int) -> Unit) {
    TimePickerDialog(context, { _, h, m -> onPick(h, m) }, hours, minutes, is24).show()
}

@Composable
private fun ScheduleCard(task: TaskItem, timeFormat: TimeFormat, today: LocalDate, onUpdate: (TaskItem) -> Unit) {
    val c = Buh.colors
    val context = LocalContext.current
    val todayKey = DateKeys.toKey(today)
    val tomorrowKey = DateKeys.tomorrowKey(today)
    val scheduledKey = if (task.isInbox) "" else task.dateKey
    var showCustom by remember(task.id) { mutableStateOf(false) }
    val clearDate = { onUpdate(task.copy(dateKey = "", isInbox = true, recurrence = null)) }

    Column(
        Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        // Day
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 5.dp)) { RowLabel(Lucide.Calendar, "Day", 44) }
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Chip("Today", if (scheduledKey == todayKey) ChipTone.Accent else ChipTone.OnSubtle, { onUpdate(task.copy(dateKey = todayKey, isInbox = false)) })
                Chip("Tmrw", if (scheduledKey == tomorrowKey) ChipTone.Accent else ChipTone.OnSubtle, { onUpdate(task.copy(dateKey = tomorrowKey, isInbox = false)) })
                MonoButton(
                    if (scheduledKey.isNotEmpty()) DateLabels.formatDDMMYYYY(scheduledKey, today) else "dd/mm/yyyy",
                    placeholder = scheduledKey.isEmpty(),
                ) {
                    val initial = if (scheduledKey.isNotEmpty()) DateKeys.parse(scheduledKey, today) else today
                    showDatePicker(context, initial) { onUpdate(task.copy(dateKey = DateKeys.toKey(it), isInbox = false)) }
                }
                if (scheduledKey.isNotEmpty()) IconAction(Lucide.X, "Clear task date", clearDate, tint = c.text400, iconSize = 14.dp, padding = 2.dp)
            }
        }
        // Time
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 5.dp)) { RowLabel(Lucide.Clock, "Time", 44) }
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                val parts = TimeFormats.parseTo24hParts(task.timeLabel)
                MonoButton(
                    if (parts != null) TimeFormats.formatTimeDisplay(task.timeLabel, timeFormat) else "--:--",
                    placeholder = parts == null,
                ) {
                    showTimePicker(context, parts?.hours ?: 9, parts?.minutes ?: 0, timeFormat == TimeFormat.H24) { h, m ->
                        onUpdate(task.copy(timeLabel = TimeFormats.toStoredLabel(h, m)))
                    }
                }
                val current24 = TimeFormats.to24hString(task.timeLabel)
                for ((label, v24, v12) in QUICK_TIMES) {
                    Chip(label, if (current24 == v24) ChipTone.Accent else ChipTone.OnSubtle, { onUpdate(task.copy(timeLabel = v12)) },
                        padding = PaddingValues(horizontal = 6.dp, vertical = 4.dp), tabular = true)
                }
                if (task.timeLabel != NO_TIME_SET) {
                    IconAction(Lucide.X, "Clear schedule time", { onUpdate(task.copy(timeLabel = NO_TIME_SET)) }, tint = c.text400, iconSize = 14.dp, padding = 2.dp)
                }
            }
        }
        Hairline()
        // Repeat
        val activePreset = Recurrence.presetForRule(task.recurrence)
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 4.dp)) { RowLabel(Lucide.Repeat, "Repeat", 56) }
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (preset in Recurrence.PRESETS) {
                    Chip(preset.label, if (activePreset == preset) ChipTone.Accent else ChipTone.OnSubtle, {
                        val anchor = scheduledKey.ifEmpty { todayKey }
                        val rule = Recurrence.ruleFromPreset(preset, anchor, today)
                        // A repeating task needs a date; schedule an Inbox task for today when repeat is set.
                        onUpdate(task.copy(recurrence = rule, dateKey = if (rule != null && scheduledKey.isEmpty()) todayKey else task.dateKey, isInbox = if (rule != null) false else task.isInbox))
                        if (preset == Recurrence.Preset.None) showCustom = false
                    })
                }
                Chip("Custom", if (showCustom || (activePreset == null)) ChipTone.AccentSoftBordered else ChipTone.OnSubtle, {
                    if (task.recurrence == null) onUpdate(task.copy(recurrence = RecurrenceRule(RecurrenceFrequency.Weekly, 1)))
                    showCustom = !showCustom
                })
            }
        }
        val rule = task.recurrence
        if (showCustom && rule != null) CustomRepeatEditor(task, rule, today, onUpdate)
        Hairline()
        // Notify
        val reminders = task.reminders.orEmpty()
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.padding(top = 4.dp)) { RowLabel(Lucide.Bell, "Notify", 56) }
            FlowRow(
                Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (p in ReminderLabels.PRESETS) {
                    val existing = reminders.firstOrNull { it.mode == ReminderMode.Relative && (it.offsetMinutes ?: 0) == p.minutes }
                    Chip(p.label, if (existing != null) ChipTone.Accent else ChipTone.OnSubtle, {
                        val next = if (existing != null) reminders - existing
                        else reminders + TaskReminder(Ids.reminderId(), ReminderMode.Relative, offsetMinutes = p.minutes)
                        onUpdate(task.copy(reminders = next.ifEmpty { null }))
                    })
                }
                Chip("Exact", ChipTone.OnSubtle, {
                    val initial = if (scheduledKey.isNotEmpty()) DateKeys.parse(scheduledKey, today) else today
                    showDatePicker(context, initial) { date ->
                        showTimePicker(context, 9, 0, timeFormat == TimeFormat.H24) { h, m ->
                            val rem = TaskReminder(Ids.reminderId(), ReminderMode.Exact, dateKey = DateKeys.toKey(date), time24 = "%02d:%02d".format(java.util.Locale.ROOT, h, m))
                            onUpdate(task.copy(reminders = reminders + rem))
                        }
                    }
                }, leadingIcon = Lucide.Plus)
            }
        }
        if (reminders.isNotEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (rem in reminders) {
                    Row(
                        Modifier.clip(Buh.shapes.button).background(c.chipOnSubtle).padding(start = 8.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Icon(Lucide.Bell, null, Modifier.size(14.dp), tint = c.accentText)
                        Text(ReminderLabels.label(rem, timeFormat, today), style = bodyStyle(12.5f, c.accentText, FontWeight.Medium, Leading.TIGHT))
                        IconAction(Lucide.X, "Remove reminder", {
                            onUpdate(task.copy(reminders = (reminders - rem).ifEmpty { null }))
                        }, tint = c.text400, iconSize = 13.dp, padding = 2.dp)
                    }
                }
            }
        }
    }
}

@Composable
private fun CustomRepeatEditor(task: TaskItem, rule: RecurrenceRule, today: LocalDate, onUpdate: (TaskItem) -> Unit) {
    val c = Buh.colors
    val context = LocalContext.current
    fun set(r: RecurrenceRule) = onUpdate(task.copy(recurrence = Recurrence.normalize(r)))
    Column(
        Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.chipOnSubtle).padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Every", style = bodyStyle(12f, c.text500))
            IconAction(Lucide.Minus, "Decrease interval", { set(rule.copy(interval = rule.interval - 1)) }, tint = c.text500, iconSize = 14.dp, padding = 4.dp)
            Text("${rule.interval}", style = bodyStyle(12f, c.text900, FontWeight.Medium, tabular = true))
            IconAction(Lucide.Plus, "Increase interval", { set(rule.copy(interval = rule.interval + 1)) }, tint = c.text500, iconSize = 14.dp, padding = 4.dp)
            val units = listOf(RecurrenceFrequency.Daily to "days", RecurrenceFrequency.Weekly to "weeks", RecurrenceFrequency.Monthly to "months", RecurrenceFrequency.Yearly to "years")
            for ((freq, label) in units) {
                Chip(label, if (rule.frequency == freq) ChipTone.Accent else ChipTone.Subtle, { set(rule.copy(frequency = freq)) })
            }
        }
        if (rule.frequency == RecurrenceFrequency.Weekly) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val days = rule.daysOfWeek.orEmpty()
                for (b in Recurrence.WEEKDAY_BUTTONS) {
                    val on = b.day in days
                    Box(
                        Modifier.weight(1f).clip(Buh.shapes.button).background(if (on) c.accent else c.subtle)
                            .plainClickable { set(rule.copy(daysOfWeek = if (on) days - b.day else days + b.day)) }
                            .padding(vertical = 4.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(b.letter, style = bodyStyle(11.5f, if (on) c.accentFg else c.text600, FontWeight.SemiBold, Leading.TIGHT))
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Ends (optional)", style = bodyStyle(12f, c.text500))
            Spacer(Modifier.weight(1f))
            val end = rule.endDateKey
            MonoButton(if (end != null) DateLabels.formatDDMMYYYY(end, today) else "dd/mm/yyyy", placeholder = end == null) {
                showDatePicker(context, if (end != null) DateKeys.parse(end, today) else today) { set(rule.copy(endDateKey = DateKeys.toKey(it))) }
            }
            if (end != null) IconAction(Lucide.X, "Clear end date", { set(rule.copy(endDateKey = null)) }, tint = c.text400, iconSize = 14.dp, padding = 2.dp)
        }
    }
}

@Composable
private fun FieldLabel(text: String) {
    Text(text, style = bodyStyle(12.5f, Buh.colors.text500, FontWeight.Medium, Leading.TIGHT))
}

@Composable
private fun ListAndPriority(task: TaskItem, taskLists: List<String>, onUpdate: (TaskItem) -> Unit) {
    FlowRow(horizontalArrangement = Arrangement.spacedBy(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel("List")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                for (list in (taskLists + INBOX).distinct()) {
                    Chip(list, if (task.category == list) ChipTone.AccentSoftBordered else ChipTone.Subtle, { onUpdate(task.copy(category = list)) },
                        size = 13f, padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            FieldLabel("Priority")
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (p in TaskPriority.entries) {
                    val tone = when {
                        task.priority != p -> ChipTone.Subtle
                        p == TaskPriority.High -> ChipTone.Priority
                        else -> ChipTone.Accent
                    }
                    Chip(p.name, tone, { onUpdate(task.copy(priority = p)) }, size = 13f, padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun NotesField(task: TaskItem, onUpdate: (TaskItem) -> Unit) {
    val c = Buh.colors
    var notes by remember(task.id) { mutableStateOf(task.notes) }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        FieldLabel("Notes")
        Box(Modifier.fillMaxWidth().heightIn(min = 116.dp).clip(Buh.shapes.button).background(c.subtle).padding(10.dp)) {
            if (notes.isEmpty()) {
                Text("Add context, links, or Markdown (**bold**, *italic*, - list)...", style = bodyStyle(14.5f, c.text400))
            }
            BasicTextField(
                value = notes,
                onValueChange = { notes = it; onUpdate(task.copy(notes = it)) },
                cursorBrush = SolidColor(c.accentText),
                textStyle = bodyStyle(14.5f, c.text700),
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun Subtasks(task: TaskItem, onUpdate: (TaskItem) -> Unit) {
    val c = Buh.colors
    var draft by remember(task.id) { mutableStateOf("") }
    val done = task.subtasks.count { it.done }
    fun addDraft() {
        val text = draft.trim()
        if (text.isEmpty()) return
        onUpdate(task.copy(subtasks = task.subtasks + SubTask(Ids.generic("st"), text, false)))
        draft = ""
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            FieldLabel("Subtasks")
            Spacer(Modifier.weight(1f))
            if (task.subtasks.isNotEmpty()) Text("$done/${task.subtasks.size}", style = bodyStyle(12f, c.text400, tabular = true))
        }
        for (st in task.subtasks) {
            key(st.id) {
                var text by remember(st.id) { mutableStateOf(st.title) }
                Row(
                    Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(start = 4.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TaskCheckbox(checked = st.done, celebrating = false, small = true, onClick = {
                        onUpdate(task.copy(subtasks = task.subtasks.map { if (it.id == st.id) it.copy(done = !it.done) else it }))
                    })
                    Spacer(Modifier.width(6.dp))
                    BasicTextField(
                        value = text,
                        onValueChange = { v -> text = v; onUpdate(task.copy(subtasks = task.subtasks.map { if (it.id == st.id) it.copy(title = v) else it })) },
                        singleLine = true,
                        cursorBrush = SolidColor(c.accentText),
                        textStyle = bodyStyle(14.5f, if (st.done) c.text400 else c.text900).copy(
                            textDecoration = if (st.done) TextDecoration.LineThrough else null,
                        ),
                        modifier = Modifier.weight(1f).padding(vertical = 6.dp),
                    )
                    IconAction(Lucide.X, "Remove subtask", {
                        onUpdate(task.copy(subtasks = task.subtasks.filterNot { it.id == st.id }))
                    }, tint = c.text400, iconSize = 14.dp, padding = 6.dp)
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Box(Modifier.weight(1f).clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 12.dp, vertical = 9.dp)) {
                if (draft.isEmpty()) Text("Add subtask...", style = bodyStyle(14.5f, c.text400))
                BasicTextField(
                    value = draft,
                    onValueChange = { draft = it },
                    singleLine = true,
                    cursorBrush = SolidColor(c.accentText),
                    textStyle = bodyStyle(14.5f, c.text900),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
                    keyboardActions = KeyboardActions(onDone = { addDraft() }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Box(
                Modifier.size(36.dp).clip(Buh.shapes.button).background(c.accent).plainClickable { addDraft() },
                contentAlignment = Alignment.Center,
            ) { Icon(Lucide.Plus, "Add subtask", Modifier.size(16.dp), tint = c.accentFg) }
        }
    }
}

private val SheetEasing = CubicBezierEasing(0.16f, 1f, 0.3f, 1f)

/**
 * TaskDetailSheet.tsx — Cover-screen bottom sheet at 94% height. Slides 220ms, scrim 150ms.
 * Swipe down on the handle: closes past 56dp, or past 26dp within 240ms.
 */
@Composable
fun TaskDetailSheet(task: TaskItem?, onClose: () -> Unit, content: @Composable (TaskItem) -> Unit) {
    val c = Buh.colors
    var lastTask by remember { mutableStateOf(task) }
    if (task != null) lastTask = task
    val visible = task != null
    val scope = rememberCoroutineScope()

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(150)), exit = fadeOut(tween(150))) {
            Box(Modifier.fillMaxSize().background(c.scrim).plainClickable(onClick = onClose))
        }
        AnimatedVisibility(
            visible,
            modifier = Modifier.align(Alignment.BottomCenter),
            enter = slideInVertically(tween(220, easing = SheetEasing)) { it },
            exit = slideOutVertically(tween(220, easing = SheetEasing)) { it },
        ) {
            val drag = remember { Animatable(0f) }
            var dragStart by remember { mutableStateOf(0L) }
            // Reopened during its close animation: start from the top again, not where the swipe left it.
            LaunchedEffect(visible) { if (visible) drag.snapTo(0f) }
            Column(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(0.94f)
                    .graphicsLayer { translationY = drag.value }
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(c.card),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth()
                        .pointerInput(Unit) {
                            detectVerticalDragGestures(
                                onDragStart = { dragStart = System.currentTimeMillis() },
                                onDragEnd = {
                                    val dy = drag.value
                                    val elapsed = System.currentTimeMillis() - dragStart
                                    if (dy > 56.dp.toPx() || (dy > 26.dp.toPx() && elapsed < 240)) onClose()
                                    else scope.launch { drag.animateTo(0f, tween(160)) }
                                },
                                onDragCancel = { scope.launch { drag.animateTo(0f, tween(160)) } },
                                onVerticalDrag = { change, amount ->
                                    change.consume()
                                    scope.launch { drag.snapTo((drag.value + amount).coerceAtLeast(0f)) }
                                },
                            )
                        }
                        .padding(vertical = 8.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(Modifier.size(width = 40.dp, height = 4.dp).clip(CircleShape).background(c.text300))
                }
                Box(Modifier.weight(1f)) {
                    lastTask?.let { content(it) }
                }
            }
        }
    }
}
