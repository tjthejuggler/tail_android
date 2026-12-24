package com.example.tail.data.debug

import org.json.JSONArray
import org.json.JSONObject

// Android's org.json and the JVM build the tests run on do not answer the same
// way for a key that is missing or null, so neither is relied on: it is asked
// first whether there is a value at all.

/** A JSON string that is absent or null reads as null. */
internal fun JSONObject.stringOrNull(key: String): String? =
    if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

/** The same for a key that is a plain string when present: absent is empty. */
internal fun JSONObject.stringOrEmpty(key: String): String =
    if (!has(key) || isNull(key)) "" else optString(key)

/** A nested object or array that is absent, null or of another type reads as null. */
internal fun JSONObject.objectOrNull(key: String): JSONObject? = opt(key) as? JSONObject

internal fun JSONObject.arrayOrNull(key: String): JSONArray? = opt(key) as? JSONArray

/**
 * What kind of request an item is. [NOTE] is only read back from what older
 * versions stored; the popup offers Bug and Feature.
 */
enum class DevItemType(val label: String) {
    BUG("Bug"), FEATURE("Feature"), NOTE("Note")
}

/** How far an item has got on its way to the laptop. */
enum class DevItemStatus {
    /** Being written, or kept for later. Never sent on its own. */
    DRAFT,

    /** The user hit Send; the laptop has not taken it yet. Sent again until it does. */
    PENDING,

    /** The laptop refused it (a bad request, an unknown project). Waiting
     *  changes nothing, so it waits for the user: Retry, or Unsubmit. */
    REFUSED,

    /** The laptop took it as a job. Dropped once that job shows in the history. */
    SENT
}

/**
 * One thing the user typed for a project: a bug, a feature, or a follow-up
 * to an earlier job ([replyToJobId]).
 *
 * An item is saved the moment it exists and edited in place — there is no
 * separate "saved" copy. Its [id] is also what the laptop knows it by, so a
 * request the phone has to send twice is filed once (see [requestId]).
 */
data class DevItem(
    val id: String,
    val project: String,
    val type: DevItemType,
    val text: String,
    val status: DevItemStatus = DevItemStatus.DRAFT,
    /** Wall-clock epoch ms. */
    val createdAt: Long,
    val updatedAt: Long = createdAt,
    /** Where the user was: a Tail navigation route, or another app's activity class. */
    val screenRoute: String = "",
    /** The same, as a person reads it ("Habit Grid", "MainActivity"). */
    val screenLabel: String = "",
    /** Tail only: the file the screen lives in. Tail cannot know another app's source. */
    val sourceFile: String = "",
    val sourceFunctions: String = "",
    /** The Android app the user was in (Tail, or one of its sister apps). */
    val appPackage: String = "",
    /** The build of that app on the phone when this was written. */
    val appVersion: String = "",
    /** Set when this is a reply to a job rather than a new request. */
    val replyToJobId: String? = null,
    /** The job the laptop made for it ([DevItemStatus.SENT]). */
    val jobId: String? = null,
    val sentAt: Long = 0L,
    /** Why the last send did not go through, in words. */
    val lastError: String? = null,
    /** Send attempts so far, for the wait between retries. */
    val attempts: Int = 0,
    /** Earliest time an automatic retry may be tried (epoch ms). */
    val retryAt: Long = 0L,
    /**
     * The machine this belongs to. A follow-up is bound to its job's from
     * the start. For new work it is the machine being waited for — the
     * first the outbox offers it to, decided afresh with each try — and,
     * once a job took it or a host refused it, that one (DevRepository).
     */
    val host: DevHost = DevHost.LAPTOP
) {
    val isFollowUp: Boolean get() = replyToJobId != null
    val isBlank: Boolean get() = text.isBlank()

    /**
     * What the laptop files this item under. It changes whenever the text
     * does, so an edit made while a send is in flight is sent as its own job
     * instead of being mistaken for the one just made from the older text.
     */
    val requestId: String
        get() = "$id-${text.hashCode().toUInt().toString(16)}"
}

/** The wire format — pure, so it is unit-tested without a bridge. */
object DevItemJson {

    /** The longest note the bridge takes whole (MAX_NOTE_CHARS in dev_job_prompt.py). */
    const val MAX_TEXT = 4000

    fun encode(items: List<DevItem>): String = JSONArray().apply {
        items.forEach { put(encodeItem(it)) }
    }.toString()

    /** Everything that can be read from [raw]; an entry that cannot be is skipped. */
    fun decode(raw: String?): List<DevItem> {
        if (raw.isNullOrBlank()) return emptyList()
        val array = try {
            JSONArray(raw)
        } catch (_: Exception) {
            return emptyList()
        }
        val items = mutableListOf<DevItem>()
        for (i in 0 until array.length()) {
            val obj = array.optJSONObject(i) ?: continue
            decodeItem(obj)?.let(items::add)
        }
        return items
    }

    private fun encodeItem(item: DevItem): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("project", item.project)
        put("type", item.type.name)
        put("text", item.text)
        put("status", item.status.name)
        put("createdAt", item.createdAt)
        put("updatedAt", item.updatedAt)
        put("screenRoute", item.screenRoute)
        put("screenLabel", item.screenLabel)
        put("sourceFile", item.sourceFile)
        put("sourceFunctions", item.sourceFunctions)
        put("appPackage", item.appPackage)
        put("appVersion", item.appVersion)
        put("replyToJobId", item.replyToJobId ?: JSONObject.NULL)
        put("jobId", item.jobId ?: JSONObject.NULL)
        put("sentAt", item.sentAt)
        put("lastError", item.lastError ?: JSONObject.NULL)
        put("attempts", item.attempts)
        put("retryAt", item.retryAt)
        put("host", item.host.key)
    }

    /** An entry without an id, a project or any text is not an item — never thrown on. */
    private fun decodeItem(obj: JSONObject): DevItem? {
        val id = obj.stringOrEmpty("id")
        val project = obj.stringOrEmpty("project")
        val text = obj.stringOrEmpty("text")
        if (id.isBlank() || project.isBlank() || text.isBlank()) return null
        return DevItem(
            id = id,
            project = project,
            type = enumOr(obj.stringOrEmpty("type"), DevItemType.NOTE),
            text = text,
            status = enumOr(obj.stringOrEmpty("status"), DevItemStatus.DRAFT),
            createdAt = obj.optLong("createdAt"),
            updatedAt = obj.optLong("updatedAt", obj.optLong("createdAt")),
            screenRoute = obj.stringOrEmpty("screenRoute"),
            screenLabel = obj.stringOrEmpty("screenLabel"),
            sourceFile = obj.stringOrEmpty("sourceFile"),
            sourceFunctions = obj.stringOrEmpty("sourceFunctions"),
            appPackage = obj.stringOrEmpty("appPackage"),
            appVersion = obj.stringOrEmpty("appVersion"),
            replyToJobId = obj.stringOrNull("replyToJobId"),
            jobId = obj.stringOrNull("jobId"),
            sentAt = obj.optLong("sentAt"),
            lastError = obj.stringOrNull("lastError"),
            attempts = obj.optInt("attempts"),
            retryAt = obj.optLong("retryAt"),
            host = DevHost.of(obj.stringOrNull("host"))
        )
    }

    private inline fun <reified T : Enum<T>> enumOr(name: String, fallback: T): T =
        enumValues<T>().firstOrNull { it.name == name } ?: fallback

    /**
     * The note the bridge's `POST dev/opencode` takes: the keys the app has
     * always written (`dev_job_prompt.clean_notes` copies exactly these into
     * the agent's prompt, so a rename here is a silent regression).
     */
    fun toNote(item: DevItem, appPackage: String?): JSONObject = JSONObject().apply {
        put("id", item.id)
        put("timestamp", DevFormat.isoTimestamp(item.createdAt))
        put("screenRoute", item.screenRoute)
        put("screenLabel", item.screenLabel)
        // Tail cannot know another app's source: no file hint rather than a wrong one.
        put("sourceFile", item.sourceFile)
        put("sourceFunctions", item.sourceFunctions)
        put("noteType", item.type.name)
        put("noteText", item.text.take(MAX_TEXT))
        if (!appPackage.isNullOrBlank()) put("appPackage", appPackage)
    }

    /**
     * A saved note as the first dev-bubble version stored it (in its
     * preferences, and in backups until 2026-12): read back as a draft for
     * Tail. `timestamp` was "yyyy-MM-dd HH:mm:ss" in the phone's zone.
     */
    fun fromLegacyNote(
        id: String, timestamp: String, screenRoute: String, screenLabel: String,
        sourceFile: String, sourceFunctions: String, noteType: String, noteText: String
    ): DevItem? {
        if (id.isBlank() || noteText.isBlank()) return null
        return DevItem(
            id = id,
            project = "tail",
            type = enumOr(noteType, DevItemType.NOTE),
            text = noteText,
            status = DevItemStatus.DRAFT,
            createdAt = try {
                java.time.LocalDateTime.parse(timestamp, LEGACY_TIME)
                    .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
            } catch (_: Exception) {
                0L
            },
            screenRoute = screenRoute,
            screenLabel = screenLabel,
            sourceFile = sourceFile,
            sourceFunctions = sourceFunctions,
            appPackage = OWN_PACKAGE
        )
    }

    /** The same, from the JSON the old app wrote. */
    fun fromLegacyNote(note: JSONObject): DevItem? = fromLegacyNote(
        id = note.stringOrEmpty("id"), timestamp = note.stringOrEmpty("timestamp"),
        screenRoute = note.stringOrEmpty("screenRoute"), screenLabel = note.stringOrEmpty("screenLabel"),
        sourceFile = note.stringOrEmpty("sourceFile"), sourceFunctions = note.stringOrEmpty("sourceFunctions"),
        noteType = note.stringOrEmpty("noteType"), noteText = note.stringOrEmpty("noteText")
    )

    private val LEGACY_TIME = java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")

    /** A stored note as the job detail shows it (the bridge sends it back as written). */
    fun fromNote(note: JSONObject): DevJobNote = DevJobNote(
        type = note.stringOrEmpty("noteType").ifEmpty { "NOTE" },
        text = note.stringOrEmpty("noteText"),
        screenLabel = note.stringOrEmpty("screenLabel"),
        screenRoute = note.stringOrEmpty("screenRoute"),
        sourceFile = note.stringOrEmpty("sourceFile"),
        added = note.stringOrNull("added")
    )
}

/** One note a job was filed with, as its detail page lists it. */
data class DevJobNote(
    val type: String,
    val text: String,
    val screenLabel: String = "",
    val screenRoute: String = "",
    val sourceFile: String = "",
    /** When a follow-up was added to a job that had not started yet. */
    val added: String? = null
)
