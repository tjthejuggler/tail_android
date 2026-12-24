package com.example.tail

import com.example.tail.data.debug.DevHost
import com.example.tail.data.debug.DevItem
import com.example.tail.data.debug.DevItemJson
import com.example.tail.data.debug.DevItemStatus
import com.example.tail.data.debug.DevItemType
import com.example.tail.data.debug.OWN_PACKAGE
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The phone's own storage format for items, and the note the laptop is sent. */
class DevItemJsonTest {

    private fun item(text: String = "The watch icon should be black and white") = DevItem(
        id = "3f2a9c1e-7b4d-4e0a-9f11-2c6d8a5b7e90",
        project = "tail",
        type = DevItemType.BUG,
        text = text,
        status = DevItemStatus.PENDING,
        createdAt = 1_797_924_000_000L,          // 2026-12-22T07:20:00Z
        updatedAt = 1_797_924_060_000L,
        screenRoute = "grid",
        screenLabel = "Habit Grid",
        sourceFile = "ui/grid/HabitGridScreen.kt",
        sourceFunctions = "HabitGridScreen",
        appPackage = OWN_PACKAGE,
        appVersion = "1.0, installed 2026-12-22 07:30",
        replyToJobId = null,
        jobId = null,
        sentAt = 0L,
        lastError = "the laptop did not answer",
        attempts = 2,
        retryAt = 1_797_924_300_000L
    )

    @Test
    fun `an item survives storage and comes back field for field`() {
        val back = DevItemJson.decode(DevItemJson.encode(listOf(item()))).single()
        assertEquals(item(), back)
    }

    @Test
    fun `a follow-up keeps the job it answers`() {
        val follow = item("and the spacing").copy(replyToJobId = "20261222T090000Z-ab12cd", type = DevItemType.NOTE)
        assertEquals(follow, DevItemJson.decode(DevItemJson.encode(listOf(follow))).single())
    }

    @Test
    fun `an item carries the machine it belongs to - one from before there was a server was the laptop's`() {
        val onServer = item().copy(host = DevHost.SERVER)
        assertEquals(onServer, DevItemJson.decode(DevItemJson.encode(listOf(onServer))).single())
        assertEquals("server", JSONArray(DevItemJson.encode(listOf(onServer))).getJSONObject(0).getString("host"))
        assertEquals("laptop", JSONArray(DevItemJson.encode(listOf(item()))).getJSONObject(0).getString("host"))
        // stored before the field existed
        val old = JSONArray().put(JSONArray(DevItemJson.encode(listOf(item()))).getJSONObject(0).apply { remove("host") }).toString()
        assertEquals(DevHost.LAPTOP, DevItemJson.decode(old).single().host)
        assertEquals(DevHost.LAPTOP, DevItemJson.decode("""[{"id": "x", "project": "tail", "text": "t", "host": "mars"}]""").single().host)
    }

    @Test
    fun `what cannot be read is skipped, never thrown`() {
        assertEquals(emptyList<DevItem>(), DevItemJson.decode(null))
        assertEquals(emptyList<DevItem>(), DevItemJson.decode(""))
        assertEquals(emptyList<DevItem>(), DevItemJson.decode("{not an array"))
        val array = JSONArray()
            .put(JSONObject().put("id", "kept").put("project", "tail").put("text", "kept"))
            .put("a string, not an object")
            .put(JSONObject().put("id", "").put("project", "tail").put("text", "no id"))
            .put(JSONObject().put("id", "x").put("project", "").put("text", "no project"))
            .put(JSONObject().put("id", "y").put("project", "tail").put("text", "   "))
            .put(JSONObject().put("id", "z").put("project", "tail").put("text", "no type, odd status").put("type", "??").put("status", "later"))
        val items = DevItemJson.decode(array.toString())
        assertEquals(listOf("kept", "z"), items.map { it.id })
        assertEquals(DevItemType.NOTE, items[1].type)               // the past, read kindly
        assertEquals(DevItemStatus.DRAFT, items[1].status)
        // a stored JSON null is not the string "null"
        val nulls = JSONArray().put(JSONObject().put("id", "n").put("project", "tail").put("text", "t")
            .put("replyToJobId", JSONObject.NULL).put("lastError", JSONObject.NULL))
        val n = DevItemJson.decode(nulls.toString()).single()
        assertNull(n.replyToJobId)
        assertNull(n.lastError)
        assertEquals(0L, n.createdAt)
    }

    @Test
    fun `the request id follows the text so an edit is its own request`() {
        val one = item("first words")
        val sameAgain = one.copy(status = DevItemStatus.SENT, attempts = 5)
        assertEquals(one.requestId, sameAgain.requestId)             // the same words, however re-sent
        assertNotEquals(one.requestId, item("other words").requestId)
        assertNotEquals(one.requestId, one.copy(id = "another-id").requestId)
        // the laptop accepts: letters, digits, _ . : - after a letter or digit, at most 80
        for (text in listOf("", "a".repeat(4000), "ünïcödé ✓ 日本\n\t".repeat(50))) {
            val id = item(text).requestId
            assertTrue(id, Regex("^[A-Za-z0-9][A-Za-z0-9_.:-]{0,79}$").matches(id))
        }
    }

    @Test
    fun `the note carries the keys the bridge copies into the prompt`() {
        val note = DevItemJson.toNote(item("Line one\n\nLine three"), appPackage = OWN_PACKAGE)
        // tail_bridge/dev_job_prompt.py → clean_notes keeps exactly these
        for (key in listOf("id", "timestamp", "screenRoute", "screenLabel", "sourceFile", "sourceFunctions", "noteType", "noteText")) {
            assertTrue("missing $key", note.has(key))
        }
        assertEquals("3f2a9c1e-7b4d-4e0a-9f11-2c6d8a5b7e90", note.getString("id"))
        assertEquals("BUG", note.getString("noteType"))
        assertEquals("Line one\n\nLine three", note.getString("noteText"))
        assertEquals("ui/grid/HabitGridScreen.kt", note.getString("sourceFile"))
        assertEquals("grid", note.getString("screenRoute"))
        assertEquals("Habit Grid", note.getString("screenLabel"))
        assertEquals("2026-12-22T07:20:00Z", note.getString("timestamp"))   // UTC, to the second
        assertEquals(OWN_PACKAGE, note.getString("appPackage"))
    }

    @Test
    fun `a note from a sister app has its activity and no invented source file`() {
        val pack = item("Crashes on start").copy(
            project = "pack", appPackage = "com.example.pack",
            screenRoute = "com.example.pack.ui.MainActivity", screenLabel = "MainActivity",
            sourceFile = "", sourceFunctions = ""
        )
        val note = DevItemJson.toNote(pack, appPackage = "com.example.pack")
        assertEquals("com.example.pack.ui.MainActivity", note.getString("screenRoute"))
        assertEquals("MainActivity", note.getString("screenLabel"))
        assertEquals("", note.getString("sourceFile"))
        assertEquals("", note.getString("sourceFunctions"))
        assertTrue(note.has("appPackage"))
        assertFalse(DevItemJson.toNote(pack, appPackage = "  ").has("appPackage"))
    }

    @Test
    fun `a note is cut at the longest the laptop takes whole`() {
        val long = "x".repeat(DevItemJson.MAX_TEXT + 500)
        assertEquals(DevItemJson.MAX_TEXT, DevItemJson.toNote(item(long), null).getString("noteText").length)
    }

    @Test
    fun `saved notes from before the popup come back as drafts for Tail`() {
        val old = JSONObject()
            .put("id", "1734860000123")
            .put("timestamp", "2026-12-22 17:01:02")
            .put("screenRoute", "settings")
            .put("screenLabel", "Settings")
            .put("sourceFile", "ui/settings/SettingsScreen.kt")
            .put("sourceFunctions", "SettingsScreen")
            .put("noteType", "FEATURE")
            .put("noteText", "Dark mode for the map")
        val item = DevItemJson.fromLegacyNote(old)!!
        assertEquals("1734860000123", item.id)
        assertEquals("tail", item.project)
        assertEquals(OWN_PACKAGE, item.appPackage)
        assertEquals(DevItemType.FEATURE, item.type)
        assertEquals(DevItemStatus.DRAFT, item.status)
        assertEquals("Dark mode for the map", item.text)
        assertEquals("ui/settings/SettingsScreen.kt", item.sourceFile)
        assertEquals("settings", item.screenRoute)
        // "2026-12-22 17:01:02" in the phone's zone: the same wall-clock time, whatever the zone
        val local = java.time.Instant.ofEpochMilli(item.createdAt)
            .atZone(java.time.ZoneId.systemDefault()).toLocalDateTime()
        assertEquals(java.time.LocalDateTime.of(2026, 12, 22, 17, 1, 2), local)
        assertNull(DevItemJson.fromLegacyNote(JSONObject().put("id", "1").put("noteText", " ")))
        assertNull(DevItemJson.fromLegacyNote(JSONObject().put("noteText", "no id")))
    }
}
