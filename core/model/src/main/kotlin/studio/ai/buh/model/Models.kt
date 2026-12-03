package studio.ai.buh.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/*
 * 1:1 mirror of src/types/taskflow.ts in the buh. web app.
 * Field names and serialized values are identical so Firestore docs written by
 * either app can be read by the other. Do not rename fields.
 */

const val NO_TIME_SET = "No time set"
const val FULL_DAY = "Full"
const val INBOX = "Inbox"

@Serializable
enum class VisualStyle {
    @SerialName("minimal") Minimal,
    @SerialName("samsung") Samsung,
    @SerialName("professional") Professional,
}

@Serializable
enum class NavMode {
    @SerialName("five") Five,
    @SerialName("four") Four,
}

@Serializable
enum class QuickCaptureMode {
    @SerialName("fab") Fab,
    @SerialName("bar") Bar,
    @SerialName("both") Both,
}

@Serializable
enum class DefaultHome {
    @SerialName("today") Today,
    @SerialName("inbox") Inbox,
    @SerialName("dashboard") Dashboard,
}

@Serializable
enum class ScreenId {
    @SerialName("home") Home,
    @SerialName("tasks") Tasks,
    @SerialName("agent") Agent,
    @SerialName("notes") Notes,
    @SerialName("settings") Settings,
}

@Serializable
enum class TaskPriority { High, Normal, Low }

@Serializable
enum class ItemSource {
    @SerialName("local") Local,
    @SerialName("google") Google,
}

@Serializable
data class SubTask(
    val id: String,
    val title: String,
    val done: Boolean,
)

@Serializable
enum class ReminderMode {
    @SerialName("relative") Relative,
    @SerialName("exact") Exact,
}

@Serializable
data class TaskReminder(
    val id: String,
    val mode: ReminderMode,
    val offsetMinutes: Int? = null,
    /** 'YYYY-MM-DD' (exact reminders) */
    val dateKey: String? = null,
    /** 'HH:MM' (exact reminders) */
    val time24: String? = null,
    /** epoch ms */
    val firedAt: Long? = null,
)

@Serializable
enum class RecurrenceFrequency {
    @SerialName("daily") Daily,
    @SerialName("weekly") Weekly,
    @SerialName("monthly") Monthly,
    @SerialName("yearly") Yearly,
}

@Serializable
data class RecurrenceRule(
    val frequency: RecurrenceFrequency,
    /** >= 1 */
    val interval: Int = 1,
    /** 0=Sun..6=Sat (weekly only) */
    val daysOfWeek: List<Int>? = null,
    /** optional inclusive 'YYYY-MM-DD' */
    val endDateKey: String? = null,
)

@Serializable
data class TaskItem(
    val id: String,
    val title: String,
    /** "07:15 AM" | "No time set" | "Full" (stored 12h form, display uses TimeFormat) */
    val timeLabel: String = NO_TIME_SET,
    /** 'YYYY-MM-DD' or '' */
    val dateKey: String = "",
    val category: String,
    val priority: TaskPriority = TaskPriority.Normal,
    val completed: Boolean = false,
    /** ISO timestamp */
    val completedAt: String? = null,
    val isInbox: Boolean = false,
    val notes: String = "",
    val subtasks: List<SubTask> = emptyList(),
    val reminders: List<TaskReminder>? = null,
    val recurrence: RecurrenceRule? = null,
    val recurrenceSeriesId: String? = null,
    val source: ItemSource? = null,
    val googleTaskId: String? = null,
    val googleTaskListId: String? = null,
    val googleTaskListTitle: String? = null,
)

@Serializable
data class CalendarEvent(
    val id: String,
    val title: String,
    val dateKey: String,
    val endDateKey: String? = null,
    /** 'HH:MM' or 'Full' */
    val startTime: String,
    /** 'HH:MM' or 'Full' */
    val endTime: String,
    val durationMinutes: Int,
    val calendarName: String,
    val location: String? = null,
    val linkedTaskId: String? = null,
    val recurrence: RecurrenceRule? = null,
    val recurringEventId: String? = null,
    val source: ItemSource? = null,
    val googleEventId: String? = null,
    val htmlLink: String? = null,
)

@Serializable
enum class NoteBlockType {
    @SerialName("heading") Heading,
    @SerialName("paragraph") Paragraph,
    @SerialName("checklist") Checklist,
    @SerialName("bullet") Bullet,
}

@Serializable
data class NoteBlock(
    val id: String,
    val type: NoteBlockType,
    val text: String,
    val checked: Boolean? = null,
)

@Serializable
data class NoteItem(
    val id: String,
    val title: String,
    val folder: String,
    /** Display label (e.g. "Today, 09:42"), not a timestamp — same as the web app. */
    val updatedAt: String,
    val pinned: Boolean = false,
    val markdownEnabled: Boolean? = null,
    val sortOrder: Int? = null,
    val blocks: List<NoteBlock> = emptyList(),
)

// ---- Lookup (QuickCheckScreen.tsx QuickCheckEntry) ----------------------------------------------

@Serializable
data class LookupSource(val title: String = "", val uri: String)

@Serializable
enum class LookupMediaType {
    @SerialName("image") Image,
    @SerialName("video") Video,
}

@Serializable
data class LookupMedia(
    val id: String,
    val type: LookupMediaType = LookupMediaType.Image,
    val title: String = "",
    val url: String,
    val embedUrl: String? = null,
    val thumbnailUrl: String? = null,
    val sourceName: String? = null,
    val sourceUrl: String? = null,
    val mimeType: String? = null,
)

@Serializable
data class LookupEntry(
    val id: String,
    val prompt: String,
    val answer: String,
    val sources: List<LookupSource> = emptyList(),
    val media: List<LookupMedia> = emptyList(),
    val webSearchQueries: List<String> = emptyList(),
    /** Display label, e.g. "14:05" or "14:05 · Offline" (same as the web). */
    val timestamp: String = "",
    val usedAgenda: Boolean = false,
    val savedTask: Boolean? = null,
    val savedTaskId: String? = null,
    val savedNote: Boolean? = null,
    val savedNoteId: String? = null,
)

@Serializable
data class DesignDecisions(
    val visualStyle: VisualStyle = VisualStyle.Minimal,
    val navMode: NavMode = NavMode.Five,
    val quickCapture: QuickCaptureMode = QuickCaptureMode.Fab,
    val defaultHome: DefaultHome = DefaultHome.Dashboard,
    val accentColor: String = "#C7DFF1",
)

@Serializable
enum class TimeFormat {
    @SerialName("24h") H24,
    @SerialName("12h") H12,
}

@Serializable
data class AppSettings(
    val hingeAwareSplit: Boolean = true,
    val oneHandedCoverReach: Boolean = true,
    val googleCalendarSync: Boolean = true,
    val googleTasksSync: Boolean = true,
    val buhCloudSync: Boolean? = true,
    val nlpQuickParse: Boolean = true,
    val morningDigestTime: String = "08:00 AM",
    val taskRemindersEnabled: Boolean = true,
    val reminderSound: Boolean = true,
    val completedTaskHistoryYears: Int? = 0,
    val completedTaskHistoryMonths: Int? = 0,
    val timeFormat: TimeFormat? = TimeFormat.H24,
)
