package com.example.tail.data

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.tail.data.HabitIncrementBus
import com.example.tail.data.bridge.PcEventDedupStore
import com.example.tail.data.bridge.pushPcTodaySnapshot
import com.example.tail.data.bridge.bridgeCandidates
import com.example.tail.data.bridge.bridgeConnectionFrom
import com.example.tail.data.bridge.garminProxyCandidatesLaptopFirst
import com.example.tail.data.health.GarminRepository
import com.example.tail.data.health.fetchCurrentMonthFailover
import com.google.gson.Gson
import com.google.gson.GsonBuilder
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.time.LocalDate

/**
 * PC floating-widget event queue — the Tail Bridge transport that lets the
 * desktop bubble widget send habit increments (with the real session time)
 * to the phone.
 *
 * The PC widget talks to the local bridge (tail_bridge/bridge_server.py,
 * same machine, port 8001); the phone talks to the same bridge over the
 * LAN using the connection auto-derived from the Garmin proxy settings —
 * exactly like the movie bridge, no extra setup:
 *
 *  - phone → POST /api/v1/pc_widget/config   which habits the widget shows
 *  - widget → POST /api/v1/pc_widget/event   timer session / tap events
 *  - phone → GET  /api/v1/pc_widget/events   everything not yet acked
 *  - phone → POST /api/v1/pc_widget/acks     applied ids (bridge prunes)
 *  - phone → POST /api/v1/pc_widget/today     today's raw slot values of the
 *                                             widget habits (square colours;
 *                                             see bridge/PcTodaySnapshot.kt)
 *
 * The bridge is the single writer of its state files, so there are no sync
 * conflicts and no shared folders. Delivery is at-least-once + acks =
 * effectively-once: a failed ack POST means the phone re-pulls and
 * re-applies on the next poll (increments are additive, so this is safe).
 */

private const val TAG = "PcEventQueue"

/** Port the Tail Bridge listens on (Garmin proxy uses 8000, bridge 8001). */
const val PC_WIDGET_BRIDGE_PORT = 8001

// Which bridge(s) to talk to (laptop / always-on remote server, and in which
// order) is resolved in bridge/BridgeEndpoints.kt.

/** Validated, ready-to-apply event. */
data class PcHabitEvent(
    val id: String,
    val habit: String,
    /** true = timer session (carries minutes); false = quick tap (+1). */
    val isSession: Boolean,
    val date: LocalDate,
    /** "HH:mm:ss" when the habit happened (session start / tap time), or null. */
    val startTime: String?,
    val minutes: Int,
    /** Raw wire kind — "toggle_pc_widget_habit" marks a settings-screen toggle request. */
    val kind: String = "",
    /** ABSOLUTE desired state for toggle events (idempotent redelivery). */
    val enabled: Boolean? = null,
    /** Bridge id of the event a correction (session_edit/session_delete) targets. */
    val refId: String = "",
    /** What the phone originally applied — the correction undoes exactly this. */
    val orig: PcEventOrig? = null
)

/** Original payload a correction event undoes (mirrors the PC's history log). */
data class PcEventOrig(
    val date: LocalDate?,
    val start: String?,
    val end: String?,
    val minutes: Int,
    val kind: String
)

/** Outcome of one [PcEventQueueProcessor.processOnce] pass. */
data class PcEventQueueResult(
    /** Events whose increments were applied. */
    val applied: Int = 0,
    /** Events acknowledged without applying (e.g. max-one cap already met). */
    val skipped: Int = 0
)

/**
 * Pure encode/decode helpers for the wire format. Kept side-effect free and
 * Android-free so they are unit-testable on the JVM.
 */
object PcEventQueueCodec {

    private val gson = Gson()
    private val dateRe = Regex("""^\d{4}-\d{2}-\d{2}$""")
    private val timeRe = Regex("""^([01]\d|2[0-3]):[0-5]\d:[0-5]\d$""")

    /**
     * Parses the GET /pc_widget/events response. Malformed entries are
     * dropped individually; a totally malformed body yields an empty list
     * (callers simply find nothing to do — nothing is ever acked blindly).
     */
    fun parseEvents(json: String): List<PcHabitEvent> {
        val root = try {
            gson.fromJson(json, Map::class.java) ?: return emptyList()
        } catch (e: Exception) {
            return emptyList()
        }
        @Suppress("UNCHECKED_CAST")
        val events = root["events"] as? List<*> ?: return emptyList()
        return events.mapNotNull { raw ->
            val map = raw as? Map<*, *> ?: return@mapNotNull null
            val id = (map["id"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val habit = (map["habit"] as? String)?.takeIf { it.isNotBlank() } ?: return@mapNotNull null
            val kind = (map["kind"] as? String) ?: ""
            val isSession = kind == "session"
            val minutes = when (val m = map["minutes"]) {
                is Number -> m.toInt()
                is String -> m.toIntOrNull() ?: 0
                else -> 0
            }.coerceAtLeast(0)
            val dateStr = map["date"] as? String
            val date = try {
                LocalDate.parse(dateStr)
            } catch (e: Exception) {
                null
            } ?: return@mapNotNull null
            val start = (map["start"] as? String)?.takeIf { timeRe.matches(it) }
            val origMap = map["orig"] as? Map<*, *>
            val orig = if (origMap != null) {
                PcEventOrig(
                    date = try {
                        LocalDate.parse(origMap["date"] as? String)
                    } catch (e: Exception) {
                        null
                    },
                    start = (origMap["start"] as? String)?.takeIf { timeRe.matches(it) },
                    end = (origMap["end"] as? String)?.takeIf { timeRe.matches(it) },
                    minutes = when (val m = origMap["minutes"]) {
                        is Number -> m.toInt()
                        is String -> m.toIntOrNull() ?: 0
                        else -> 0
                    }.coerceAtLeast(0),
                    kind = origMap["kind"] as? String ?: "tap"
                )
            } else null
            PcHabitEvent(
                id = id,
                habit = habit,
                isSession = isSession,
                date = date,
                startTime = start,
                minutes = minutes,
                kind = kind,
                enabled = map["enabled"] as? Boolean,
                refId = (map["ref_id"] as? String) ?: "",
                orig = orig
            )
        }
    }

    /** Parses a "processed" id list (the acks request/response shape). */
    fun parseAcks(json: String): Set<String> {
        val root = try {
            gson.fromJson(json, Map::class.java) ?: return emptySet()
        } catch (e: Exception) {
            return emptySet()
        }
        @Suppress("UNCHECKED_CAST")
        val processed = root["processed"] as? List<*> ?: return emptySet()
        return processed.mapNotNull { it as? String }.filter { it.isNotBlank() }.toSet()
    }

    /** Builds the POST /pc_widget/acks request body. */
    fun buildAcksBody(processed: List<String>): String {
        val gsonPretty = GsonBuilder().setPrettyPrinting().create()
        val map = linkedMapOf<String, Any>(
            "processed" to processed
        )
        return gsonPretty.toJson(map)
    }

    /** True when [dateStr]/[timeStr] match the wire formats the PC writes. */
    fun isValidDate(dateStr: String?): Boolean =
        dateStr != null && dateRe.matches(dateStr)

    fun isValidTime(timeStr: String?): Boolean =
        timeStr != null && timeRe.matches(timeStr)
}

/**
 * Applies unacked PC-widget events to the habit database.
 *
 * Instantiated freely (FloatingBubbleService poll, app foreground); a
 * companion [Mutex] serialises [processOnce] so two concurrent callers
 * can never double-apply the same event.
 */
class PcEventQueueProcessor(private val context: Context) {

    companion object {
        private val processMutex = Mutex()
    }

    /**
     * One processing pass: pull unacked events from the bridge, apply
     * everything new, ack it. Safe to call repeatedly; cheap no-op when
     * every bridge is unreachable or nothing is pending.
     *
     * Bridges are tried remote-first (see [bridgeCandidates]). The laptop
     * replicates its queue to the remote bridge and drains the acks the
     * phone leaves there (tail_bridge/peer_sync.py), so whichever bridge
     * answers holds every pending event — PC sessions keep arriving while
     * the laptop is off, and the phone only ever acks the bridge it used.
     */
    suspend fun processOnce(): PcEventQueueResult = processMutex.withLock {
        val settings = try {
            SettingsRepository(context).settingsFlow.first()
        } catch (e: Exception) {
            return PcEventQueueResult()
        }
        if (settings.fileUri.isEmpty()) return PcEventQueueResult()

        val client = BridgeClient()
        for (bridge in bridgeCandidates(settings)) {
            // null = unreachable or the endpoint does not exist there →
            // try the next bridge. A reachable bridge with an empty queue
            // ends the pass (nothing is pending anywhere).
            val eventsJson = client.fetch(bridge.first, bridge.second, "pc_widget/events")
                ?: continue
            val events = PcEventQueueCodec.parseEvents(eventsJson.toString())
            if (events.isEmpty()) return@withLock PcEventQueueResult()
            val result = applyAndAck(client, bridge.first, bridge.second, events, settings)
            // The PC squares are coloured from the phone (pushed over the
            // bridge): today's values changed, so refresh them now — no
            // matter whether the bubble service or the foreground app ran
            // this pass.
            if (result.applied + result.skipped > 0) {
                pushPcTodaySnapshot(context, settings)
            }
            return@withLock result
        }
        PcEventQueueResult()
    }

    private suspend fun applyAndAck(
        client: BridgeClient,
        bridgeUrl: String,
        token: String,
        events: List<PcHabitEvent>,
        settings: AppSettings
    ): PcEventQueueResult {
        var applied = 0
        var skipped = 0
        try {
            val habitsUri = Uri.parse(settings.fileUri)
            val habitsRepo = HabitsRepository()
            val tsRepo = HabitTimestampRepository(context)
            val dedup = PcEventDedupStore.load(context)
            val newAckIds = mutableListOf<String>()
            val touchedHabits = mutableSetOf<String>()

            for (event in events) {
                // Applied earlier through either bridge (re-served after a
                // lost ack or before the bridges converged): never apply
                // twice — just ack it again so this bridge prunes it too.
                if (dedup.contains(event.id)) {
                    Log.i(TAG, "PC event ${event.id} (${event.habit}) already applied — re-acking only")
                    newAckIds.add(event.id)
                    continue
                }
                try {
                    val outcome = applyEvent(event, settings, habitsUri, habitsRepo, tsRepo)
                    if (outcome) applied++ else skipped++
                    dedup.add(event.id)
                    newAckIds.add(event.id)
                    touchedHabits.add(event.habit)
                } catch (e: Exception) {
                    // Apply failed (e.g. transient DB error) — do NOT ack, retry next poll.
                    Log.w(TAG, "Failed to apply PC event ${event.id} (${event.habit}): ${e.message}")
                }
            }

            // Persist BEFORE acking: a crash in between re-delivers the
            // event, and the ring then suppresses the second apply.
            if (newAckIds.isNotEmpty()) PcEventDedupStore.save(context, dedup)

            if (newAckIds.isNotEmpty()) {
                val ackBody = org.json.JSONObject()
                    .put("processed", org.json.JSONArray(newAckIds))
                val ackResp = client.post(bridgeUrl, token, "pc_widget/acks", ackBody)
                if (ackResp == null) {
                    // The ack was lost — the bridge will re-serve these ids,
                    // but the ring above turns that re-delivery into a
                    // re-ack instead of a second apply.
                    Log.w(TAG, "Ack failed for ${newAckIds.size} PC events on $bridgeUrl — " +
                        "they will be re-served and re-acked on the next pass")
                }
            }

            touchedHabits.forEach { HabitIncrementBus.emit(it) }
            if (touchedHabits.isNotEmpty()) {
                try { AppHooks.refreshWidgets?.invoke(context) } catch (_: Exception) {}
            }
        } catch (e: Exception) {
            Log.w(TAG, "PC event queue pass failed: ${e.message}")
        }
        return PcEventQueueResult(applied = applied, skipped = skipped)
    }

    /**
     * Settings-screen toggle from the PC widget: set the habit's "PC widget"
     * membership to the event's ABSOLUTE desired state (idempotent under
     * at-least-once redelivery), force minutes ON when enabling — exactly
     * what togglePcWidgetHabit does in the app — then push the updated
     * widget config so the desktop picks it up on its config poll. The
     * ViewModel's settingsFlow collector propagates the change to the app
     * UI on its own.
     */
    private suspend fun applyPcWidgetToggle(event: PcHabitEvent, settings: AppSettings) {
        val repo = SettingsRepository(context)
        val current = settings.pcWidgetHabits.toMutableSet()
        val target = event.enabled ?: !current.contains(event.habit)
        if (target) current.add(event.habit) else current.remove(event.habit)
        repo.savePcWidgetHabits(current)
        // Enabling forces minutes ON (the widget timer feeds the habit's
        // `minutes:` slot) — same rule as the app's own toggle.
        var minutes = settings.minutesEnabledHabits
        if (target && event.habit in current && event.habit !in minutes &&
            event.habit !in settings.maxOneHabits) {
            minutes = minutes + event.habit
            repo.saveMinutesEnabledHabits(minutes)
        }
        val bridge = bridgeConnectionFrom(settings.garminProxyUrl, settings.garminAppToken)
            ?: return
        pushWidgetConfig(bridge, settings, current)
    }

    /**
     * Builds and POSTs the pc_widget config (a mirror of HabitViewModel
     * .pushPcWidgetConfig usable outside the ViewModel). "all_habits" is
     * the phone's full catalog — the PC settings screen's habit-picker
     * source.
     */
    private suspend fun pushWidgetConfig(
        bridge: Pair<String, String>,
        settings: AppSettings,
        pcWidgetHabits: Set<String>
    ) = withContext(kotlinx.coroutines.Dispatchers.IO) {
        try {
            val db = HabitsRepository().loadDatabase(Uri.parse(settings.fileUri), context)
            val root = org.json.JSONObject()
            root.put("version", 1)
            root.put("updated_at", java.time.Instant.now().toString())
            val habitsArray = org.json.JSONArray()
            for (habitName in pcWidgetHabits) {
                val habitObj = org.json.JSONObject()
                habitObj.put("name", habitName)
                settings.habitIcons[habitName]?.let { habitObj.put("icon", it) }
                habitObj.put("minutes_primary", habitName in settings.widgetTimerMinutesPrimary)
                habitObj.put("divider", settings.habitDividers[habitName] ?: 1)
                habitObj.put("inverted_binary", habitName in settings.invertedBinaryHabits)
                habitObj.put("no_points", habitName in settings.noPointsHabits)
                habitsArray.put(habitObj)
            }
            root.put("habits", habitsArray)
            val all = org.json.JSONArray()
            (db.keys + pcWidgetHabits).distinct().sorted().forEach { all.put(it) }
            root.put("all_habits", all)
            // capability flag: the PC history dialog only queues
            // session_edit/session_delete corrections once it sees this
            // list — older phones that never push it keep the widget in
            // local-only edit mode (their bridge would degrade the
            // corrections to taps and double-count)
            root.put("event_kinds", org.json.JSONArray(
                listOf("session", "tap", "toggle_pc_widget_habit",
                       "session_edit", "session_delete", "garmin_refresh")))
            BridgeClient().post(bridge.first, bridge.second, "pc_widget/config", root)
        } catch (e: Exception) {
            Log.w(TAG, "Failed to push PC widget config after toggle: ${e.message}")
        }
    }

    /**
     * Applies one event. Mirrors the semantics of HabitIncrementReceiver and
     * the phone bubble's writeMinutesToHabit:
     *  - session  → +1 session AND +minutes on the habit's secondary-value slot
     *               (atomic single write, date-aware)
     *  - tap      → +1, respecting the max-one cap (capped taps are acked as skipped)
     *  - conditional links feed linked habits (with feed-max1 + max-one caps)
     *  - a timestamp is recorded at the event's own start time unless the
     *    habit is timeless
     *
     * Returns true when an increment was applied, false when deliberately
     * skipped (still ackable).
     */
    private suspend fun applyEvent(
        event: PcHabitEvent,
        settings: AppSettings,
        habitsUri: Uri,
        habitsRepo: HabitsRepository,
        tsRepo: HabitTimestampRepository
    ): Boolean = withContext(kotlinx.coroutines.Dispatchers.IO) {
        if (event.kind == "toggle_pc_widget_habit") {
            // settings-screen habit picker: no increment — flip the app's
            // "PC widget" toggle and push the updated config back
            applyPcWidgetToggle(event, settings)
            return@withContext true
        }
        if (event.kind == "garmin_refresh") {
            // Control signal queued by the LAPTOP bridge right after a
            // dashboard-triggered fetch: re-pull + re-apply Garmin metrics NOW.
            // No increment. The laptop cache is the freshest for this event,
            // so it is tried first; the always-on remote proxy answers when
            // the laptop has gone offline since queueing it.
            try {
                val repo = GarminRepository(context)
                val fresh = repo.fetchCurrentMonthFailover(
                    garminProxyCandidatesLaptopFirst(settings),
                    settings.garminAppToken, settings.garminDateOfBirth)
                if (fresh.isNotEmpty()) {
                    repo.mergeAndCacheDailyData(fresh)
                    AppHooks.onGarminDataRefreshed?.invoke(context, fresh)
                }
                Log.i(TAG, "garmin_refresh event: re-pulled ${fresh.size} metric type(s) from proxy")
            } catch (e: Exception) {
                Log.w(TAG, "garmin_refresh event sync failed: ${e.message}")
            }
            return@withContext true
        }
        if (event.kind == "session_edit" || event.kind == "session_delete") {
            // history-dialog correction: undo the original, then (for
            // session_edit) apply the corrected values
            return@withContext applyCorrection(event, settings, habitsUri, habitsRepo, tsRepo)
        }
        val dateStr = dateString(event.date)
        // One read up front for all cap checks.
        val db = habitsRepo.loadDatabase(habitsUri, context)
        val increments = mutableMapOf<String, Int>()
        var appliedAny = false

        when {
            event.isSession && event.minutes > 0 -> {
                increments[event.habit] = (increments[event.habit] ?: 0) + 1
                increments[minutesKey(event.habit)] =
                    (increments[minutesKey(event.habit)] ?: 0) + event.minutes
                appliedAny = true
            }
            else -> {
                val current = db[event.habit]?.get(dateStr) ?: 0
                if (event.habit in settings.maxOneHabits && current >= 1) {
                    Log.i(TAG, "PC tap for '${event.habit}' skipped — already at max 1")
                } else {
                    increments[event.habit] = (increments[event.habit] ?: 0) + 1
                    appliedAny = true
                }
            }
        }

        // Conditional linked habits — same rules as the IPC receiver and the
        // manual tap path: the feed amount is the source's POINTS delta when
        // "feed points" is enabled (divider-applied), else the raw increment
        // amount, with the "feed max1" cap on Points targets. A flat +1 here
        // would over-feed linked aggregates (e.g. "Chess") whenever a source
        // has a divider or multi-unit increments.
        if (appliedAny && event.habit in settings.conditionalHabits) {
            val sourceCountBefore = db[event.habit]?.get(dateStr) ?: 0
            val feedPoints = event.habit in settings.conditionalFeedPointsHabits
            val sourceDivider = settings.habitDividers[event.habit] ?: 1
            for (linkedName in settings.conditionalLinkedHabits[event.habit].orEmpty()) {
                val valueKey = effectiveConditionalLinkValueKey(
                    settings.conditionalLinkValues, settings.secondaryValueHabits,
                    settings.chessComHabitLinks, event.habit, linkedName
                )
                val targetKey = conditionalLinkStorageKey(linkedName, valueKey)
                if (targetKey == linkedName) {
                    val linkedAtMax = linkedName in settings.maxOneHabits &&
                        (db[linkedName]?.get(dateStr) ?: 0) >= 1
                    if (linkedAtMax) continue
                }
                // A PC event carries one unit (tap or session) of the source.
                val linkAmount = settings.conditionalLinkAmounts[event.habit]?.get(linkedName) ?: 1
                val baseFeedAmount = conditionalTapFeedAmount(
                    sourceCountBefore, 1, feedPoints, sourceDivider, linkAmount
                )
                val feedAmount = if (
                    targetKey == linkedName &&
                    event.habit in settings.conditionalFeedMaxOneHabits
                ) {
                    conditionalCappedFeedAmount(sourceCountBefore, baseFeedAmount)
                } else baseFeedAmount
                if (feedAmount == 0) continue
                increments[targetKey] = (increments[targetKey] ?: 0) + feedAmount
            }
        }

        if (increments.isNotEmpty()) {
            habitsRepo.incrementHabitSlotsForDate(habitsUri, context, increments, event.date)
        }

        if (appliedAny) {
            // Timeless habits record the timeless sentinel (no time of day)
            // so the increment still shows in the timestamps list.
            val time = when {
                event.habit in settings.timelessHabits -> HabitTimestampRepository.TIMELESS_TIME
                else -> event.startTime ?: HabitTimestampRepository.nowTime()
            }
            try {
                tsRepo.addTimestamp(event.habit, event.date, time)
                // Timer sessions contribute their minutes AT this timestamp,
                // so the timestamp editor can show/edit per-timestamp minutes
                // for minutes-primary habits.
                if (event.isSession && event.minutes > 0) {
                    tsRepo.addMinutesAtTime(event.habit, event.date, time, event.minutes)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to record timestamp for PC event: ${e.message}")
            }
        }
        appliedAny
    }

    /**
     * History-dialog correction from the PC widget.
     *
     * session_delete → undo [PcHabitEvent.orig] entirely.
     * session_edit   → undo `orig`, then apply the corrected session the
     *                  event itself carries (+1 and +minutes, or a plain
     *                  +1 when the corrected duration is 0).
     *
     * Undo = signed slot deltas (clamped at zero by the repository) plus
     * removing the timestamp the original apply wrote. Sessions were
     * always applied, so they always undo; a tap under the max-one cap
     * may have been SKIPPED at apply time — its undo is guarded by the
     * timestamp that apply actually wrote (no timestamp → nothing was
     * applied → nothing to undo). Timeless habits keep no such trace,
     * so their tap undo falls back to the clamped delta.
     *
     * LIMITATION: conditional-link feeds the original event triggered
     * are not retro-adjusted (the feed amount depended on the source
     * count at original apply time, which is no longer knowable).
     */
    private suspend fun applyCorrection(
        event: PcHabitEvent,
        settings: AppSettings,
        habitsUri: Uri,
        habitsRepo: HabitsRepository,
        tsRepo: HabitTimestampRepository
    ): Boolean = withContext(kotlinx.coroutines.Dispatchers.IO) {
        val orig = event.orig
        if (orig == null) {
            Log.w(TAG, "PC correction ${event.id} carries no orig payload — skipped")
            return@withContext false
        }
        val origDate = orig.date ?: event.date
        val origWasSession = orig.kind == "session" && orig.minutes > 0
        val undoDeltas = mutableMapOf<String, Int>()
        val applyDeltas = mutableMapOf<String, Int>()

        if (origWasSession) {
            undoDeltas[event.habit] = -1
            undoDeltas[minutesKey(event.habit)] = -orig.minutes
        } else {
            // tap: undo only when it was actually applied (a max-one
            // capped tap was acked as skipped — undoing it would wrongly
            // decrement the count)
            val appliedIt = event.habit in settings.timelessHabits ||
                (orig.start != null &&
                    tsRepo.getTimestampsForDay(event.habit, origDate).contains(orig.start))
            if (appliedIt) {
                undoDeltas[event.habit] = -1
            } else {
                Log.i(TAG, "PC correction ${event.id}: original tap was capped/skipped — count untouched")
            }
        }

        if (orig.start != null && event.habit !in settings.timelessHabits) {
            try {
                tsRepo.deleteTimestampsAtTime(event.habit, origDate, orig.start)
            } catch (e: Exception) {
                Log.w(TAG, "Failed to remove original timestamp: ${e.message}")
            }
        }

        if (event.kind == "session_edit") {
            applyDeltas[event.habit] = 1
            if (event.minutes > 0) {
                applyDeltas[minutesKey(event.habit)] = event.minutes
            }
            if (event.habit in settings.timelessHabits) {
                // Timeless: record the sentinel (visible in the timestamps
                // list, no time of day). No per-timestamp minutes — a
                // timeless session has no moment for them to anchor to.
                try {
                    tsRepo.addTimestamp(
                        event.habit, event.date, HabitTimestampRepository.TIMELESS_TIME
                    )
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to record corrected timestamp: ${e.message}")
                }
            } else {
                val time = event.startTime ?: HabitTimestampRepository.nowTime()
                try {
                    tsRepo.addTimestamp(event.habit, event.date, time)
                    if (event.minutes > 0) {
                        tsRepo.addMinutesAtTime(event.habit, event.date, time, event.minutes)
                    }
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to record corrected timestamp: ${e.message}")
                }
            }
        }

        // two separate atomic writes: an edit that moved the session
        // across midnight must undo on the original date and apply on
        // the corrected one
        if (undoDeltas.values.any { it != 0 }) {
            habitsRepo.adjustHabitSlotsForDate(habitsUri, context, undoDeltas, origDate)
        }
        if (applyDeltas.values.any { it != 0 }) {
            habitsRepo.adjustHabitSlotsForDate(habitsUri, context, applyDeltas, event.date)
        }
        true
    }
}
