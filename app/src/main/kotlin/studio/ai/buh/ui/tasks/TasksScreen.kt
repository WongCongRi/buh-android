@file:OptIn(ExperimentalLayoutApi::class)

package studio.ai.buh.ui.tasks

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import studio.ai.buh.model.INBOX
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Chip
import studio.ai.buh.ui.components.ChipTone
import studio.ai.buh.ui.components.RowsCard
import studio.ai.buh.ui.components.TaskRow
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.components.rememberCelebratingIds
import studio.ai.buh.ui.components.searchHighlight
import studio.ai.buh.ui.components.sortWithCompletionHold
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle
import studio.ai.buh.ui.theme.headingStyle
import java.time.LocalDate

enum class TaskFilter(val label: String) { All("All"), Today("Today"), Inbox("Inbox"), High("Priority"), Done("Done") }

class TaskActions(
    val onSelect: (String?) -> Unit,
    val onToggle: (String) -> Unit,
    val onUpdate: (TaskItem) -> Unit,
    val onDelete: (String) -> Unit,
    val onSendToGoogle: (String) -> Unit = {},
)

/** "Send to Google Tasks" is offered on buh. tasks once Google Tasks is connected. */
fun sendToGoogleAction(state: UiState, task: TaskItem, actions: TaskActions): (() -> Unit)? =
    if (state.google.connected && state.settings.googleTasksSync && task.source != studio.ai.buh.model.ItemSource.Google) {
        { actions.onSendToGoogle(task.id) }
    } else {
        null
    }

/** TasksScreen.tsx */
@Composable
fun TasksScreen(state: UiState, inner: Boolean, today: LocalDate, actions: TaskActions) {
    var filter by rememberSaveable { mutableStateOf(TaskFilter.All) }
    var listFilter by rememberSaveable { mutableStateOf<String?>(null) }
    // A task opened from search but hidden by the current filter: switch back to All so it shows.
    androidx.compose.runtime.LaunchedEffect(state.highlightId) {
        val hit = state.highlightId?.let { id -> state.visibleTasks.firstOrNull { it.id == id } } ?: return@LaunchedEffect
        val shown = (listFilter == null || hit.category == listFilter) && when (filter) {
            TaskFilter.Today -> !hit.isInbox && hit.dateKey == state.todayKey
            TaskFilter.Inbox -> hit.isInbox
            TaskFilter.High -> hit.priority == TaskPriority.High
            TaskFilter.Done -> hit.completed
            TaskFilter.All -> true
        }
        if (!shown) {
            filter = TaskFilter.All
            listFilter = null
        }
    }
    val celebrating = rememberCelebratingIds(state.tasks)
    val timeFormat = state.settings.timeFormat ?: studio.ai.buh.model.TimeFormat.H24

    val filtered = sortWithCompletionHold(
        state.visibleTasks.filter { t ->
            if (listFilter != null && t.category != listFilter) return@filter false
            when (filter) {
                TaskFilter.Today -> !t.isInbox && t.dateKey == state.todayKey
                TaskFilter.Inbox -> t.isInbox
                TaskFilter.High -> t.priority == TaskPriority.High
                TaskFilter.Done -> t.completed
                TaskFilter.All -> true
            }
        },
        celebrating,
    )

    val selectedTask = state.tasks.firstOrNull { it.id == state.selectedTaskId }
        ?: if (inner) filtered.firstOrNull() else null

    val list: @Composable () -> Unit = {
        TaskListColumn(
            state = state,
            inner = inner,
            filter = filter,
            onFilter = { filter = it },
            listFilter = listFilter,
            onListFilter = { listFilter = it },
            tasks = filtered,
            selectedId = selectedTask?.id,
            celebrating = celebrating,
            today = today,
            actions = actions,
        )
    }

    if (inner) {
        val gap = if (state.settings.hingeAwareSplit) 20.dp else 12.dp
        studio.ai.buh.ui.shell.HingeSplitRow(
            state.settings.hingeAwareSplit, gap, Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 8.dp),
            left = { Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) { list() } },
        ) {
            Box(Modifier.fillMaxSize()) {
                if (selectedTask != null) {
                    TaskDetailPane(
                        task = selectedTask,
                        taskLists = state.taskLists,
                        timeFormat = timeFormat,
                        today = today,
                        onToggle = { actions.onToggle(selectedTask.id) },
                        onUpdate = actions.onUpdate,
                        onDelete = { actions.onDelete(selectedTask.id) },
                        onClose = null,
                        onSendToGoogle = sendToGoogleAction(state, selectedTask, actions),
                    )
                }
            }
        }
    } else {
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(start = 14.dp, end = 14.dp, top = 10.dp, bottom = 96.dp)) { list() }
            TaskDetailSheet(task = if (state.selectedTaskId != null) selectedTask else null, onClose = { actions.onSelect(null) }) { t ->
                TaskDetailPane(
                    task = t,
                    taskLists = state.taskLists,
                    timeFormat = timeFormat,
                    today = today,
                    onToggle = { actions.onToggle(t.id) },
                    onUpdate = actions.onUpdate,
                    onDelete = { actions.onDelete(t.id) },
                    onClose = { actions.onSelect(null) },
                    framed = false,
                    onSendToGoogle = sendToGoogleAction(state, t, actions),
                )
            }
        }
    }
}

@Composable
private fun TaskListColumn(
    state: UiState,
    inner: Boolean,
    filter: TaskFilter,
    onFilter: (TaskFilter) -> Unit,
    listFilter: String?,
    onListFilter: (String?) -> Unit,
    tasks: List<TaskItem>,
    selectedId: String?,
    celebrating: Set<String>,
    today: LocalDate,
    actions: TaskActions,
) {
    val c = Buh.colors
    val timeFormat = state.settings.timeFormat ?: studio.ai.buh.model.TimeFormat.H24
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Tasks", style = headingStyle(Buh.shapes.headingSize, c.text900))
            Spacer(Modifier.weight(1f))
            ListDropdown(
                options = (state.taskLists + INBOX).distinct(),
                selected = listFilter,
                onSelect = onListFilter,
            )
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            val chips: @Composable () -> Unit = {
                for (f in TaskFilter.entries) {
                    Chip(
                        f.label,
                        if (filter == f) ChipTone.Accent else ChipTone.Subtle,
                        { onFilter(f) },
                        size = if (inner) 12.5f else 13f,
                        padding = if (inner) PaddingValues(horizontal = 10.dp, vertical = 4.dp) else PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
            if (inner) {
                FlowRow(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
            } else {
                Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) { chips() }
            }
            Spacer(Modifier.size(8.dp))
            Text("${tasks.size}", style = bodyStyle(12f, c.text400, tabular = true))
        }

        RowsCard(
            items = tasks,
            empty = {
                Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("No tasks match this view", style = bodyStyle(14.5f, c.text700, FontWeight.Medium), textAlign = TextAlign.Center)
                    Text("Try another filter or add a new task.", style = bodyStyle(13f, c.text400), textAlign = TextAlign.Center)
                }
            },
        ) { task ->
            Box(Modifier.searchHighlight(task.id == state.highlightId)) {
                TaskRow(
                    task = task,
                    selected = task.id == selectedId,
                    celebrating = task.id in celebrating,
                    timeFormat = timeFormat,
                    today = today,
                    onToggle = { actions.onToggle(task.id) },
                    onOpen = { actions.onSelect(task.id) },
                )
            }
        }
    }
}

@Composable
fun ListDropdown(options: List<String>, selected: String?, onSelect: (String?) -> Unit, allLabel: String = "All lists") {
    val c = Buh.colors
    var open by rememberSaveable { mutableStateOf(false) }
    Box {
        Row(
            Modifier.widthIn(max = 140.dp).clip(Buh.shapes.button).background(c.subtle).plainClickable { open = true }
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Text(selected ?: allLabel, style = bodyStyle(13f, c.text700, FontWeight.Medium, Leading.TIGHT), maxLines = 1, modifier = Modifier.weight(1f, fill = false))
            Icon(Lucide.ChevronDown, null, Modifier.size(14.dp), tint = c.text700)
        }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(text = { Text(allLabel, style = bodyStyle(14f, c.text900)) }, onClick = { onSelect(null); open = false })
            for (o in options) {
                DropdownMenuItem(text = { Text(o, style = bodyStyle(14f, c.text900)) }, onClick = { onSelect(o); open = false })
            }
        }
    }
}
