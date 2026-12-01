@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.overview

import android.app.TimePickerDialog
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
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
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.logic.DateLabels
import studio.ai.buh.logic.Recurrence
import studio.ai.buh.logic.TaskSort
import studio.ai.buh.logic.TimeFormats
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.DefaultHome
import studio.ai.buh.model.FULL_DAY
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Bar
import studio.ai.buh.ui.components.CardEmpty
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.Dot
import studio.ai.buh.ui.components.EllipsisText
import studio.ai.buh.ui.components.IconAction
import studio.ai.buh.ui.components.RowsCard
import studio.ai.buh.ui.components.SectionHeader
import studio.ai.buh.ui.components.TaskRow
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.components.rememberCelebratingIds
import studio.ai.buh.ui.components.sortWithCompletionHold
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.tasks.TaskActions
import studio.ai.buh.ui.tasks.TaskDetailPane
import studio.ai.buh.ui.tasks.TaskDetailSheet
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.headingStyle
import java.time.LocalDate
import java.time.LocalTime
import kotlin.math.abs

class OverviewActions(
    val onSelectDate: (String) -> Unit,
    val onSetCalendarExpanded: (Boolean) -> Unit,
    val onAddBlock: (title: String, dateKey: String, start24: String, minutes: Int, calendar: String) -> Unit,
    val onDeleteEvent: (String) -> Unit,
    val onConvertEvent: (CalendarEvent) -> Unit,
    val onOpenNote: (String) -> Unit,
)

/** HomeScreen.tsx */
@Composable
fun OverviewScreen(state: UiState, inner: Boolean, today: LocalDate, tasks: TaskActions, actions: OverviewActions) {
    val timeFormat = state.settings.timeFormat ?: TimeFormat.H24
    val selectedKey = state.selectedDateKey
    val inboxHome = state.decisions.defaultHome == DefaultHome.Inbox
    val celebrating = rememberCelebratingIds(state.tasks)

    val dayTasks = state.tasks.filter { !it.isInbox && it.dateKey == selectedKey }
    val inboxTasks = state.tasks.filter { it.isInbox }
    val dayEvents = state.events
        .filter { Recurrence.eventOccursOnDate(it, selectedKey, today) }
        .map { Recurrence.materializeEventForDate(it, selectedKey, today) }
        .sortedWith(TaskSort.eventsAscending)

    val projected: List<TaskItem> = if (inboxHome) emptyList() else {
        val concreteIds = dayTasks.map { it.id }.toSet()
        val concreteSeries = dayTasks.filter { it.recurrenceSeriesId != null || it.recurrence != null }
            .map { it.recurrenceSeriesId ?: it.id }.toSet()
        state.tasks.filter { t ->
            val rule = t.recurrence
            !t.completed && !t.isInbox && t.dateKey.isNotEmpty() && rule != null &&
                t.dateKey < selectedKey && t.id !in concreteIds &&
                (t.recurrenceSeriesId ?: t.id) !in concreteSeries &&
                Recurrence.occursOnDate(t.dateKey, rule, selectedKey, today)
        }.sortedWith(TaskSort.tasksAscending)
    }

    val primary = sortWithCompletionHold(if (inboxHome) inboxTasks else dayTasks, celebrating)
    val remaining = primary.count { !it.completed } + projected.size
    val pinned = state.notes.filter { it.pinned }
    val selectedTask = state.tasks.firstOrNull { it.id == state.selectedTaskId }
    val dayMeta = DateLabels.dayMeta(selectedKey, today)
    val listHeading = if (inboxHome) "Captured items" else "Tasks"

    val greeting: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                if (inboxHome) "Capture first, sort later." else "Overview",
                style = headingStyle(Buh.shapes.headingSize, Buh.colors.text900),
                maxLines = 1,
            )
            Spacer(Modifier.weight(1f))
            if (selectedKey != state.todayKey) {
                Chip("Today", ChipTone.AccentSoft, { actions.onSelectDate(state.todayKey) }, weight = FontWeight.SemiBold,
                    padding = PaddingValues(horizontal = 8.dp, vertical = 2.dp))
                Spacer(Modifier.width(6.dp))
            }
            Text(dayMeta.compactLabel, style = bodyStyle(12.5f, Buh.colors.text400, FontWeight.Medium, tabular = true))
        }
    }

    val taskSection: @Composable () -> Unit = {
        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionHeader(listHeading, "$remaining remaining")
            val rows: List<Pair<TaskItem, Boolean>> = primary.map { it to false } + projected.map { it to true }
            RowsCard(rows, empty = { CardEmpty("No tasks scheduled for ${dayMeta.short}.") }) { (t, isProjected) ->
                TaskRow(
                    task = t,
                    selected = !isProjected && t.id == state.selectedTaskId,
                    celebrating = !isProjected && t.id in celebrating,
                    timeFormat = timeFormat,
                    today = today,
                    onToggle = { tasks.onToggle(t.id) },
                    onOpen = { tasks.onSelect(t.id) },
                    projected = isProjected,
                    displayDateKey = if (isProjected) selectedKey else t.dateKey,
                )
            }
        }
    }

    val pinnedSection: @Composable () -> Unit = {
        if (!inboxHome && pinned.isNotEmpty()) {
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                SectionHeader("Pinned notes", "${pinned.size} pinned")
                RowsCard(pinned, empty = {}) { note -> PinnedNoteRow(note) { actions.onOpenNote(note.id) } }
            }
        }
    }

    val calendar: @Composable () -> Unit = {
        CalendarSection(state, today, actions)
    }
    val schedule: @Composable () -> Unit = {
        ScheduleSection(state, dayEvents, timeFormat, actions)
    }

    if (inner) {
        val gap = if (state.settings.hingeAwareSplit) 24.dp else 16.dp
        Column(Modifier.fillMaxSize().padding(start = 16.dp, end = 16.dp, top = 10.dp, bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            greeting()
            Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(gap)) {
                Column(
                    Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    calendar()
                    schedule()
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    if (selectedTask != null) {
                        TaskDetailPane(
                            task = selectedTask,
                            taskLists = state.taskLists,
                            timeFormat = timeFormat,
                            today = today,
                            onToggle = { tasks.onToggle(selectedTask.id) },
                            onUpdate = tasks.onUpdate,
                            onDelete = { tasks.onDelete(selectedTask.id) },
                            onClose = { tasks.onSelect(null) },
                        )
                    } else {
                        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            taskSection()
                            pinnedSection()
                        }
                    }
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState())
                    .padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                greeting()
                calendar()
                schedule()
                taskSection()
                pinnedSection()
            }
            TaskDetailSheet(task = selectedTask, onClose = { tasks.onSelect(null) }) { t ->
                TaskDetailPane(
                    task = t,
                    taskLists = state.taskLists,
                    timeFormat = timeFormat,
                    today = today,
                    onToggle = { tasks.onToggle(t.id) },
                    onUpdate = tasks.onUpdate,
                    onDelete = { tasks.onDelete(t.id) },
                    onClose = { tasks.onSelect(null) },
                    framed = false,
                )
            }
        }
    }
}

@Composable
private fun PinnedNoteRow(note: NoteItem, onOpen: () -> Unit) {
    val c = Buh.colors
    Row(
        Modifier.fillMaxWidth().plainClickable(onClick = onOpen).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            EllipsisText(note.title, bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
            EllipsisText("${note.folder} · ${note.updatedAt}", bodyStyle(12.5f, c.text500, leading = Leading.TIGHT).let { it }, Modifier.padding(top = 2.dp))
        }
        Icon(Lucide.ChevronRight, null, Modifier.size(16.dp), tint = c.text300)
    }
}

// ---- Calendar ---------------------------------------------------------------------------

private data class DayIndicators(val hasEvent: Boolean, val hasTask: Boolean)

private fun indicatorsFor(keys: Collection<String>, state: UiState, today: LocalDate): Map<String, DayIndicators> {
    val keySet = keys.toSet()
    val hasTask = mutableSetOf<String>()
    val recurring = mutableListOf<TaskItem>()
    for (t in state.tasks) {
        if (t.isInbox || t.dateKey.isEmpty()) continue
        if (t.dateKey in keySet) hasTask.add(t.dateKey)
        if (!t.completed && t.recurrence != null) recurring.add(t)
    }
    val out = mutableMapOf<String, DayIndicators>()
    for (k in keySet) {
        val ev = state.events.any { Recurrence.eventOccursOnDate(it, k, today) }
        var task = k in hasTask
        if (!task) {
            task = recurring.any { rt -> rt.dateKey < k && Recurrence.occursOnDate(rt.dateKey, rt.recurrence, k, today) }
        }
        out[k] = DayIndicators(ev, task)
    }
    return out
}

@Composable
private fun DayBlips(info: DayIndicators?, active: Boolean, isToday: Boolean, activeColor: Color) {
    val c = Buh.colors
    Box(Modifier.padding(top = 2.dp).height(6.dp), contentAlignment = Alignment.Center) {
        if (isToday || active) {
            Bar(if (active) activeColor else c.accent)
        } else {
            Row(horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                if (info?.hasEvent == true) Dot(if (c.isDark) Color.White else Color.Black)
                if (info?.hasTask == true) Dot(c.accent)
            }
        }
    }
}

@Composable
private fun CalendarSection(state: UiState, today: LocalDate, actions: OverviewActions) {
    val c = Buh.colors
    val selectedKey = state.selectedDateKey
    val selected = DateKeys.parse(selectedKey, today)
    var viewYear by rememberSaveable(selectedKey) { mutableIntStateOf(selected.year) }
    var viewMonth by rememberSaveable(selectedKey) { mutableIntStateOf(selected.monthValue) }
    var slideDir by remember { mutableIntStateOf(1) }
    val density = androidx.compose.ui.platform.LocalDensity.current

    val stepWeek = { delta: Int ->
        slideDir = if (delta >= 0) 1 else -1
        actions.onSelectDate(DateLabels.targetDateForWeekStep(selectedKey, delta, today))
    }
    val stepMonth = { delta: Int ->
        slideDir = if (delta >= 0) 1 else -1
        val next = LocalDate.of(viewYear, viewMonth, 1).plusMonths(delta.toLong())
        viewYear = next.year
        viewMonth = next.monthValue
    }

    // Swipe thresholds from HomeScreen.tsx: week ±30, month ±34, pull-down 22, swipe-up -22.
    val gestures = Modifier.pointerInput(selectedKey, state.calendarExpanded, viewYear, viewMonth) {
        var dx = 0f
        var dy = 0f
        detectDragGestures(
            onDragStart = { dx = 0f; dy = 0f },
            onDrag = { change, amount -> change.consume(); dx += amount.x; dy += amount.y },
            onDragEnd = {
                val dxDp = dx / density.density
                val dyDp = dy / density.density
                if (!state.calendarExpanded) {
                    if (abs(dxDp) >= 30 && abs(dxDp) > abs(dyDp)) stepWeek(if (dxDp < 0) 1 else -1)
                    else if (dyDp >= 22) actions.onSetCalendarExpanded(true)
                } else {
                    if (abs(dxDp) >= 34 && abs(dxDp) > abs(dyDp)) stepMonth(if (dxDp < 0) 1 else -1)
                    else if (dyDp <= -22) actions.onSetCalendarExpanded(false)
                }
            },
        )
    }

    Column(gestures) {
        if (!state.calendarExpanded) {
            val slidePx = with(density) { 20.dp.roundToPx() }
            AnimatedContent(
                targetState = DateKeys.mondayKey(selectedKey, today),
                transitionSpec = {
                    (slideInHorizontally(tween(180)) { slidePx * slideDir } + fadeIn(tween(180))) togetherWith fadeOut(tween(90))
                },
                label = "week",
            ) { mondayKey ->
                val week = DateLabels.weekDaysFor(mondayKey, today)
                val indicators = indicatorsFor(week.map { it.dateKey }, state, today)
                Row(Modifier.fillMaxWidth().padding(top = 2.dp, start = 2.dp, end = 2.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for (day in week) {
                        val active = day.dateKey == selectedKey
                        val isToday = day.dateKey == state.todayKey
                        val shape = Buh.shapes.button
                        val bg = when { active -> c.accent; isToday -> c.accentSoft; else -> c.subtle }
                        val fg = when { active -> c.accentFg; isToday -> c.accentText; else -> c.text700 }
                        var m = Modifier.weight(1f).clip(shape).background(bg)
                        if (!active && isToday) m = m.border(1.dp, c.accent, shape)
                        Column(
                            m.plainClickable { actions.onSelectDate(day.dateKey) }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            val labelColor = when { active -> fg.copy(alpha = 0.85f); isToday -> c.accentText; else -> c.text400 }
                            Text(if (isToday) "Today" else day.short, style = bodyStyle(11f, labelColor, FontWeight.Medium, Leading.NONE))
                            Text(day.dayNum, style = bodyStyle(14.5f, fg, FontWeight.SemiBold, Leading.TIGHT, tabular = true), modifier = Modifier.padding(top = 2.dp))
                            DayBlips(indicators[day.dateKey], active, isToday, fg)
                        }
                    }
                }
            }
            // Pull handle — tap or pull down for month view
            Box(
                Modifier.fillMaxWidth().plainClickable { actions.onSetCalendarExpanded(true) }.padding(vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.width(40.dp).height(4.dp).clip(CircleShape).background(c.text300))
            }
        } else {
            MonthView(state, today, viewYear, viewMonth, stepMonth, actions)
        }
    }
}

@Composable
private fun MonthView(state: UiState, today: LocalDate, year: Int, month: Int, stepMonth: (Int) -> Unit, actions: OverviewActions) {
    val c = Buh.colors
    val cells = DateLabels.monthGrid(year, month, today)
    val indicators = indicatorsFor(cells.mapNotNull { it?.dateKey }, state, today)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("${DateKeys.MONTH_NAMES[month - 1]} $year", style = bodyStyle(14f, c.text900, FontWeight.SemiBold))
            Spacer(Modifier.weight(1f))
            IconAction(Lucide.ChevronLeft, "Previous month", { stepMonth(-1) }, tint = c.text500)
            IconAction(Lucide.ChevronRight, "Next month", { stepMonth(1) }, tint = c.text500)
        }
        Row(Modifier.fillMaxWidth()) {
            for (wd in listOf("Mon", "Tue", "Wed", "Thu", "Fri", "Sat", "Sun")) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
                    Text(wd, style = bodyStyle(11f, c.text400, FontWeight.Medium))
                }
            }
        }
        for (week in cells.chunked(7)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                for (cell in week) {
                    if (cell == null) {
                        Spacer(Modifier.weight(1f))
                    } else {
                        val active = cell.dateKey == state.selectedDateKey
                        val isToday = cell.dateKey == state.todayKey
                        val shape = Buh.shapes.button
                        val bg = when { active -> c.accent; isToday -> c.accentSoft; else -> Color.Transparent }
                        val fg = when { active -> c.accentFg; isToday -> c.accentText; else -> c.text700 }
                        Column(
                            Modifier.weight(1f).clip(shape).background(bg).plainClickable { actions.onSelectDate(cell.dateKey) }.padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Text(cell.dayNum, style = bodyStyle(13f, fg, FontWeight.SemiBold, Leading.NONE, tabular = true))
                            DayBlips(indicators[cell.dateKey], active, isToday, fg)
                        }
                    }
                }
            }
        }
        Box(
            Modifier.fillMaxWidth().plainClickable { actions.onSetCalendarExpanded(false) }.padding(vertical = 6.dp),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.width(40.dp).height(4.dp).clip(CircleShape).background(c.text300))
        }
    }
}

// ---- Schedule -----------------------------------------------------------------------------

private val DURATION_PRESETS = listOf("15m" to 15, "30m" to 30, "1h" to 60, "2h" to 120, "3h" to 180, "12h" to 720, "24h" to 1440)

@Composable
private fun ScheduleSection(state: UiState, dayEvents: List<CalendarEvent>, timeFormat: TimeFormat, actions: OverviewActions) {
    val c = Buh.colors
    var showAdd by rememberSaveable { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(state.addBlockRequest) {
        if (state.addBlockRequest > 0) showAdd = true
    }
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Schedule", style = bodyStyle(13.5f, c.text700, FontWeight.SemiBold, Leading.TIGHT))
            Text("  · buh. Cloud", style = bodyStyle(12f, c.text400, leading = Leading.TIGHT), maxLines = 1)
            Spacer(Modifier.weight(1f))
            Chip("Block", ChipTone.AccentSoft, { showAdd = !showAdd }, size = 12.5f,
                padding = PaddingValues(horizontal = 10.dp, vertical = 4.dp), leadingIcon = Lucide.Plus)
        }
        if (showAdd) {
            AddBlockForm(state, timeFormat, onCancel = { showAdd = false }) { title, start, minutes, cal ->
                actions.onAddBlock(title, state.selectedDateKey, start, minutes, cal)
                showAdd = false
            }
        }
        RowsCard(dayEvents, empty = { CardEmpty("Open day — no scheduled blocks.", 13f) }) { ev ->
            EventRow(ev, timeFormat, actions)
        }
    }
}

@Composable
private fun EventRow(ev: CalendarEvent, timeFormat: TimeFormat, actions: OverviewActions) {
    val c = Buh.colors
    val end = ev.endDateKey
    val multiDay = end != null && end > ev.dateKey
    val start = TimeFormats.formatTimeDisplay(ev.startTime, timeFormat)
    val endLabel = TimeFormats.formatTimeDisplay(ev.endTime, timeFormat)
    val range = when {
        ev.startTime == FULL_DAY && multiDay -> "${DateLabels.formatDDMMM(ev.dateKey)} – ${DateLabels.formatDDMMM(end!!)}"
        ev.startTime == FULL_DAY -> "All day"
        multiDay -> "${DateLabels.formatDDMMM(ev.dateKey)} $start – ${DateLabels.formatDDMMM(end!!)} $endLabel"
        else -> "$start–$endLabel" + if (ev.durationMinutes > 0) " (${DateLabels.formatDurationLabel(ev.durationMinutes)})" else ""
    }
    Row(
        Modifier.fillMaxWidth().padding(start = 14.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val timeWidth = if (timeFormat == TimeFormat.H12 && ev.startTime != FULL_DAY) 64.dp else 44.dp
        EllipsisText(start, bodyStyle(12f, c.text500, tabular = true), Modifier.width(timeWidth))
        Spacer(Modifier.width(10.dp))
        Column(Modifier.weight(1f)) {
            EllipsisText(ev.title, bodyStyle(15f, c.text900, FontWeight.Medium, Leading.SNUG))
            val meta = buildString {
                append(range)
                append(" · ")
                append(ev.calendarName)
                val rule = ev.recurrence
                if (rule != null) append(" · ").append(Recurrence.formatLabel(rule, compact = true))
                else if (ev.recurringEventId != null) append(" · Repeats")
            }
            EllipsisText(meta, bodyStyle(12f, c.text500, leading = Leading.TIGHT, tabular = true), Modifier.padding(top = 2.dp))
        }
        IconAction(Lucide.CalendarPlus, "Convert ${ev.title} to task", { actions.onConvertEvent(ev) }, tint = c.text400, iconSize = 18.dp)
        IconAction(Lucide.Trash2, "Delete ${ev.title}", { actions.onDeleteEvent(ev.id) }, tint = c.text400)
    }
}

@Composable
private fun AddBlockForm(
    state: UiState,
    timeFormat: TimeFormat,
    onCancel: () -> Unit,
    onSave: (title: String, start24: String, minutes: Int, calendar: String) -> Unit,
) {
    val c = Buh.colors
    val context = LocalContext.current
    var title by rememberSaveable { mutableStateOf("") }
    val nextHour = LocalTime.now().plusHours(1).withMinute(0)
    var start by rememberSaveable { mutableStateOf("%02d:00".format(java.util.Locale.ROOT, nextHour.hour)) }
    var minutes by rememberSaveable { mutableIntStateOf(60) }
    var calendar by rememberSaveable { mutableStateOf(state.taskLists.firstOrNull() ?: "Personal") }

    Column(
        Modifier.fillMaxWidth().clip(Buh.shapes.card).background(c.card).border(1.dp, c.cardBorder, Buh.shapes.card).padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.fillMaxWidth().clip(Buh.shapes.button).background(c.subtle).padding(horizontal = 10.dp, vertical = 8.dp)) {
            if (title.isEmpty()) Text("Block title", style = bodyStyle(14f, c.text400))
            BasicTextField(
                title, { title = it }, singleLine = true, cursorBrush = SolidColor(c.accentText),
                textStyle = bodyStyle(14f, c.text900), modifier = Modifier.fillMaxWidth(),
            )
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Starts", style = bodyStyle(12f, c.text500, FontWeight.Medium))
            Box(
                Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable {
                    val t = LocalTime.parse(start)
                    TimePickerDialog(context, { _, h, m -> start = "%02d:%02d".format(java.util.Locale.ROOT, h, m) }, t.hour, t.minute, timeFormat == TimeFormat.H24).show()
                }.padding(horizontal = 8.dp, vertical = 6.dp),
            ) {
                Text(TimeFormats.formatTimeDisplay(start, timeFormat), style = bodyStyle(12.5f, c.text900, family = BuhFonts.mono, tabular = true))
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((label, m) in DURATION_PRESETS) {
                Chip(label, if (minutes == m) ChipTone.Accent else ChipTone.Subtle, { minutes = m }, tabular = true)
            }
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            for (list in state.taskLists) {
                Chip(list, if (calendar == list) ChipTone.AccentSoftBordered else ChipTone.Subtle, { calendar = list })
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Spacer(Modifier.weight(1f))
            Chip("Cancel", ChipTone.Subtle, onCancel, size = 13f, padding = PaddingValues(horizontal = 10.dp, vertical = 6.dp))
            Spacer(Modifier.width(8.dp))
            Chip(
                "Add block",
                ChipTone.Accent,
                { if (title.isNotBlank()) onSave(title, start, minutes, calendar) },
                size = 13f,
                padding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}
