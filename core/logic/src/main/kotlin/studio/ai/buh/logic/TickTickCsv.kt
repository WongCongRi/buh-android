package studio.ai.buh.logic

import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TaskPriority

/**
 * SettingsScreen.tsx csvPreview: the TickTick import format ("buh-ticktick-export.csv").
 * Priority High 5 / Normal 3 / Low 1; Status 2 = completed, 0 = open. Due date is the 'YYYY-MM-DD' day.
 */
object TickTickCsv {
    const val HEADER = "Folder Name,Title,Priority,Due Date,Status"
    const val FILE_NAME = "buh-ticktick-export.csv"

    private fun quote(s: String) = "\"" + s.replace("\"", "\"\"") + "\""

    fun build(tasks: List<TaskItem>): String = buildList {
        add(HEADER)
        for (t in tasks) {
            val priority = when (t.priority) {
                TaskPriority.High -> 5
                TaskPriority.Normal -> 3
                TaskPriority.Low -> 1
            }
            add("${quote(t.category)},${quote(t.title)},$priority,${t.dateKey},${if (t.completed) 2 else 0}")
        }
    }.joinToString("\n")
}
