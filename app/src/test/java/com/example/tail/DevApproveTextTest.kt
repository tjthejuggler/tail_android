package com.example.tail

import com.example.tail.data.debug.DevApproveFile
import com.example.tail.data.debug.DevApprovePreview
import com.example.tail.data.debug.DevCommit
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevJob
import com.example.tail.data.debug.DevJobState
import com.example.tail.ui.dev.devApproveSummary
import com.example.tail.ui.dev.devApprovedLine
import com.example.tail.ui.dev.devFileLine
import com.example.tail.ui.dev.devPlainTitle
import com.example.tail.ui.dev.devTarget
import com.example.tail.ui.dev.devWhyStopped
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/** What the approve dialog and a commit job's page say, in words. */
class DevApproveTextTest {

    private fun plan(
        canApprove: Boolean = true,
        pending: Int = 3,
        unpushed: Int? = 0,
        branch: String? = "main",
        upstream: String? = "origin/main",
        remote: String? = "origin"
    ) = DevApprovePreview(canApprove = canApprove, pending = pending, unpushed = unpushed, branch = branch, upstream = upstream, remote = remote)

    @Test
    fun `the summary says how many files go where, and what is pushed with them`() {
        assertEquals("3 files are committed and pushed to origin/main, with 2 commits already made.", devApproveSummary(plan(unpushed = 2)))
        assertEquals("1 file is committed and pushed to origin/main.", devApproveSummary(plan(pending = 1)))
        assertEquals("origin/main", devTarget(plan()))
        // a branch that has no upstream yet goes to its remote as a new branch
        assertEquals("origin/feature", devTarget(plan(upstream = null, branch = "feature")))
        assertEquals("3 files are committed and pushed to origin/feature.", devApproveSummary(plan(upstream = null, branch = "feature")))
    }

    @Test
    fun `a project without a remote keeps the commit on the laptop`() {
        val local = plan(remote = null, upstream = null, unpushed = null)
        assertNull(devTarget(local))
        assertEquals("3 files are committed on main. The project has no remote, so the work stays on the laptop.", devApproveSummary(local))
        assertEquals("1 file is committed on main. The project has no remote, so the work stays on the laptop.",
                     devApproveSummary(local.copy(pending = 1)))
        // the same words for the server, with its own name
        assertEquals("3 files are committed on main. The project has no remote, so the work stays on the server.",
                     devApproveSummary(local, DevHost.SERVER))
    }

    @Test
    fun `nothing left to commit is a push — and with nowhere to push, only a mark`() {
        assertEquals("Nothing new to commit. 1 commit is pushed to origin/main.", devApproveSummary(plan(pending = 0, unpushed = 1)))
        assertEquals("Nothing new to commit. 3 commits are pushed to origin/main.", devApproveSummary(plan(pending = 0, unpushed = 3)))
        assertEquals(
            "Nothing new to commit — the work is only marked approved.",
            devApproveSummary(plan(pending = 0, unpushed = null, upstream = null, remote = null))
        )
    }

    @Test
    fun `an approved job names its commit, and whether the remote has it`() {
        val pushed = DevCommit(sha = "0e57861", subject = "scratch: add notes.txt", newCommits = 1,
                               branch = "main", upstream = "origin/main", pushed = true)
        assertEquals("Approved — commit 0e57861 · pushed to origin/main", devApprovedLine("0e57861", pushed))
        // a run that only pushed commits made earlier — or found nothing left — still names the commit
        assertEquals("Approved — commit 33700d8 · on origin/main", devApprovedLine("33700d8", pushed.copy(newCommits = 0)))
        assertEquals("Approved — commit abc1234 · on the laptop only",
                     devApprovedLine("abc1234", pushed.copy(pushed = null, upstream = null)))
        assertEquals("Approved — commit abc1234 · on the server only",
                     devApprovedLine("abc1234", pushed.copy(pushed = null, upstream = null), DevHost.SERVER))
        assertEquals("Approved — commit abc1234", devApprovedLine("abc1234", null))           // its record is gone
        assertEquals("Approved — commit 33700d8 · the remote does not have it",
                     devApprovedLine("33700d8", pushed.copy(pushed = false)))
        assertEquals("Approved — commit made · pushed to the remote", devApprovedLine(null, pushed.copy(upstream = null)))
    }

    @Test
    fun `a file line is git's status, the path, and the lines added and removed`() {
        assertEquals("M  app/a.kt  +12 −3", devFileLine(DevApproveFile("app/a.kt", "M", 12, 3)))
        assertEquals("A  app/new.kt  +40 −0", devFileLine(DevApproveFile("app/new.kt", "A", 40, 0)))
        assertEquals("D  gone.txt", devFileLine(DevApproveFile("gone.txt", "D", 0, 5)))          // a deleted file has no lines added
        assertEquals("M  bin.dat", devFileLine(DevApproveFile("bin.dat", "M", 0, 0)))            // nor has a binary one
    }

    @Test
    fun `why an approval stopped is the first line of its error, or how it ended`() {
        val error = "no commit was made (the agent stopped without one) — its 2 staged file(s) are left staged"
        assertEquals(error, devWhyStopped(DevJob("c", "tail", "c", DevJobState.FAILED, error = error)))
        assertEquals("first line", devWhyStopped(DevJob("c", "tail", "c", DevJobState.FAILED, error = "  first line\n\nsecond line")))
        assertEquals("it was failed", devWhyStopped(DevJob("c", "tail", "c", DevJobState.FAILED)))
        assertEquals("it was cancelled", devWhyStopped(DevJob("c", "tail", "c", DevJobState.CANCELLED, error = "   ")))
    }

    @Test
    fun `a commit job's title is the title of the job it belongs to`() {
        assertEquals("The watch icon", devPlainTitle("Commit and push approved work: [BUG] The watch icon"))
        // on a follow-up: the "↳" is the row's to draw, as for any follow-up
        assertEquals("and the watch icon", devPlainTitle("Commit and push approved work: ↳ and the watch icon"))
        assertEquals("The watch icon", devPlainTitle("[BUG] The watch icon"))                    // any other job, as before
        assertEquals("Commit and push approved work", devPlainTitle("Commit and push approved work"))   // alike, but not that prefix
    }
}
