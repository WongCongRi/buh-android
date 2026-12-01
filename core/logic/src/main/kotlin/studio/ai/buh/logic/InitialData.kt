package studio.ai.buh.logic

import studio.ai.buh.model.AppSettings
import studio.ai.buh.model.DesignDecisions

/** Port of src/data/initialData.ts — a fresh install starts with no tasks, events or notes. */
object InitialData {
    val DECISIONS = DesignDecisions()
    val RECENT_COLORS = listOf("#C7DFF1")
    val LISTS = listOf("Work", "Projects", "Personal")
    val NOTE_FOLDERS = listOf("Work", "Projects", "Personal")
    val SETTINGS = AppSettings()
}
