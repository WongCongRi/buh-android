package studio.ai.buh.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.exclude
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.imeAnimationTarget
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import studio.ai.buh.logic.DateKeys
import studio.ai.buh.model.DefaultHome
import studio.ai.buh.model.NavMode
import studio.ai.buh.model.QuickCaptureMode
import studio.ai.buh.model.ScreenId
import studio.ai.buh.state.BuhViewModel
import studio.ai.buh.state.UiState
import studio.ai.buh.ui.components.Hairline
import studio.ai.buh.ui.components.VerticalHairline
import studio.ai.buh.ui.components.plainClickable
import studio.ai.buh.ui.icons.Lucide
import studio.ai.buh.ui.overview.OverviewActions
import studio.ai.buh.ui.overview.OverviewScreen
import studio.ai.buh.ui.lookup.LookupScreen
import studio.ai.buh.ui.notes.NoteActions
import studio.ai.buh.ui.notes.NotesScreen
import studio.ai.buh.ui.screens.SettingsScreen
import studio.ai.buh.ui.tasks.TaskActions
import studio.ai.buh.ui.tasks.TasksScreen
import studio.ai.buh.ui.theme.Buh
import studio.ai.buh.ui.theme.BuhFonts
import studio.ai.buh.ui.theme.Leading
import studio.ai.buh.ui.theme.bodyStyle

/** INNER_POSTURE_BREAKPOINT (src/App.tsx:462): >= 560dp wide uses the unfolded two-pane layout. */
const val INNER_BREAKPOINT_DP = 560

private data class Tab(val id: String, val screen: ScreenId?, val label: String, val icon: ImageVector, val iconLarge: Boolean = false)

@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun AppShell(state: UiState, vm: BuhViewModel, onExit: () -> Unit) {
    val c = Buh.colors
    val inner = LocalConfiguration.current.screenWidthDp >= INNER_BREAKPOINT_DP
    val today = remember(state.todayKey) { DateKeys.parse(state.todayKey) }
    // The keyboard's final height, not its animated one: the layout resizes once when the keyboard opens
    // (and the bottom bar hides in that same frame) instead of every frame, so scroll positions don't jump.
    val imeTarget = WindowInsets.imeAnimationTarget
    val imeVisible = imeTarget.getBottom(LocalDensity.current) > 0
    var moreOpen by rememberSaveable { mutableStateOf(false) }

    BackHandler {
        when {
            moreOpen -> moreOpen = false
            vm.handleBack(inner) -> Unit
            vm.onUnhandledBack() -> onExit()
        }
    }

    val taskActions = remember(vm) { TaskActions(vm::selectTask, vm::toggleTask, vm::updateTask, vm::deleteTask, vm::sendTaskToGoogle) }
    val overviewActions = remember(vm) {
        OverviewActions(
            onSelectDate = vm::setSelectedDate,
            onSetCalendarExpanded = vm::setCalendarExpanded,
            onAddBlock = { title, dateKey, start, minutes, cal -> vm.addBlock(title, dateKey, start, minutes, cal, null) },
            onDeleteEvent = vm::deleteEvent,
            onUpdateEvent = vm::updateEvent,
            onConvertEvent = vm::convertEventToTask,
            onOpenNote = { vm.openNote(it, returnTo = ScreenId.Home) },
        )
    }
    val noteActions = remember(vm) {
        NoteActions(
            onCreate = vm::createNote,
            onOpen = { vm.openNote(it, returnTo = null) },
            onUpdate = vm::updateNote,
            onDelete = vm::deleteNote,
            onBack = vm::closeNoteEditor,
            onToggleFolder = vm::toggleFolderCollapsed,
            onShiftMode = vm::setNoteShiftMode,
            onReorder = vm::reorderNote,
            onFocusTitleConsumed = vm::consumeFocusTitle,
        )
    }

    val inboxHome = state.decisions.defaultHome == DefaultHome.Inbox
    val homeTab = Tab("home", ScreenId.Home, if (inboxHome) "Inbox" else "Overview", if (inboxHome) Lucide.Inbox else Lucide.LayoutDashboard)
    val lookupTab = Tab("agent", ScreenId.Agent, "Lookup", Lucide.CircleHelp, iconLarge = true)
    val tabs = if (state.decisions.navMode == NavMode.Five) {
        listOf(
            homeTab,
            Tab("tasks", ScreenId.Tasks, "Tasks", Lucide.SquareCheckBig),
            lookupTab,
            Tab("notes", ScreenId.Notes, "Notes", Lucide.FileText),
            Tab("settings", ScreenId.Settings, "Settings", Lucide.Settings),
        )
    } else {
        listOf(homeTab, lookupTab, Tab("notes", ScreenId.Notes, "Notes", Lucide.FileText), Tab("more", null, "More", Lucide.LayoutDashboard))
    }
    fun isActive(tab: Tab): Boolean =
        tab.screen == state.activeScreen ||
            (tab.id == "more" && (state.activeScreen == ScreenId.Tasks || state.activeScreen == ScreenId.Settings))
    fun onTab(tab: Tab) {
        if (tab.screen != null) {
            moreOpen = false
            vm.selectScreen(tab.screen)
        } else {
            vm.setQuickAddOpen(false)
            moreOpen = !moreOpen
        }
    }

    val quick = state.decisions.quickCapture
    val showFab = quick == QuickCaptureMode.Fab || quick == QuickCaptureMode.Both
    val showBar = quick == QuickCaptureMode.Bar || quick == QuickCaptureMode.Both
    val coverSheetOpen = state.selectedTaskId != null && (state.activeScreen == ScreenId.Home || state.activeScreen == ScreenId.Tasks)
    val coverNoteEditing = state.activeScreen == ScreenId.Notes && state.noteEditing
    val showFloatingFab = showFab && !inner && state.activeScreen != ScreenId.Agent && !coverSheetOpen && !coverNoteEditing

    Box(Modifier.fillMaxSize().background(c.surface).windowInsetsPadding(WindowInsets.safeDrawing.exclude(WindowInsets.ime).union(imeTarget))) {
        Column(Modifier.fillMaxSize()) {
            // App brand bar
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    "buh.",
                    style = bodyStyle(19f, c.text900, FontWeight.Bold, Leading.TIGHT, family = BuhFonts.display).copy(letterSpacing = (-0.025).em),
                )
                Spacer(Modifier.weight(1f))
                Box(
                    Modifier.clip(Buh.shapes.button).background(c.subtle).plainClickable { vm.setSearchOpen(true) }.padding(8.dp),
                ) { Icon(Lucide.Search, "Search tasks and notes", Modifier.size(18.dp), tint = c.text600) }
            }
            Hairline()
            BannerSlot(state, vm)
            if (showBar) QuickCaptureBar(state, vm)

            Row(Modifier.weight(1f).fillMaxWidth()) {
                if (inner) {
                    Column(
                        Modifier.width(66.dp).fillMaxHeight().padding(vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        for (tab in tabs) RailItem(tab, isActive(tab)) { onTab(tab) }
                        Spacer(Modifier.weight(1f))
                        if (showFab) {
                            Box(
                                Modifier.size(40.dp).shadow(4.dp, CircleShape).clip(CircleShape).background(c.accent)
                                    .plainClickable { vm.setQuickAddOpen(true) },
                                contentAlignment = Alignment.Center,
                            ) { Icon(Lucide.Plus, "Quick add task", Modifier.size(20.dp), tint = c.accentFg) }
                        }
                    }
                    VerticalHairline(Modifier.fillMaxHeight())
                }
                Box(Modifier.weight(1f).fillMaxHeight()) {
                    when (state.activeScreen) {
                        ScreenId.Home -> OverviewScreen(state, inner, today, taskActions, overviewActions)
                        ScreenId.Tasks -> TasksScreen(state, inner, today, taskActions)
                        ScreenId.Agent -> LookupScreen(state, inner, vm)
                        ScreenId.Notes -> NotesScreen(state, inner, noteActions)
                        ScreenId.Settings -> SettingsScreen(state, inner, vm)
                    }
                    if (showFloatingFab) {
                        Box(
                            Modifier.align(Alignment.BottomEnd).padding(16.dp).size(52.dp).shadow(8.dp, CircleShape)
                                .clip(CircleShape).background(c.accent).plainClickable { vm.setQuickAddOpen(true) },
                            contentAlignment = Alignment.Center,
                        ) { Icon(Lucide.Plus, "Quick add task", Modifier.size(24.dp), tint = c.accentFg) }
                    }
                }
            }

            if (!inner && !imeVisible) {
                Hairline()
                Row(Modifier.fillMaxWidth().height(58.dp).background(c.surface).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    for (tab in tabs) BottomItem(tab, isActive(tab), Modifier.weight(1f)) { onTab(tab) }
                }
            }
        }

        MoreDrawer(open = moreOpen, openTaskCount = state.tasks.count { !it.completed }, onClose = { moreOpen = false }) { screen ->
            moreOpen = false
            vm.selectScreen(screen)
        }
        QuickAddSheet(state, inner, vm)
        SearchOverlay(state, vm)
        GoogleDeleteDialog(state, vm)
        ReminderAlertCards(state, vm, Modifier.align(Alignment.TopCenter).padding(top = 56.dp))
        ToastHost(state.toast, bottomOffset = if (inner) 16.dp else 70.dp, onUndo = if (state.toastUndo) vm::undoToast else null)
    }
}

@Composable
private fun RailItem(tab: Tab, active: Boolean, onClick: () -> Unit) {
    val c = Buh.colors
    val fg = if (active) c.accentText else c.text500
    Column(
        Modifier.width(54.dp).clip(Buh.shapes.button).background(if (active) c.accentSoft else androidx.compose.ui.graphics.Color.Transparent)
            .plainClickable(onClick = onClick).padding(vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        if (tab.iconLarge) {
            // Same colour as the other tabs; as tall as their icon (19dp) + gap (2dp) + label line (~12dp).
            val h = 33f
            Icon(studio.ai.buh.ui.icons.BuhMark, tab.label, Modifier.size((h * studio.ai.buh.ui.icons.BUH_MARK_ASPECT).dp, h.dp), tint = fg)
        } else {
            Icon(tab.icon, tab.label, Modifier.size(19.dp), tint = fg)
            Text(tab.label, style = bodyStyle(10f, fg, FontWeight.Medium, Leading.TIGHT), maxLines = 1)
        }
    }
}

@Composable
private fun BottomItem(tab: Tab, active: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val c = Buh.colors
    val fg = if (active) c.accentText else c.text400
    Column(
        modifier.fillMaxHeight().plainClickable(onClick = onClick).padding(vertical = 6.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        if (tab.iconLarge) {
            // Same colour as the other tabs; as tall as their icon (22dp) + gap (4dp) + label line (~11dp).
            val h = 37f
            Icon(studio.ai.buh.ui.icons.BuhMark, tab.label, Modifier.size((h * studio.ai.buh.ui.icons.BUH_MARK_ASPECT).dp, h.dp), tint = fg)
        } else {
            Icon(tab.icon, tab.label, Modifier.size(22.dp), tint = fg)
            Text(tab.label, style = bodyStyle(11f, fg, FontWeight.Medium, Leading.NONE), maxLines = 1, modifier = Modifier.padding(top = 4.dp))
        }
    }
}
