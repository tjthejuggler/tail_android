package com.example.tail.data.bridge

import android.content.Context
import com.google.gson.Gson

/**
 * Bounded, insertion-ordered set of PC-event ids this phone has APPLIED.
 *
 * PC-widget events reach the phone from two bridges (the always-on remote
 * replica and the laptop), and delivery is at-least-once: an ack can be
 * lost, or an event the phone applied through one bridge can be served
 * again by the other before the bridges converge. Counting an id once — no
 * matter which bridge served it or how many times — turns that into
 * effectively-once, so a habit session is never double-counted and a
 * `session_edit` / `session_delete` correction is never applied twice.
 *
 * Pure Kotlin (Gson only) so the ring logic is unit-testable on the JVM;
 * [PcEventDedupStore] persists it.
 */
class AppliedEventRing(private val capacity: Int = DEFAULT_CAPACITY) {

    private val ids = LinkedHashSet<String>()

    /** True when [id] was applied earlier and must only be re-acked. */
    fun contains(id: String): Boolean = ids.contains(id)

    /** Records [id] as applied; evicts the oldest entry past [capacity]. */
    fun add(id: String) {
        ids.remove(id)             // re-adding moves it to the newest position
        ids.add(id)
        while (ids.size > capacity) {
            ids.remove(ids.first())
        }
    }

    fun serialize(): String = gson.toJson(ids.toList())

    companion object {
        /**
         * Comfortably above the bridge's own 500-event queue cap, so an
         * event can never still be pending anywhere once its id has fallen
         * out of this ring.
         */
        const val DEFAULT_CAPACITY = 2000

        private val gson = Gson()

        /** Restores a ring serialized by [serialize] (tolerates junk → empty). */
        fun deserialize(json: String?, capacity: Int = DEFAULT_CAPACITY): AppliedEventRing {
            val ring = AppliedEventRing(capacity)
            // Gson happily materialises JSON nulls inside the array, hence
            // the nullable element type despite the wire format.
            val list = try {
                gson.fromJson(json ?: "[]", Array<String?>::class.java)
            } catch (e: Exception) {
                null
            }
            // Oldest-first, so the newest survive the capacity clamp.
            list?.forEach { if (!it.isNullOrBlank()) ring.add(it) }
            return ring
        }
    }
}

/**
 * Process-wide [AppliedEventRing] backed by SharedPreferences.
 *
 * A single in-memory instance: [PcEventQueueProcessor] is instantiated
 * freely (bubble-service poll, app foreground, DB load), and parsing a
 * couple of thousand ids per pass would be pure waste. Writes go through
 * [save], which callers invoke BEFORE acking the bridge — an id that was
 * applied but not yet persisted is re-applied (the pre-existing at-least-once
 * behaviour), never the other way round.
 */
object PcEventDedupStore {

    private const val PREFS = "pc_event_dedup"
    private const val KEY_APPLIED_IDS = "applied_ids"

    @Volatile
    private var cached: AppliedEventRing? = null

    fun load(context: Context): AppliedEventRing {
        cached?.let { return it }
        synchronized(this) {
            cached?.let { return it }
            val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
            return AppliedEventRing.deserialize(prefs.getString(KEY_APPLIED_IDS, null))
                .also { cached = it }
        }
    }

    fun save(context: Context, ring: AppliedEventRing) {
        cached = ring
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit().putString(KEY_APPLIED_IDS, ring.serialize()).apply()
    }
}
