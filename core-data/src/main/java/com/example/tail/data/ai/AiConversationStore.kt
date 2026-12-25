package com.example.tail.data.ai

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * One saved assistant conversation. [llmHistory] is the model-side context
 * (the same JSON objects the chat endpoint receives, system prompt excluded)
 * so an old conversation can be continued with its context intact.
 */
data class AiConversation(
    val id: Long,
    val title: String,
    val updatedAtMillis: Long,
    val messages: List<AiChatMessage>,
    val llmHistory: List<JSONObject> = emptyList(),
    val pendingPlan: AiPlan? = null,
    /** Text typed in the input box but not sent yet. */
    val draft: String = ""
)

/** Listing entry for the history picker. */
data class AiConversationSummary(
    val id: Long,
    val title: String,
    val updatedAtMillis: Long,
    val messageCount: Int
)

/** Newest conversations kept on disk; older ones are dropped. */
const val AI_CONVERSATIONS_MAX = 50

private const val TITLE_MAX = 60

/**
 * Pure JSON encoding/decoding of a conversation. Kept free of Android and
 * file access so it can be unit tested on the JVM.
 */
object AiConversationJson {

    fun encode(c: AiConversation): String = JSONObject().apply {
        put("id", c.id)
        put("title", c.title)
        put("updated_at", c.updatedAtMillis)
        put("draft", c.draft)
        put("messages", JSONArray().apply {
            c.messages.forEach { m ->
                put(JSONObject().apply {
                    put("role", m.role)
                    put("content", m.content)
                })
            }
        })
        put("llm_history", JSONArray(c.llmHistory))
        c.pendingPlan?.let { put("pending_plan", encodePlan(it)) }
    }.toString()

    fun decode(text: String): AiConversation? = runCatching {
        val o = JSONObject(text)
        val plan = o.optJSONObject("pending_plan")?.let { decodePlan(it) }
        val history = o.optJSONArray("llm_history") ?: JSONArray()
        AiConversation(
            id = o.getLong("id"),
            title = o.optString("title"),
            updatedAtMillis = o.optLong("updated_at", 0L),
            messages = (o.optJSONArray("messages") ?: JSONArray()).let { arr ->
                (0 until arr.length()).map { i ->
                    val m = arr.getJSONObject(i)
                    AiChatMessage(m.optString("role", "assistant"), m.optString("content"))
                }
            },
            llmHistory = (0 until history.length()).map { history.getJSONObject(it) },
            pendingPlan = plan,
            draft = o.optString("draft")
        )
    }.getOrNull()

    /** Short single-line title derived from the first user message. */
    fun titleOf(messages: List<AiChatMessage>): String {
        val first = messages.firstOrNull { it.role == "user" }?.content ?: return "Conversation"
        return first.replace(Regex("\\s+"), " ").trim().take(TITLE_MAX)
    }

    private fun encodePlan(p: AiPlan): JSONObject = JSONObject().apply {
        put("description", p.description)
        put("operations", JSONArray().apply {
            p.operations.forEach { op ->
                put(JSONObject().apply {
                    put("type", op.type)
                    put("habit", op.habit)
                    put("date", op.date)
                    put("value", op.value ?: JSONObject.NULL)
                    put("times", JSONArray(op.times))
                    put("source_habit", op.sourceHabit ?: JSONObject.NULL)
                    put("replace_existing", op.replaceExisting)
                    put("time", op.time)
                    put("title", op.title ?: JSONObject.NULL)
                    put("summary", op.summary ?: JSONObject.NULL)
                    put("calories", op.calories ?: JSONObject.NULL)
                    put("protein_grams", op.proteinGrams ?: JSONObject.NULL)
                    put("carbs_grams", op.carbsGrams ?: JSONObject.NULL)
                    put("fat_grams", op.fatGrams ?: JSONObject.NULL)
                    put("ingredients", op.ingredients?.let { JSONArray(it) } ?: JSONObject.NULL)
                    put("source_log_id", op.sourceLogId ?: JSONObject.NULL)
                })
            }
        })
    }

    /** Null when any operation is malformed — a half-read plan is never offered. */
    private fun decodePlan(o: JSONObject): AiPlan? {
        val ops = o.optJSONArray("operations") ?: return null
        val list = (0 until ops.length()).map { i ->
            val a = ops.getJSONObject(i)
            AiPlanOp(
                type = a.optString("type"),
                habit = a.optString("habit"),
                date = a.optString("date"),
                value = if (a.isNull("value")) null else a.optInt("value"),
                times = (a.optJSONArray("times") ?: JSONArray()).let { t ->
                    (0 until t.length()).map { t.getString(it) }
                },
                sourceHabit = a.optString("source_habit").takeIf { it.isNotEmpty() },
                replaceExisting = a.optBoolean("replace_existing", false),
                time = a.optString("time", "12:00:00").ifEmpty { "12:00:00" },
                title = a.optString("title").takeIf { it.isNotEmpty() },
                summary = a.optString("summary").takeIf { it.isNotEmpty() },
                calories = if (a.isNull("calories")) null else a.optInt("calories"),
                proteinGrams = if (a.isNull("protein_grams")) null else a.optDouble("protein_grams"),
                carbsGrams = if (a.isNull("carbs_grams")) null else a.optDouble("carbs_grams"),
                fatGrams = if (a.isNull("fat_grams")) null else a.optDouble("fat_grams"),
                ingredients = a.optJSONArray("ingredients")?.let { ing ->
                    (0 until ing.length()).map { ing.getString(it) }
                },
                sourceLogId = a.optString("source_log_id").takeIf { it.isNotEmpty() }
            )
        }
        return AiPlan(o.optString("description"), list)
    }
}

/**
 * Saves conversations as one JSON file each under `files/ai_conversations`.
 * Separate from the AI safety-backup folder, which is deleted wholesale.
 * All methods do disk IO — call them off the main thread.
 */
class AiConversationStore(context: Context) {
    private val dir = File(context.filesDir, "ai_conversations")

    private fun file(id: Long) = File(dir, "$id.json")

    private val jsonFilter: java.io.FilenameFilter = java.io.FilenameFilter { _, name -> name.endsWith(".json") }

    /** Newest first. Unreadable files are skipped. */
    fun list(): List<AiConversationSummary> {
        val files = dir.listFiles(jsonFilter) ?: return emptyList()
        return files.mapNotNull { f ->
            runCatching { AiConversationJson.decode(f.readText()) }.getOrNull()
        }.map { AiConversationSummary(it.id, it.title, it.updatedAtMillis, it.messages.size) }
            .sortedByDescending { it.updatedAtMillis }
    }

    fun load(id: Long): AiConversation? = runCatching {
        file(id).takeIf { it.exists() }?.let { AiConversationJson.decode(it.readText()) }
    }.getOrNull()

    fun save(c: AiConversation) {
        dir.mkdirs()
        val target = file(c.id)
        val tmp = File(dir, "${c.id}.json.tmp")
        tmp.writeText(AiConversationJson.encode(c))
        if (!tmp.renameTo(target)) {
            target.delete()
            tmp.renameTo(target)
        }
        enforceLimit()
    }

    fun delete(id: Long) {
        file(id).delete()
    }

    private fun enforceLimit() {
        val files = dir.listFiles(jsonFilter) ?: return
        if (files.size <= AI_CONVERSATIONS_MAX) return
        files.sortedBy { it.lastModified() }
            .take(files.size - AI_CONVERSATIONS_MAX)
            .forEach { it.delete() }
    }
}
