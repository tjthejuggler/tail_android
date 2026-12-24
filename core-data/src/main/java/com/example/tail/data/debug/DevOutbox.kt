package com.example.tail.data.debug

import com.example.tail.data.debug.DevItemStatus.PENDING
import com.example.tail.data.debug.DevItemStatus.REFUSED
import com.example.tail.data.debug.DevItemStatus.SENT

/**
 * When a waiting item is sent again, and how each answer moves it.
 *
 * The popup hands an item to the outbox and forgets about it; this decides
 * the rest. The laptop not answering, or answering that it cannot run jobs
 * right now, is worth waiting for — the waits grow from 5 s to 5 min, so a
 * laptop that is off costs nothing, and one that comes back is found within
 * minutes. A refusal (400 the request, 401/403 the token, 404 the job) is
 * final until the user does something.
 */
object DevOutbox {

    const val FIRST_WAIT_MS = 5_000L
    const val MAX_WAIT_MS = 5 * 60_000L

    /** How long to wait after the [attempts]-th failed try. */
    fun waitAfter(attempts: Int): Long =
        (FIRST_WAIT_MS shl (attempts - 1).coerceIn(0, 10)).coerceAtMost(MAX_WAIT_MS)

    /**
     * PENDING items whose time has come, oldest request first. An id in
     * [held] — an item open in the editor — is left alone: its text is being
     * changed, and what leaves is whatever is typed when it is sent.
     */
    fun due(items: List<DevItem>, now: Long, held: Set<String> = emptySet()): List<DevItem> =
        items.filter { it.status == PENDING && !it.isBlank && it.id !in held && it.retryAt <= now }
            .sortedBy { it.createdAt }

    /** The earliest moment a waiting item wants to be sent, or null when none waits. */
    fun nextWake(items: List<DevItem>, held: Set<String> = emptySet()): Long? =
        items.filter { it.status == PENDING && !it.isBlank && it.id !in held }.minOfOrNull { it.retryAt }

    /** Taken as a job on [host] — which is where everything about that job is asked from now on. */
    fun sent(item: DevItem, jobId: String, now: Long, host: DevHost = item.host): DevItem = item.copy(
        status = SENT, jobId = jobId, sentAt = now, lastError = null, attempts = 0, retryAt = 0L, host = host
    )

    fun tryLater(item: DevItem, reason: String, now: Long): DevItem {
        val attempts = item.attempts + 1
        return item.copy(attempts = attempts, retryAt = now + waitAfter(attempts), lastError = reason)
    }

    fun refused(item: DevItem, reason: String): DevItem = item.copy(status = REFUSED, lastError = reason)

    /** Back to PENDING with the waits forgotten — what "Retry" does. */
    fun again(item: DevItem): DevItem = item.copy(status = PENDING, attempts = 0, retryAt = 0L)
}
