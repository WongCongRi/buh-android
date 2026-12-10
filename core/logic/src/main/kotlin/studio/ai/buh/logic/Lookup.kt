package studio.ai.buh.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import studio.ai.buh.model.CalendarEvent
import studio.ai.buh.model.LookupEntry
import studio.ai.buh.model.LookupMedia
import studio.ai.buh.model.LookupMediaType
import studio.ai.buh.model.LookupSource
import studio.ai.buh.model.NoteItem
import studio.ai.buh.model.TaskItem
import studio.ai.buh.model.TimeFormat
import java.net.URI
import java.time.LocalDate
import java.time.LocalTime
import java.time.temporal.ChronoUnit

/**
 * Lookup (QuickCheckScreen.tsx): starter suggestions, agenda context, the offline workspace
 * search, the /api/agent/check request/response, and the lookupEntries cloud shape
 * (cloudWorkspaceSync.ts). Pure logic; the screen and network live in the app.
 */
object Lookup {
    const val MAX_ENTRIES = 30

    data class Suggestion(val id: String, val prompt: String, val badge: String)

    // ---- suggestions (buildRelevantSuggestions) ------------------------------------------------

    private fun minutesOf(time: String): Int? = TimeFormats.parseTo24hParts(time)?.let { it.hours * 60 + it.minutes }

    private fun dayOffset(dateKey: String, todayKey: String): Int {
        val base = runCatching { LocalDate.parse(todayKey) }.getOrNull() ?: return 999
        val target = runCatching { LocalDate.parse(dateKey) }.getOrNull() ?: return 999
        return ChronoUnit.DAYS.between(base, target).toInt()
    }

    private fun compactTime(time: String, format: TimeFormat): String =
        if (minutesOf(time) == null) "" else TimeFormats.formatTimeDisplay(time, format)

    private val FOLD8 = Regex("fold\\s*8", RegexOption.IGNORE_CASE)

    private fun Regex.hit(s: String) = containsMatchIn(s)
    private val reCache = java.util.concurrent.ConcurrentHashMap<String, Regex>()
    private fun re(p: String) = reCache.getOrPut(p) { Regex(p, RegexOption.IGNORE_CASE) }

    fun suggestionFromTask(task: TaskItem): String {
        val combined = "${task.title} ${task.notes} ${task.subtasks.joinToString(" ") { it.title }}"
        return when {
            FOLD8.hit(combined) -> "Samsung Galaxy Z Fold 8 cover screen & ergonomics specs"
            re("kotlin|room\\s+schema|proposal").hit(combined) -> "Kotlin Multiplatform vs native Android Room migration guide"
            re("supplier|shipping|lead\\s+time").hit(combined) -> "December shipping lead times & supplier negotiation checklist"
            re("ticktick|csv").hit(combined) -> "TickTick CSV import priority & column mapping format"
            re("weekly\\s+report|sprint|velocity").hit(combined) -> "Concise 3-line executive sprint weekly report template"
            re("espresso|coffee").hit(combined) -> "Best freshly roasted espresso beans & roast date tips"
            else -> "${task.title} — quick live lookup"
        }
    }

    fun suggestionFromEvent(ev: CalendarEvent): String {
        val combined = "${ev.title} ${ev.location.orEmpty()}"
        return when {
            re("walk|trail|outdoor|run").hit(combined) -> "Current weather & sunset time for ${ev.title}"
            re("dentist|clinic|doctor").hit(combined) -> "Quick checklist before ${ev.title}"
            FOLD8.hit(combined) -> "Samsung Galaxy Z Fold 8 adaptive layout guidelines"
            else -> "${ev.title}${ev.location?.let { " ($it)" } ?: ""} — quick check"
        }
    }

    fun suggestionFromNote(note: NoteItem): String {
        val text = "${note.title} ${note.blocks.joinToString(" ") { it.text }}"
        return when {
            FOLD8.hit(text) -> "Samsung Galaxy Z Fold 8 display dimensions & Flex mode specs"
            re("room|kotlin|ticktick").hit(text) -> "Android Room database with Kotlin Flows best practices"
            re("morning|routine|agenda").hit(text) -> "Focused 3-priority morning planning tips"
            else -> "${note.title} — latest references & info"
        }
    }

    private val NON_WORD = Regex("[^a-z0-9]+")
    private val WHITESPACE = Regex("\\s+")
    private fun keywords(text: String) = text.lowercase().split(NON_WORD).filter { it.length >= 4 }

    fun suggestions(
        tasks: List<TaskItem>,
        events: List<CalendarEvent>,
        notes: List<NoteItem>,
        format: TimeFormat,
        todayKey: String,
        now: LocalTime = LocalTime.now(),
    ): List<Suggestion> {
        val nowMinutes = now.hour * 60 + now.minute
        data class Ranked(val id: String, val prompt: String, val badge: String, val score: Int, val keywords: List<String>)
        val candidates = mutableListOf<Ranked>()

        for (task in tasks) {
            if (task.completed) continue
            val scheduled = !task.isInbox && task.dateKey.isNotEmpty()
            val offset = if (scheduled) dayOffset(task.dateKey, todayKey) else 2
            val mins = minutesOf(task.timeLabel)
            val delta = when {
                !scheduled -> 2880
                mins != null -> offset * 1440 + (mins - nowMinutes)
                else -> offset * 1440 + 720
            }
            val score = if (delta >= -15) kotlin.math.abs(delta) else kotlin.math.abs(delta) + 360
            val badge = when {
                !scheduled -> task.category.ifEmpty { "Inbox" }
                offset == 0 -> if (mins != null) compactTime(task.timeLabel, format) else "Today"
                offset == 1 -> "Tmrw"
                else -> DateLabels.formatDDMMM(task.dateKey)
            }
            candidates += Ranked("task-${task.id}", suggestionFromTask(task), badge, score, keywords("${task.title} ${task.notes}"))
        }

        val linked = tasks.filter { !it.completed }.mapTo(HashSet()) { it.id }
        for (ev in events) {
            if (ev.linkedTaskId != null && ev.linkedTaskId in linked) continue
            val offset = dayOffset(ev.dateKey, todayKey)
            val mins = minutesOf(ev.startTime)
            val delta = if (mins != null) offset * 1440 + (mins - nowMinutes) else offset * 1440 + 720
            val score = if (delta >= -15) kotlin.math.abs(delta) else kotlin.math.abs(delta) + 360
            val badge = when (offset) {
                0 -> compactTime(ev.startTime, format)
                1 -> "Tmrw"
                else -> DateLabels.formatDDMMM(ev.dateKey)
            }
            candidates += Ranked("ev-${ev.id}", suggestionFromEvent(ev), badge, score, keywords("${ev.title} ${ev.location.orEmpty()}"))
        }

        candidates.sortBy { it.score }
        val picked = mutableListOf<Suggestion>()
        val seen = HashSet<String>()
        val topKeywords = LinkedHashSet<String>()
        for (c in candidates) {
            if (!seen.add(c.prompt.lowercase())) continue
            picked += Suggestion(c.id, c.prompt, c.badge)
            topKeywords += c.keywords
            if (picked.size >= 3) break
        }

        val ranked = notes.map { note ->
            val text = "${note.title} ${note.blocks.joinToString(" ") { it.text }}".lowercase()
            val overlap = topKeywords.count { text.contains(it) }
            val recency = when {
                re("today").hit(note.updatedAt) -> 2
                re("yesterday").hit(note.updatedAt) -> 1
                else -> 0
            }
            note to overlap * 3 + (if (note.pinned) 2 else 0) + recency
        }.sortedByDescending { it.second }
        for ((note, _) in ranked) {
            val prompt = suggestionFromNote(note)
            if (!seen.add(prompt.lowercase())) continue
            picked += Suggestion("note-${note.id}", prompt, if (note.pinned) "Pinned note" else "Note")
            if (picked.size >= 4) break
        }

        if (picked.isEmpty()) {
            return listOf(
                Suggestion("fallback-1", "Weather forecast today", "Live"),
                Suggestion("fallback-2", "Samsung Galaxy Z Fold 8 specs", "Live"),
            )
        }
        return picked
    }

    // ---- agenda context + offline search ---------------------------------------------------------

    /** buildAgendaContext: up to 6 open tasks and today's schedule. */
    fun agendaContext(tasks: List<TaskItem>, events: List<CalendarEvent>, todayKey: String): String {
        val active = tasks.filter { !it.completed }.take(6).map { "- ${it.title} (${it.timeLabel}, ${it.category}, ${it.priority.name})" }
        val today = events.filter { it.dateKey == todayKey }
            .map { "- ${it.startTime}-${it.endTime}: ${it.title}${it.location?.let { l -> " ($l)" } ?: ""}" }
        return listOf(
            if (active.isNotEmpty()) "Tasks:\n${active.joinToString("\n")}" else "",
            if (today.isNotEmpty()) "Schedule (Today, $todayKey):\n${today.joinToString("\n")}" else "",
        ).filter { it.isNotEmpty() }.joinToString("\n\n")
    }

    /** runOfflineWorkspaceLookup: search saved tasks, schedule and notes. Returns the answer markdown. */
    fun offlineAnswer(query: String, tasks: List<TaskItem>, events: List<CalendarEvent>, notes: List<NoteItem>): String {
        val terms = query.lowercase().split(WHITESPACE).filter { it.length >= 2 }
        fun matches(text: String): Boolean {
            val lower = text.lowercase()
            return if (terms.isEmpty()) lower.contains(query.lowercase()) else terms.any { lower.contains(it) }
        }
        val mt = tasks.filter { t -> matches("${t.title} ${t.notes} ${t.subtasks.joinToString(" ") { it.title }}") }
        val me = events.filter { matches("${it.title} ${it.location.orEmpty()}") }
        val mn = notes.filter { n -> matches("${n.title} ${n.blocks.joinToString(" ") { it.text }}") }
        val lines = mutableListOf<String>()
        if (mt.isNotEmpty()) {
            lines += "**Saved tasks (${mt.size})**"
            for (t in mt.take(5)) lines += "- ${t.title} (${t.dateKey} · ${t.timeLabel} · ${t.category}${if (t.completed) " · Done" else ""})"
        }
        if (me.isNotEmpty()) {
            lines += "**Saved schedule (${me.size})**"
            for (ev in me.take(5)) lines += "- ${ev.title} (${ev.dateKey} · ${ev.startTime}${ev.location?.let { " · $it" } ?: ""})"
        }
        if (mn.isNotEmpty()) {
            lines += "**Saved notes (${mn.size})**"
            for (n in mn.take(4)) {
                val snippet = n.blocks.map { it.text }.filter { it.isNotEmpty() }.joinToString(" ").take(90)
                lines += "- **${n.title.ifEmpty { "Untitled Note" }}**${if (snippet.isNotEmpty()) ": $snippet" else ""}"
            }
        }
        return if (lines.isNotEmpty()) lines.joinToString("\n")
        else "Offline workspace lookup found no saved tasks, schedule items, or notes matching \"$query\". Live web search will resume automatically when you reconnect."
    }

    fun formatDomain(uri: String): String =
        runCatching { URI(uri).host?.removePrefix("www.") }.getOrNull()?.takeIf { it.isNotEmpty() } ?: uri

    // ---- /api/agent/check ------------------------------------------------------------------------

    private val json = Json { ignoreUnknownKeys = true }

    /** Request body: the prompt, the whole chat as history, and the agenda when it's on. */
    fun requestBody(prompt: String, history: List<LookupEntry>, taskContext: String?): String = buildJsonObject {
        put("prompt", prompt)
        put(
            "history",
            buildJsonArray {
                for (e in history) {
                    add(buildJsonObject { put("role", "user"); put("text", e.prompt) })
                    add(buildJsonObject { put("role", "model"); put("text", e.answer) })
                }
            },
        )
        if (!taskContext.isNullOrEmpty()) put("taskContext", taskContext)
    }.toString()

    data class Response(
        val answer: String,
        val sources: List<LookupSource>,
        val media: List<LookupMedia>,
        val webSearchQueries: List<String>,
        val error: String?,
    )

    private fun JsonObject.s(key: String): String? = (this[key] as? JsonPrimitive)?.takeIf { it.isString }?.contentOrNull
    private fun JsonObject.arr(key: String): List<JsonObject> = (this[key] as? JsonArray)?.mapNotNull { it as? JsonObject }.orEmpty()

    fun parseResponse(body: String): Response {
        val o = runCatching { json.parseToJsonElement(body).jsonObject }.getOrNull()
            ?: return Response("", emptyList(), emptyList(), emptyList(), null)
        return Response(
            answer = o.s("answer").orEmpty(),
            sources = o.arr("sources").mapNotNull { src -> src.s("uri")?.let { LookupSource(src.s("title").orEmpty(), it) } },
            media = o.arr("media").mapIndexedNotNull { i, m -> mediaFrom(m, i) },
            webSearchQueries = (o["webSearchQueries"] as? JsonArray)?.mapNotNull { (it as? JsonPrimitive)?.contentOrNull }.orEmpty(),
            error = o.s("error"),
        )
    }

    private fun mediaFrom(m: JsonObject, idx: Int): LookupMedia? {
        val url = m.s("url")?.trim().orEmpty()
        if (url.isEmpty()) return null
        return LookupMedia(
            id = m.s("id")?.ifEmpty { null } ?: "media-${idx + 1}",
            type = if (m.s("type") == "video") LookupMediaType.Video else LookupMediaType.Image,
            title = m.s("title").orEmpty(),
            url = url,
            embedUrl = m.s("embedUrl"),
            thumbnailUrl = m.s("thumbnailUrl"),
            sourceName = m.s("sourceName"),
            sourceUrl = m.s("sourceUrl"),
            mimeType = m.s("mimeType"),
        )
    }

    // ---- users/{uid}/lookupEntries (cloudWorkspaceSync.ts) --------------------------------------

    private const val MAX_TITLE_LEN = 300
    private const val MAX_PROMPT_LEN = 2000
    private const val MAX_ANSWER_LEN = 40000
    private const val MAX_SOURCES = 30
    private const val MAX_MEDIA = 20
    private const val MAX_QUERIES = 20
    private const val MAX_URL_LEN = 2000
    private const val MAX_TIMESTAMP_LEN = 60
    private const val MAX_SOURCE_NAME_LEN = 200
    private const val MAX_MIME_LEN = 100

    private val ORDER_DIGITS = Regex("(\\d{12,15})")

    /** extractOrderMsFromLookupId: the Date.now() inside "qc-<ms>". */
    fun orderMsFromId(id: String, nowMs: Long = System.currentTimeMillis()): Long =
        ORDER_DIGITS.find(id)?.groupValues?.get(1)?.toLongOrNull()?.takeIf { it > 0 } ?: nowMs

    private fun cleanSource(s: LookupSource): LookupSource? {
        val uri = s.uri.trim().take(MAX_URL_LEN)
        if (uri.isEmpty()) return null
        return LookupSource(s.title.trim().take(MAX_TITLE_LEN), uri)
    }

    private fun String?.okUrl() = this?.trim()?.takeIf { it.isNotEmpty() && it.length <= MAX_URL_LEN }

    private fun cleanMedia(m: LookupMedia, idx: Int): LookupMedia? {
        val url = m.url.trim()
        if (url.isEmpty() || url.length > MAX_URL_LEN) return null
        return LookupMedia(
            id = CloudModel.sanitizeCloudId(m.id.ifEmpty { "media-${idx + 1}" }, "media-${idx + 1}"),
            type = m.type,
            title = m.title.trim().take(MAX_TITLE_LEN),
            url = url,
            embedUrl = m.embedUrl.okUrl(),
            thumbnailUrl = m.thumbnailUrl.okUrl(),
            sourceName = m.sourceName?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_SOURCE_NAME_LEN),
            sourceUrl = m.sourceUrl.okUrl(),
            mimeType = m.mimeType?.trim()?.takeIf { it.isNotEmpty() }?.take(MAX_MIME_LEN),
        )
    }

    /** sanitizeLookupEntryPayload, as the entry the cloud will hold. */
    fun sanitize(e: LookupEntry): LookupEntry = LookupEntry(
        id = CloudModel.sanitizeCloudId(e.id, "qc"),
        prompt = e.prompt.take(MAX_PROMPT_LEN),
        answer = e.answer.take(MAX_ANSWER_LEN),
        sources = e.sources.mapNotNull(::cleanSource).take(MAX_SOURCES),
        media = e.media.mapIndexedNotNull { i, m -> cleanMedia(m, i) }.take(MAX_MEDIA),
        webSearchQueries = e.webSearchQueries.map { it.trim() }.filter { it.isNotEmpty() }.map { it.take(MAX_TITLE_LEN) }.take(MAX_QUERIES),
        timestamp = e.timestamp.trim().take(MAX_TIMESTAMP_LEN),
        usedAgenda = e.usedAgenda,
        savedTask = e.savedTask,
        savedTaskId = e.savedTaskId?.trim()?.takeIf { it.isNotEmpty() }?.let { CloudModel.sanitizeCloudId(it, "t") },
        savedNote = e.savedNote,
        savedNoteId = e.savedNoteId?.trim()?.takeIf { it.isNotEmpty() }?.let { CloudModel.sanitizeCloudId(it, "n") },
    )

    /** fingerprintCloudLookupEntry */
    fun fingerprint(e: LookupEntry): String = CloudModel.toJson(payloadFields(sanitize(e)))

    private fun mediaMap(m: LookupMedia): Map<String, Any?> = linkedMapOf(
        "id" to m.id, "type" to if (m.type == LookupMediaType.Video) "video" else "image", "title" to m.title, "url" to m.url,
        "embedUrl" to m.embedUrl, "thumbnailUrl" to m.thumbnailUrl, "sourceName" to m.sourceName,
        "sourceUrl" to m.sourceUrl, "mimeType" to m.mimeType,
    ).filterValues { it != null }

    private fun payloadFields(c: LookupEntry): Map<String, Any?> = linkedMapOf(
        "id" to c.id,
        "prompt" to c.prompt,
        "answer" to c.answer,
        "sources" to c.sources.map { mapOf("title" to it.title, "uri" to it.uri) },
        "media" to c.media.map(::mediaMap),
        "webSearchQueries" to c.webSearchQueries,
        "timestamp" to c.timestamp,
        "usedAgenda" to c.usedAgenda,
        "savedTask" to c.savedTask,
        "savedTaskId" to c.savedTaskId,
        "savedNote" to c.savedNote,
        "savedNoteId" to c.savedNoteId,
    )

    /** The Firestore document (without createdAt/updatedAt). Optional fields are null when absent. */
    fun payload(e: LookupEntry, ownerId: String): Map<String, Any?> {
        val c = sanitize(e)
        return payloadFields(c) + mapOf("ownerId" to ownerId, "orderMs" to orderMsFromId(c.id))
    }

    /** mapCloudDocToLookupEntry. [fallbackOrderMs] = createdAt/updatedAt, else from the id. */
    fun fromCloud(data: Map<String, Any?>, docId: String, fallbackOrderMs: Long?): Pair<LookupEntry, Long>? {
        val id = (data["id"] as? String)?.takeIf { it.isNotBlank() } ?: docId
        if (id.isEmpty()) return null
        fun str(k: String) = data[k] as? String
        val sources = (data["sources"] as? List<*>).orEmpty().mapNotNull { s ->
            (s as? Map<*, *>)?.let { m -> (m["uri"] as? String)?.let { LookupSource((m["title"] as? String).orEmpty(), it) } }
        }.mapNotNull(::cleanSource)
        val media = (data["media"] as? List<*>).orEmpty().mapIndexedNotNull { i, raw ->
            val m = raw as? Map<*, *> ?: return@mapIndexedNotNull null
            val url = m["url"] as? String ?: return@mapIndexedNotNull null
            cleanMedia(
                LookupMedia(
                    id = (m["id"] as? String).orEmpty(),
                    type = if (m["type"] == "video") LookupMediaType.Video else LookupMediaType.Image,
                    title = (m["title"] as? String).orEmpty(),
                    url = url,
                    embedUrl = m["embedUrl"] as? String,
                    thumbnailUrl = m["thumbnailUrl"] as? String,
                    sourceName = m["sourceName"] as? String,
                    sourceUrl = m["sourceUrl"] as? String,
                    mimeType = m["mimeType"] as? String,
                ),
                i,
            )
        }
        val entry = LookupEntry(
            id = id,
            prompt = str("prompt").orEmpty(),
            answer = str("answer").orEmpty(),
            sources = sources,
            media = media,
            webSearchQueries = (data["webSearchQueries"] as? List<*>).orEmpty().mapNotNull { (it as? String)?.trim()?.takeIf { q -> q.isNotEmpty() } },
            timestamp = str("timestamp").orEmpty(),
            usedAgenda = data["usedAgenda"] == true,
            savedTask = data["savedTask"] as? Boolean,
            savedTaskId = str("savedTaskId")?.trim()?.takeIf { it.isNotEmpty() },
            savedNote = data["savedNote"] as? Boolean,
            savedNoteId = str("savedNoteId")?.trim()?.takeIf { it.isNotEmpty() },
        )
        val orderMs = (data["orderMs"] as? Number)?.toLong() ?: fallbackOrderMs ?: orderMsFromId(id)
        return entry to orderMs
    }
}
