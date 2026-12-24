package com.example.tail.data.bridge

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.tail.data.AppSettings
import com.example.tail.data.BridgeClient
import com.example.tail.data.HabitsRepository
import com.example.tail.data.MINUTES_PREFIX
import com.example.tail.data.SECONDARY_VALUE_SLOT_PREFIXES
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.time.LocalDate

/**
 * Pushes TODAY's raw slot values of the PC-widget habits to the Tail Bridge
 * (POST /pc_widget/today), so the desktop bubble colours its squares from
 * the bridge alone — no Syncthing-synced habitsdb needed on the PC.
 *
 * The bubble service pushes right after it applied PC events (the squares
 * must react within seconds of a timer stop) and every [PERIODIC_MS]
 * otherwise (phone-side taps, corrections, the day rolling over). The
 * payload is replaced wholesale on every push, so redelivery is harmless.
 *
 * Every bridge candidate gets the push: the phone drains remote-first but
 * the widget reads its own laptop bridge, and nothing replicates
 * server → laptop.
 */

private const val TAG = "PcTodaySnapshot"

/** How often the service re-pushes when no PC event was applied. */
const val PC_TODAY_SNAPSHOT_PERIODIC_MS = 5 * 60_000L

/**
 * The db slots the PC's effective-points math reads for [habit]: its own
 * count plus the auxiliary minutes / secondary-value slots.
 */
private fun slotNamesFor(habit: String): List<String> =
    listOf(habit, "$MINUTES_PREFIX$habit") +
        SECONDARY_VALUE_SLOT_PREFIXES.map { it + habit }

/**
 * The wire body for today: {"version", "date", "updated_at", "values"}.
 * A habit missing from the db (never incremented) is simply absent — the
 * PC reads that as 0.
 */
internal fun buildTodaySnapshotBody(db: Map<String, Map<String, Int>>,
                                   habits: Set<String>, today: LocalDate): JSONObject {
    val dateStr = today.toString()
    val values = JSONObject()
    for (habit in habits) {
        for (slot in slotNamesFor(habit)) {
            val v = db[slot]?.get(dateStr) ?: continue
            values.put(slot, v)
        }
    }
    return JSONObject()
        .put("version", 1)
        .put("date", dateStr)
        .put("updated_at", java.time.Instant.now().toString())
        .put("values", values)
}

/**
 * Builds and pushes the snapshot to every reachable bridge.
 * @return true when at least one bridge stored it.
 */
suspend fun pushPcTodaySnapshot(context: Context, settings: AppSettings): Boolean =
    withContext(Dispatchers.IO) {
        if (settings.fileUri.isEmpty() || settings.pcWidgetHabits.isEmpty()) return@withContext false
        val bridges = bridgeCandidates(settings)
        if (bridges.isEmpty()) return@withContext false
        try {
            val db = HabitsRepository().loadDatabase(Uri.parse(settings.fileUri), context)
            if (db.isEmpty()) return@withContext false
            val body = buildTodaySnapshotBody(db, settings.pcWidgetHabits, LocalDate.now())
            var ok = false
            val client = BridgeClient()
            for (bridge in bridges) {
                if (client.post(bridge.first, bridge.second, "pc_widget/today", body) != null) {
                    ok = true
                }
            }
            ok
        } catch (e: Exception) {
            Log.w(TAG, "Failed to push PC widget today snapshot: ${e.message}")
            false
        }
    }
