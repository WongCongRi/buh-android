package studio.ai.buh.logic

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Test
import studio.ai.buh.model.RecurrenceFrequency
import studio.ai.buh.model.ReminderMode
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * Compares QuickAddParser with the web app's quickAddParser.ts, run by Bun in CI
 * (see parity/README.md). Every field of the parse result and every highlight token must match.
 */
class QuickAddParityTest {
    @Test fun kotlinParserMatchesTypeScript() {
        val path = System.getProperty("buh.golden").orEmpty()
        val file = File(path)
        val present = path.isNotEmpty() && file.exists()
        // On CI the fixtures are always generated first, so a missing file is a failure, not a skip.
        if (System.getenv("CI") == "true" && !present) fail("Golden fixtures missing on CI: $path")
        assumeTrue("Golden fixtures not generated (run parity/ with Bun); skipping parity check.", present)

        val root = Json.parseToJsonElement(file.readText()).jsonObject
        val zone = ZoneId.of(root["tz"]?.jsonPrimitive?.contentOrNull ?: "Asia/Singapore")
        val failures = mutableListOf<String>()
        var total = 0

        for (element in root.getValue("cases").jsonArray) {
            val c = element.jsonObject
            val now = LocalDateTime.parse(c.getValue("now").jsonPrimitive.content).atZone(zone)
            val input = c.getValue("input").jsonPrimitive.content
            val lists = c.getValue("lists").jsonArray.map { it.jsonPrimitive.content }
            val defaultInbox = c.getValue("defaultInbox").jsonPrimitive.boolean
            val fallback = c["fallback"]?.jsonPrimitive?.contentOrNull
            total++

            val parsed = QuickAddParser.parse(input, true, defaultInbox, lists, fallback, now) { "id" }
            val actual = toJson(parsed)
            val expected = c.getValue("parsed")
            if (actual != expected) {
                failures += "[$now] \"$input\" parse\n    TS:     $expected\n    Kotlin: $actual"
            }

            val tokens = buildJsonArray {
                for (seg in QuickAddParser.tokenize(input, true, lists)) {
                    addJsonObject {
                        put("text", seg.text)
                        put("kind", seg.kind.id)
                    }
                }
            }
            if (tokens != c.getValue("tokens")) {
                failures += "[$now] \"$input\" tokens\n    TS:     ${c["tokens"]}\n    Kotlin: $tokens"
            }
        }

        if (failures.isNotEmpty()) {
            fail("${failures.size} parity mismatch(es) across $total cases:\n" + failures.take(40).joinToString("\n"))
        }
        println("Quick-add parity: $total cases match the TypeScript.")
    }

    private fun frequencyId(f: RecurrenceFrequency) = when (f) {
        RecurrenceFrequency.Daily -> "daily"
        RecurrenceFrequency.Weekly -> "weekly"
        RecurrenceFrequency.Monthly -> "monthly"
        RecurrenceFrequency.Yearly -> "yearly"
    }

    /** Same shape as JSON.stringify(parsed) with reminder ids removed. */
    private fun toJson(p: QuickAddParser.Parsed): JsonElement = buildJsonObject {
        put("title", p.title)
        put("timeLabel", p.timeLabel)
        put("category", p.category)
        put("priority", p.priority.name)
        put("dateKey", p.dateKey)
        put("explicitDate", p.explicitDate)
        putJsonArray("reminders") {
            for (r in p.reminders) {
                addJsonObject {
                    put("mode", if (r.mode == ReminderMode.Relative) "relative" else "exact")
                    r.offsetMinutes?.let { put("offsetMinutes", it) }
                    r.dateKey?.let { put("dateKey", it) }
                    r.time24?.let { put("time24", it) }
                }
            }
        }
        p.recurrence?.let { rule ->
            putJsonObject("recurrence") {
                put("frequency", frequencyId(rule.frequency))
                put("interval", rule.interval)
                rule.daysOfWeek?.let { days -> putJsonArray("daysOfWeek") { days.forEach { add(it) } } }
                rule.endDateKey?.let { put("endDateKey", it) }
            }
        }
    }
}
