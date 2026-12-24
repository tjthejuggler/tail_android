package com.example.tail

import com.example.tail.data.debug.DevApproval
import com.example.tail.data.debug.DevApprovalBadge
import com.example.tail.data.debug.DevApprovalStand
import com.example.tail.data.debug.DevApprovals
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobChild
import com.example.tail.data.debug.DevJobJson
import com.example.tail.data.debug.DevJobState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * Where a job's work stands, from what the bridge says — the one rule behind
 * the Approve button, the line under it, and the history's badge.
 */
class DevApprovalsTest {

    private fun at(hour: Int) = "2026-12-22T%02d:00:00+00:00".format(hour)

    private fun job(id: String, state: DevJobState = DevJobState.DONE, snapshot: Boolean = true, approved: DevApproval? = null) =
        DevJob(id, "tail", "[BUG] $id", state, hasSnapshot = snapshot, approved = approved)

    private fun approval(id: String, parent: String, state: DevJobState, hour: Int) =
        DevJob(id, "tail", DevJobJson.APPROVAL_TITLE + "[BUG] $parent", state,
               kind = DevJobJson.KIND_COMMIT, parentId = parent, created = at(hour))

    @Test
    fun `a finished job with a snapshot and nothing filed on it is ready to approve`() {
        assertEquals(DevApprovalStand.Ready, DevApprovals.stand(job("a"), emptyList()))
        assertEquals(DevApprovalStand.Ready, DevApprovals.stand(job("a", DevJobState.FAILED), listOf(job("b"))))   // a failed run may still have written something worth keeping
        assertEquals(DevApprovalStand.Ready, DevApprovals.stand(job("a", DevJobState.CANCELLED), emptyList()))
    }

    @Test
    fun `nothing is offered while it runs, on an approval itself, or without a snapshot`() {
        assertEquals(DevApprovalStand.None, DevApprovals.stand(job("a", DevJobState.RUNNING), emptyList()))
        assertEquals(DevApprovalStand.None, DevApprovals.stand(job("a", DevJobState.QUEUED), emptyList()))
        assertEquals(DevApprovalStand.None, DevApprovals.stand(approval("c", "a", DevJobState.DONE, 1), emptyList()))
        assertEquals(DevApprovalStand.NoSnapshot, DevApprovals.stand(job("a", snapshot = false), emptyList()))
    }

    @Test
    fun `the commit job filed on it says whether the work is on its way or stopped short`() {
        val parent = job("a")
        val queued = approval("c1", "a", DevJobState.QUEUED, 1)
        assertEquals(DevApprovalStand.Committing(queued), DevApprovals.stand(parent, listOf(queued)))
        assertEquals(DevApprovalStand.Committing(queued), DevApprovals.stand(parent, listOf(parent, queued)))

        val failed = approval("c1", "a", DevJobState.FAILED, 1)
        assertEquals(DevApprovalStand.Stopped(failed), DevApprovals.stand(parent, listOf(failed)))
        val cancelled = approval("c1", "a", DevJobState.CANCELLED, 1)
        assertEquals(DevApprovalStand.Stopped(cancelled), DevApprovals.stand(parent, listOf(cancelled)))

        // approved more than once — the first did not land: the newest is the one that counts
        val again = approval("c2", "a", DevJobState.RUNNING, 2)
        assertEquals(DevApprovalStand.Committing(again), DevApprovals.stand(parent, listOf(again, failed)))
    }

    @Test
    fun `follow-ups filed on it do not count, nor an approval of another job`() {
        val follow = DevJob("f1", "tail", "↳ and more", DevJobState.RUNNING, parentId = "a")
        assertEquals(DevApprovalStand.Ready, DevApprovals.stand(job("a"), listOf(follow)))
        assertEquals(DevApprovalStand.Ready, DevApprovals.stand(job("a"), listOf(approval("c", "b", DevJobState.RUNNING, 1))))
    }

    @Test
    fun `approved is the bridge's word, whatever else is filed on it`() {
        val word = DevApproval("c1", at(3), "abc1234")
        assertEquals(DevApprovalStand.Approved(word), DevApprovals.stand(job("a", approved = word), emptyList()))
        assertEquals(
            DevApprovalStand.Approved(word),
            DevApprovals.stand(job("a", approved = word), listOf(approval("c1", "a", DevJobState.FAILED, 1)))
        )
    }

    @Test
    fun `the badge a list row shows needs only the job's own view`() {
        assertNull(DevApprovals.badge(job("a")))
        assertEquals(DevApprovalBadge.APPROVED, DevApprovals.badge(job("a", approved = DevApproval("c1", null, "abc1234"))))
        val onItsWay = job("a").copy(children = listOf(DevJobChild("c1", "…", "running", null, kind = DevJobJson.KIND_COMMIT)))
        assertEquals(DevApprovalBadge.COMMITTING, DevApprovals.badge(onItsWay))
        val stopped = job("a").copy(children = listOf(DevJobChild("c1", "…", "failed", null, kind = DevJobJson.KIND_COMMIT)))
        assertNull(DevApprovals.badge(stopped))
        val followRunning = job("a").copy(children = listOf(DevJobChild("f1", "…", "running", null)))
        assertNull(DevApprovals.badge(followRunning))                   // a follow-up is not an approval
    }
}
