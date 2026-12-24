package com.example.tail

import com.example.tail.data.debug.DevApproval
import com.example.tail.data.debug.DevApproveFile
import com.example.tail.data.debug.DevCommit
import com.example.tail.data.debug.DevJobJson
import com.example.tail.data.debug.DevJobState
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.DevDeleteResult
import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevProject
import com.example.tail.data.debug.DevProjectsView
import com.example.tail.data.debug.OWN_PACKAGE
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Wire format of the dev popup's routes (tail_bridge/dev_jobs.py, dev_store.py
 * and dev_projects.py). The keys are a contract with the bridge: it copies
 * `noteText`, `sourceFile` … straight into the agent's prompt, and recognises
 * a retried request by `request_id`, so a rename here is a silent regression.
 *
 * The JSON below has the shape of `JobStore._view` as the bridge writes it.
 */
class DevJobJsonTest {

    private val item = DevItem(
        id = "7", project = "tail", type = DevItemType.BUG, text = "The watch icon should be black and white",
        createdAt = 1_797_924_000_000L,
        screenRoute = "settings", screenLabel = "Settings",
        sourceFile = "ui/settings/SettingsScreen.kt", sourceFunctions = "SettingsScreen"
    )

    private val running = """
        {"id": "20261222T090000Z-ab12cd", "project": "tail", "title": "[BUG] The watch icon", "kind": "job",
         "parent_id": null, "state": "running",
         "created": "2026-12-22T09:48:08+00:00", "started": "2026-12-22T09:48:10+00:00", "finished": null,
         "session": null, "reply": null, "error": null,
         "progress": {"tools": 9, "last": "shell ./gradlew test"},
         "snapshot": {"ref": "refs/tail-bridge/dev-jobs/x", "sha": "00"},
         "meta": {"app_version": "1.0, installed 2026-12-22 07:30", "app_package": "com.example.tail",
                  "request_id": "abc-1", "filed": "2026-12-22T09:48:08+00:00"},
         "cancel_requested": true, "note_type": "bug", "position": 0, "elapsed_sec": 272, "finished_age_sec": 0,
         "children": [{"id": "c1", "title": "↳ and dark mode", "state": "queued",
                       "created": "2026-12-22T10:00:00+00:00"}]}
    """.trimIndent()

    // ── requests ─────────────────────────────────────────────────────────────

    @Test
    fun `submit body carries the project, the request id, the app and the note keys`() {
        val body = DevJobJson.submitBody("tail", item, appPackage = OWN_PACKAGE, appVersion = "1.0, installed 2026-12-22 07:30")
        assertEquals("tail", body.getString("project"))
        assertEquals(item.requestId, body.getString("request_id"))
        assertEquals(OWN_PACKAGE, body.getString("app_package"))
        assertEquals("1.0, installed 2026-12-22 07:30", body.getString("app_version"))
        val json = body.getJSONArray("notes").let { assertEquals(1, it.length()); it.getJSONObject(0) }
        for (key in listOf("id", "timestamp", "screenRoute", "screenLabel", "sourceFile", "sourceFunctions", "noteType", "noteText")) {
            assertTrue("missing $key", json.has(key))
        }
        assertEquals("7", json.getString("id"))
        assertEquals("BUG", json.getString("noteType"))
        assertEquals("The watch icon should be black and white", json.getString("noteText"))
        assertEquals("ui/settings/SettingsScreen.kt", json.getString("sourceFile"))
        assertEquals("settings", json.getString("screenRoute"))
    }

    @Test
    fun `a missing app version is left out rather than sent blank`() {
        assertFalse(DevJobJson.submitBody("tail", item, OWN_PACKAGE, appVersion = "  ").has("app_version"))
        assertFalse(DevJobJson.submitBody("tail", item, OWN_PACKAGE, null).has("app_version"))
    }

    @Test
    fun `a follow-up names the request it repeats and the app it is about`() {
        val reply = item.copy(text = "also fix dark mode", replyToJobId = "20261222T090000Z-ab12cd")
        val body = DevJobJson.followupBody(reply, appPackage = "com.example.pack", appVersion = "2.0")
        assertEquals("also fix dark mode", body.getString("text"))
        assertEquals(reply.requestId, body.getString("request_id"))
        assertEquals("com.example.pack", body.getString("app_package"))
        assertEquals("2.0", body.getString("app_version"))
    }

    @Test
    fun `a link body names either a project or a directory, never both half-way`() {
        assertEquals("com.example.pack", DevJobJson.linkBody("com.example.pack", "pack", null).getString("package"))
        assertEquals("pack", DevJobJson.linkBody("com.example.pack", "pack", null).getString("project"))
        assertFalse(DevJobJson.linkBody("com.example.pack", "pack", null).has("directory"))
        val byDirectory = DevJobJson.linkBody("com.example.pack", null, "/home/twain/Projects/pack")
        assertEquals("/home/twain/Projects/pack", byDirectory.getString("directory"))
        assertFalse(byDirectory.has("project"))
    }

    // ── responses ────────────────────────────────────────────────────────────

    @Test
    fun `a job view parses whole, for a running job`() {
        val job = DevJobJson.parseJob(JSONObject(running))!!
        assertEquals("20261222T090000Z-ab12cd", job.id)
        assertEquals("tail", job.project)
        assertEquals("[BUG] The watch icon", job.title)
        assertEquals(DevJobState.RUNNING, job.state)
        assertTrue(job.state.isActive)
        assertEquals("job", job.kind)
        assertNull(job.parentId)
        assertEquals("bug", job.noteType)
        assertEquals("2026-12-22T09:48:08+00:00", job.created)
        assertEquals("2026-12-22T09:48:10+00:00", job.started)
        assertNull(job.finished)
        assertEquals(272, job.elapsedSec)
        assertEquals(0, job.position)
        assertNull(job.reply)
        assertNull(job.error)
        assertEquals("shell ./gradlew test", job.progressLast)
        assertEquals(9, job.progressTools)
        assertTrue(job.cancelRequested)
        assertEquals("1.0, installed 2026-12-22 07:30", job.appVersion)
        assertEquals(OWN_PACKAGE, job.appPackage)
        val child = job.children.single()
        assertEquals("c1", child.id)
        assertEquals("↳ and dark mode", child.title)
        assertEquals("queued", child.state)
        assertFalse(job.isFollowUp)
    }

    @Test
    fun `every state is read whatever its case and nothing else is a state`() {
        fun state(json: String) = DevJobJson.parseJob(JSONObject(json))?.state
        assertEquals(DevJobState.QUEUED, state("""{"id": "a", "state": "queued"}"""))
        assertEquals(DevJobState.RUNNING, state("""{"id": "a", "state": "RUNNING"}"""))
        assertEquals(DevJobState.DONE, state("""{"id": "a", "state": "Done"}"""))
        assertEquals(DevJobState.FAILED, state("""{"id": "a", "state": "failed"}"""))
        assertEquals(DevJobState.CANCELLED, state("""{"id": "a", "state": "cancelled"}"""))
        assertNull(state("""{"id": "a", "state": "paused"}"""))
        assertNull(state("""{"id": "", "state": "done"}"""))
        assertNull(state("""{"state": "done"}"""))
        assertTrue(DevJobState.QUEUED.isActive)
        assertFalse(DevJobState.DONE.isActive || DevJobState.FAILED.isActive || DevJobState.CANCELLED.isActive)
    }

    @Test
    fun `a list keeps the laptop's order and tolerates what is not a list`() {
        val text = """[${running}, {"id": "b", "state": "done", "reply": "Fixed.", "kind": "followup", "parent_id": "20261222T090000Z-ab12cd"}, {"state": "done"}]"""
        val jobs = DevJobJson.parseList(text)!!
        assertEquals(listOf("20261222T090000Z-ab12cd", "b"), jobs.map { it.id })
        assertEquals("Fixed.", jobs[1].reply)
        assertTrue(jobs[1].isFollowUp)
        assertNull(DevJobJson.parseList("""{"detail": "unknown job"}"""))
        assertNull(DevJobJson.parseList("not json"))
        assertNull(DevJobJson.parseList(null))
        assertEquals(emptyList<com.example.tail.data.debug.DevJob>(), DevJobJson.parseList("[]"))
    }

    @Test
    fun `a detail carries the notes the job was filed with and the exact prompt`() {
        val json = JSONObject(running)
            .put("prompt", "## Running unattended\n…")
            .put(
                "notes", org.json.JSONArray()
                    .put(DevItemJson.toNote(item, OWN_PACKAGE))
                    .put(JSONObject().put("noteType", "FOLLOWUP").put("noteText", "and the spacing").put("added", "2026-12-22T09:50:00+00:00"))
            )
        val detail = DevJobJson.parseDetail(json)!!
        assertEquals("## Running unattended\n…", detail.prompt)
        assertEquals(DevJobState.RUNNING, detail.job.state)
        val (first, follow) = detail.notes
        assertEquals("BUG", first.type)
        assertEquals("The watch icon should be black and white", first.text)
        assertEquals("ui/settings/SettingsScreen.kt", first.sourceFile)
        assertNull(first.added)
        assertEquals("FOLLOWUP", follow.type)
        assertEquals("2026-12-22T09:50:00+00:00", follow.added)
        assertNull(DevJobJson.parseDetail(JSONObject("""{"detail": "unknown job"}""")))
    }

    @Test
    fun `an error body yields the bridge's reason and never a dumped array`() {
        assertEquals("unknown project 'pack'; known: tail", DevJobJson.detail("""{"detail": "unknown project 'pack'; known: tail"}""", 400))
        assertEquals("HTTP 503", DevJobJson.detail("""[{"loc": ["query", "x"], "msg": "field required"}]""", 503))
        assertEquals("HTTP 404", DevJobJson.detail(null, 404))
        assertEquals("HTTP 400", DevJobJson.detail("", 400))
    }

    // ── projects ─────────────────────────────────────────────────────────────

    private val projectsJson = """
        {"bridge_reason": null,
         "projects": [
           {"name": "tail", "directory": "/home/twain/AndroidStudioProjects/tail", "packages": ["com.example.tail"],
            "application_ids": ["com.example.tail"], "available": true, "reason": null, "active": {"running": 1, "queued": 2}},
           {"name": "wags", "directory": "/home/twain/Projects/wags", "packages": [],
            "application_ids": ["com.example.wags"], "available": false,
            "reason": "the checkout is missing on this machine: /home/twain/Projects/wags", "git": false,
            "active": {"running": 0, "queued": 0}}],
         "candidates": [
           {"directory": "/home/twain/AndroidStudioProjects/pack", "name": "pack", "application_ids": ["com.example.pack"], "git": true},
           {"directory": "/home/twain/Projects/SleepTool", "name": "SleepTool", "application_ids": [], "git": false}]}
    """.trimIndent()

    @Test
    fun `the projects view parses and round-trips`() {
        val view = DevJobJson.parseProjects(projectsJson)!!
        assertNull(view.bridgeReason)
        val (tail, wags) = view.projects
        assertEquals("tail", tail.name)
        assertEquals(listOf(OWN_PACKAGE), tail.packages)
        assertEquals(1, tail.running)
        assertEquals(2, tail.queued)
        assertTrue(tail.available)
        assertEquals("wags", wags.name)
        assertFalse(wags.available)                       // only a missing checkout refuses a project
        assertTrue(wags.reason!!.startsWith("the checkout is missing"))
        assertFalse(wags.git)                             // no git is a note, not a refusal
        assertTrue(tail.git)
        assertEquals(listOf("pack", "SleepTool"), view.candidates.map { it.name })
        assertFalse(view.candidates[1].git)
        // back into the bridge's shape, and out again: what the phone caches reads the same
        assertEquals(view, DevJobJson.parseProjects(DevJobJson.encodeProjects(view)))
    }

    @Test
    fun `a delete preview says what can be done, what cannot, and which files go back`() {
        val json = """
            {"job": "j1", "can_delete": true, "reason": null, "can_revert": true, "revert_reason": null,
             "files": ["app/a.kt", "app/b.kt"], "more": 3, "count": 5}
        """.trimIndent()
        val view = DevJobJson.parseDeletePreview(json)!!
        assertTrue(view.canDelete)
        assertTrue(view.canRevert)
        assertEquals(listOf("app/a.kt", "app/b.kt"), view.files)
        assertEquals(3, view.more)
        assertEquals(5, view.count)

        val blocked = DevJobJson.parseDeletePreview("""{"can_delete": true, "can_revert": false, "revert_reason": "later jobs"}""")!!
        assertTrue(blocked.canDelete)
        assertFalse(blocked.canRevert)
        assertEquals("later jobs", blocked.revertReason)
        assertEquals(0, blocked.count)
        assertNull(DevJobJson.parseDeletePreview("not json"))
        assertNull(DevJobJson.parseDeletePreview(null))
    }

    @Test
    fun `a delete answer names what went and how much was reverted`() {
        val undone = DevJobJson.parseDeleteResult(JSONObject("""{"deleted": ["j1", "j2"], "reverted": 4, "paths": []}"""))!!
        assertEquals(listOf("j1", "j2"), undone.deleted)
        assertEquals(4, undone.reverted)
        val kept = DevJobJson.parseDeleteResult(JSONObject("""{"deleted": ["j1"], "reverted": null}"""))!!
        assertEquals(listOf("j1"), kept.deleted)
        assertNull(kept.reverted)
        assertNull(DevJobJson.parseDeleteResult(JSONObject("""{"deleted": "j1"}""")))
    }

    // ── approving ────────────────────────────────────────────────────────────

    @Test
    fun `an approve body carries the request id, the note and the app`() {
        val body = DevJobJson.approveBody("req-1", "  ship it  ", appPackage = OWN_PACKAGE, appVersion = "1.0")
        assertEquals("req-1", body.getString("request_id"))
        assertEquals("ship it", body.getString("note"))
        assertEquals(OWN_PACKAGE, body.getString("app_package"))
        assertEquals("1.0", body.getString("app_version"))
        val bare = DevJobJson.approveBody("req-2", "   ", OWN_PACKAGE, null)
        assertFalse(bare.has("note"))                                // nothing typed is nothing sent
        assertFalse(bare.has("app_version"))
    }

    @Test
    fun `a job says whether its work is approved, and a commit job what git reported`() {
        val done = DevJobJson.parseJob(JSONObject(running).put("state", "done"))!!
        assertTrue(done.hasSnapshot)
        assertNull(done.approved)
        assertTrue(done.approves.isEmpty())
        assertNull(done.commit)
        assertFalse(done.isCommit)
        assertEquals("job", done.children.single().kind)              // a view from before approvals existed

        val approved = DevJobJson.parseJob(
            JSONObject(running).put("state", "done").put(
                "approved", JSONObject().put("job", "c9").put("at", "2026-12-22T10:00:00+00:00").put("sha", "abc1234")
            )
        )!!
        assertEquals(DevApproval("c9", "2026-12-22T10:00:00+00:00", "abc1234"), approved.approved)

        val landed = DevJobJson.parseJob(
            JSONObject("""{"id": "c9", "project": "tail", "title": "Commit and push approved work: [BUG] The watch icon", "kind": "commit",
                "parent_id": "20261222T090000Z-ab12cd", "state": "done", "snapshot": null,
                "approves": ["20261222T090000Z-ab12cd", "b2"],
                "commit": {"sha": "abc1234", "subject": "phone: the watch icon", "new_commits": 1, "branch": "main",
                           "upstream": "origin/main", "pushed": true, "extra": [], "staged": []}}"""
        ))!!
        assertTrue(landed.isCommit)
        assertTrue(landed.isFollowUp)                                // filed on the job it approves: under it in the history
        assertFalse(landed.hasSnapshot)
        assertEquals(listOf("20261222T090000Z-ab12cd", "b2"), landed.approves)
        assertEquals(
            DevCommit(sha = "abc1234", subject = "phone: the watch icon", newCommits = 1, branch = "main",
                      upstream = "origin/main", pushed = true),
            landed.commit
        )

        val stopped = DevJobJson.parseJob(
            JSONObject("""{"id": "c9", "state": "failed", "kind": "commit", "parent_id": "a", "snapshot": null,
                "commit": {"sha": null, "new_commits": 0, "pushed": false, "staged": ["app/a.kt"]}}"""
        ))!!
        val commit = stopped.commit!!
        assertNull(commit.sha)
        assertEquals(false, commit.pushed)                           // read, and: not on the remote
        assertEquals(listOf("app/a.kt"), commit.staged)

        // a job's children say which of them is an approval, and which is approved
        val parent = DevJobJson.parseJob(
            JSONObject("""{"id": "a", "state": "done", "snapshot": {"sha": "00"},
                "children": [{"id": "c9", "title": "Commit and push approved work: [BUG] x", "state": "running", "kind": "commit"},
                             {"id": "f1", "title": "↳ and more", "state": "done", "kind": "followup",
                              "approved": {"job": "c9", "sha": "abc1234"}}]}"""
        ))!!
        val (approval, follow) = parent.children
        assertTrue(approval.isCommit && approval.isActive)
        assertFalse(follow.isCommit)
        assertEquals("c9", follow.approved!!.job)
    }

    @Test
    fun `an approval of the wrong shape reads as none, never an exception`() {
        val job = DevJobJson.parseJob(
            JSONObject("""{"id": "a", "state": "done", "approved": "nope", "commit": 5, "approves": "x", "snapshot": {"sha": ""}}"""
        ))!!
        assertNull(job.approved)
        assertNull(job.commit)
        assertTrue(job.approves.isEmpty())
        assertFalse(job.hasSnapshot)
        assertFalse(DevJobJson.parseJob(JSONObject("""{"id": "a", "state": "done", "snapshot": null}"""))!!.hasSnapshot)
    }

    @Test
    fun `an approve preview says what would be committed and pushed, or why not`() {
        val json = """
            {"job": "j1", "project": "tail", "approved": null, "can_approve": true, "reason": null,
             "jobs": [{"id": "j1", "title": "[BUG] Fix it", "state": "done"}, {"id": "j2", "title": "[BUG] Also", "state": "failed"}],
             "files": [{"path": "app/a.kt", "status": "M", "add": 12, "del": 3}, {"path": "app/new.kt", "status": "A", "add": 40, "del": 0}],
             "more": 4, "pending": 6, "unpushed": 2, "remote_ahead": 0, "branch": "main", "upstream": "origin/main",
             "remote": "origin", "repo": true,
             "warnings": ["2 of these files already held edits of your own, uncommitted before the job (app/a.kt) — each is committed whole, those edits with it"]}
        """.trimIndent()
        val view = DevJobJson.parseApprovePreview(json)!!
        assertTrue(view.canApprove)
        assertNull(view.reason)
        assertFalse(view.pushOnly)
        assertEquals(6, view.pending)
        assertEquals(2, view.unpushed)
        assertEquals(4, view.more)
        assertEquals("main", view.branch)
        assertEquals("origin/main", view.upstream)
        assertEquals(listOf("j1", "j2"), view.jobs.map { it.id })
        assertEquals(listOf("failed"), view.jobs.map { it.state }.drop(1))
        assertEquals(DevApproveFile("app/a.kt", "M", 12, 3), view.files.first())
        assertEquals(1, view.warnings.size)

        val pushOnly = DevJobJson.parseApprovePreview("""{"can_approve": true, "pending": 0, "unpushed": 1, "upstream": "origin/main"}""")!!
        assertTrue(pushOnly.pushOnly)
        assertEquals(1, pushOnly.unpushed)

        // a project without a remote: committed, and `unpushed` is not a number there
        val local = DevJobJson.parseApprovePreview(
            """{"can_approve": true, "pending": 3, "unpushed": null, "remote": null, "branch": "main",
                "warnings": ["the repository has no remote: the commit stays on this laptop"]}"""
        )!!
        assertFalse(local.pushOnly)
        assertNull(local.unpushed)
        assertNull(local.remote)

        val blocked = DevJobJson.parseApprovePreview("""{"can_approve": false, "reason": "wait until this job has finished — it is running"}""")!!
        assertFalse(blocked.canApprove)
        assertEquals("wait until this job has finished — it is running", blocked.reason)

        assertNull(DevJobJson.parseApprovePreview("""{"detail": "unknown job"}"""))
        assertNull(DevJobJson.parseApprovePreview("not json"))
        assertNull(DevJobJson.parseApprovePreview(null))
    }

    @Test
    fun `an app finds its project, and a new one its likeliest candidates`() {
        val view = DevJobJson.parseProjects(projectsJson)!!
        assertEquals("tail", view.projectFor(OWN_PACKAGE)?.name)
        assertNull(view.projectFor("com.example.pack"))
        assertNull(view.project("nope"))
        assertEquals("wags", view.project("wags")?.name)
        val forPack = view.suggestionsFor("com.example.pack").map { it.name }
        assertEquals("pack", forPack.first())                       // declares that application id
        assertEquals(setOf("pack", "SleepTool"), forPack.toSet())
    }

    @Test
    fun `offline, Tail alone is linked to itself`() {
        val offline = DevProjectsView.OFFLINE
        assertEquals("tail", offline.projectFor(OWN_PACKAGE)?.name)
        assertNull(offline.projectFor("com.example.pack"))
        // a body that is JSON but not a view reads as an empty one; only unparseable text is null
        val notAView = DevJobJson.parseProjects("""{"detail": "nope"}""")!!
        assertTrue(notAView.projects.isEmpty() && notAView.candidates.isEmpty())
        assertNull(notAView.bridgeReason)
        assertNull(DevJobJson.parseProjects("not json"))
        assertNull(DevJobJson.parseProjects(null))
        assertNull(DevJobJson.parseProjects(""))
    }

    @Test
    fun `a job is the host's that sent it, and so are a view's projects and candidates`() {
        // the JSON has no host in it — the bridge does not know it is one of two; the phone adds it as it reads
        assertEquals(DevHost.LAPTOP, DevJobJson.parseJob(JSONObject(running))!!.host)
        assertEquals(DevHost.SERVER, DevJobJson.parseJob(JSONObject(running), DevHost.SERVER)!!.host)
        assertEquals(DevHost.SERVER, DevJobJson.parseList("[$running]", DevHost.SERVER)!!.single().host)
        assertEquals(DevHost.SERVER, DevJobJson.parseDetail(JSONObject(running), DevHost.SERVER)!!.job.host)
        assertEquals(DevHost.LAPTOP, DevJobJson.parseList("[$running]")!!.single().host)
        val view = DevJobJson.parseProjectsOrNull(projectsJson, DevHost.SERVER)!!
        assertEquals(listOf(DevHost.SERVER), view.projects.flatMap { it.hosts }.distinct())
        assertEquals(listOf(DevHost.SERVER), view.candidates.map { it.host }.distinct())
        assertEquals(view, DevJobJson.parseProjectsOrNull(DevJobJson.encodeProjects(view), DevHost.SERVER))
        assertNull(DevJobJson.parseProjectsOrNull("not json", DevHost.SERVER))

        assertEquals(DevHost.SERVER, DevHost.of("server"))
        assertEquals(DevHost.LAPTOP, DevHost.of("laptop"))
        assertEquals(DevHost.LAPTOP, DevHost.of("vps"))                           // unknown, from a newer app: the laptop, never a crash
        assertEquals(DevHost.LAPTOP, DevHost.of(null))
        assertEquals("Server", DevHost.SERVER.title)
    }

    @Test
    fun `two hosts' views are one - apps joined, jobs summed, hosts named`() {
        val laptop = DevJobJson.parseProjects(projectsJson)!!                 // tail (running 1, queued 2), wags, two candidates
        val broken = DevProjectsView(bridgeReason = "opencode: command not found")   // the server cannot run jobs at all
        val withBrokenServer = DevProjectsView.merge(mapOf(DevHost.LAPTOP to laptop, DevHost.SERVER to broken))
        assertEquals(laptop.projects, withBrokenServer.projects)              // what the laptop has is offered; the reason is not needed
        assertNull(withBrokenServer.bridgeReason)
        assertEquals(laptop.candidates, withBrokenServer.candidates)

        val serverTail = DevProject("tail", "/srv/tail_dev/tail", running = 1, queued = 5)
        val serverPack = DevProject("pack", "/srv/tail_dev/pack", packages = listOf("com.example.pack"), applicationIds = listOf("com.example.pack"),
                                    hosts = listOf(DevHost.SERVER))
        val server = DevProjectsView(projects = listOf(serverTail, serverPack))
        val both = DevProjectsView.merge(mapOf(DevHost.LAPTOP to laptop, DevHost.SERVER to server))
        val tail = both.project("tail")!!
        assertEquals(listOf(DevHost.LAPTOP, DevHost.SERVER), tail.hosts)
        assertEquals("/home/twain/AndroidStudioProjects/tail", tail.directory)         // the first host's paths
        assertEquals(listOf(OWN_PACKAGE), tail.packages)
        assertEquals(2, tail.running)
        assertEquals(7, tail.queued)
        assertEquals(listOf(DevHost.SERVER), both.project("pack")!!.hosts)
        assertEquals("pack", both.projectFor("com.example.pack")!!.name)
        assertEquals(DevHost.LAPTOP, both.project("wags")!!.hosts.single())
        assertEquals(listOf(DevHost.LAPTOP), both.candidates.map { it.host }.distinct())
        assertEquals(laptop.candidates, both.candidates)

        assertEquals("no adb", DevProjectsView.merge(mapOf(DevHost.LAPTOP to DevProjectsView(bridgeReason = "no adb"), DevHost.SERVER to broken)).bridgeReason)
        assertNull(DevProjectsView.merge(mapOf(DevHost.LAPTOP to broken, DevHost.SERVER to server)).bridgeReason)
        assertEquals(serverPack, DevProjectsView.merge(mapOf(DevHost.SERVER to server)).project("pack"))
        assertEquals(DevProjectsView.OFFLINE, DevProjectsView.merge(emptyMap()))
        // cut down to one host: its projects, named as its alone — its candidates, none of the other's
        assertEquals(listOf("tail", "wags"), both.onHost(DevHost.LAPTOP).projects.map { it.name })
        assertEquals(listOf(DevHost.LAPTOP), both.onHost(DevHost.LAPTOP).project("tail")!!.hosts)
        assertEquals(laptop.candidates, both.onHost(DevHost.LAPTOP).candidates)
        assertEquals(listOf("tail", "pack"), both.onHost(DevHost.SERVER).projects.map { it.name })
        assertEquals(listOf(DevHost.SERVER), both.onHost(DevHost.SERVER).project("tail")!!.hosts)
        assertTrue(both.onHost(DevHost.SERVER).candidates.isEmpty())
    }

    @Test
    fun `why the laptop cannot run jobs is passed on`() {
        val view = DevJobJson.parseProjects("""{"bridge_reason": "no opencode binary on PATH", "projects": [], "candidates": []}""")!!
        assertEquals("no opencode binary on PATH", view.bridgeReason)
        assertEquals(view, DevJobJson.parseProjects(DevJobJson.encodeProjects(view)))
    }

    @Test
    fun `a job view of a wrong shape is null, never an exception`() {
        // fields of the wrong type read as absent; the job itself is still a job
        val job = DevJobJson.parseJob(JSONObject("""{"id": "a", "state": "done", "progress": "not an object", "children": [1, "x"], "meta": 5}"""))!!
        assertEquals(DevJobState.DONE, job.state)
        assertEquals(0, job.progressTools)
        assertNull(job.progressLast)
        assertNull(job.appPackage)
        assertNull(job.appVersion)
        assertTrue(job.children.isEmpty())
        assertTrue(DevJobJson.parseDetail(JSONObject("""{"id": "a", "state": "done", "notes": "nope"}"""))!!.notes.isEmpty())
        assertNull(DevJobJson.parseDetail(JSONObject("""{"detail": "unknown job"}""")))
    }

    @Test
    fun `a validation error is summed up, not dumped`() {
        val body = """{"detail": [{"loc": ["query", "project"], "msg": "Field required", "type": "string_type_missing"}]}"""
        assertEquals("query.project: Field required", DevJobJson.detail(body, 422))
        assertEquals("Field required", DevJobJson.detail("""{"detail": [{"msg": "Field required"}]}""", 422))
        assertEquals("HTTP 422", DevJobJson.detail("""{"detail": []}""", 422))
        assertEquals("HTTP 400", DevJobJson.detail("""{"detail": {"code": 7}}""", 400))
        assertEquals("HTTP 500", DevJobJson.detail("""{"detail": ""}""", 500))
    }
}
