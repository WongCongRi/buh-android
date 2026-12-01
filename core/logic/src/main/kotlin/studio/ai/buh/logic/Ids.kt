package studio.ai.buh.logic

import kotlin.random.Random

/** Id formats used by the web app (must stay compatible with firestore.rules id regex). */
object Ids {
    private const val BASE36 = "0123456789abcdefghijklmnopqrstuvwxyz"

    /** Math.random().toString(36).slice(2, 6) */
    fun rand4(): String = buildString { repeat(4) { append(BASE36[Random.nextInt(36)]) } }

    /** FoldDeviceFrame submitQuickTask: `t-${Date.now()}` */
    fun quickTaskId(now: Long = System.currentTimeMillis()): String = "t-$now"

    /** recurrence.ts buildNextRecurringTaskInstance */
    fun recurringTaskId(now: Long = System.currentTimeMillis()): String = "t-$now-${rand4()}"

    /** taskReminders.ts makeReminderId */
    fun reminderId(now: Long = System.currentTimeMillis()): String = "rem-$now-${rand4()}"

    fun generic(prefix: String, now: Long = System.currentTimeMillis()): String = "$prefix-$now-${rand4()}"
}
