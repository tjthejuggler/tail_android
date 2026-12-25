package com.example.tail.ui.common

import com.example.tail.data.ai.AiChatMessage
import com.example.tail.data.ai.AiConversation
import com.example.tail.data.ai.AiConversationJson
import com.example.tail.data.ai.AiPlan
import com.example.tail.data.ai.AiPlanOp
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZoneOffset

class AiConversationJsonTest {

    private val plan = AiPlan(
        "Split dinner",
        listOf(
            AiPlanOp("set_habit_value", "Read", "2026-12-25", value = 3),
            AiPlanOp(
                "add_meal_log", "Eat", "2026-12-25", time = "14:00:00", title = "Lunch",
                calories = 600, proteinGrams = 15.0, carbsGrams = 95.5, fatGrams = null,
                ingredients = listOf("rice", "papadum"), sourceLogId = "abc-1"
            ),
            AiPlanOp("copy_timestamps", "Stand", "2026-12-25", sourceHabit = "Program",
                replaceExisting = true),
            AiPlanOp("add_timestamps", "Walk", "2026-12-25", times = listOf("08:00:00", "09:30:00"))
        )
    )

    private val conversation = AiConversation(
        id = 42L,
        title = "split dinner please",
        updatedAtMillis = 1_700_000_000_000L,
        messages = listOf(
            AiChatMessage("assistant", "Hi!"),
            AiChatMessage("user", "split dinner please"),
            AiChatMessage("error", "Request failed: boom")
        ),
        llmHistory = listOf(JSONObject("""{"role":"user","content":"split dinner please"}""")),
        pendingPlan = plan,
        draft = "half typed"
    )

    @Test
    fun roundTripKeepsEverything() {
        val back = AiConversationJson.decode(AiConversationJson.encode(conversation))!!
        assertEquals(conversation.id, back.id)
        assertEquals(conversation.title, back.title)
        assertEquals(conversation.updatedAtMillis, back.updatedAtMillis)
        assertEquals(conversation.messages, back.messages)
        assertEquals(conversation.draft, back.draft)
        assertEquals(conversation.llmHistory.map { it.toString() }, back.llmHistory.map { it.toString() })
        assertEquals(plan, back.pendingPlan)
    }

    @Test
    fun roundTripWithoutPlan() {
        val plain = conversation.copy(pendingPlan = null, llmHistory = emptyList())
        val back = AiConversationJson.decode(AiConversationJson.encode(plain))!!
        assertNull(back.pendingPlan)
        assertTrue(back.llmHistory.isEmpty())
        assertEquals(plain, back)
    }

    @Test
    fun corruptOrEmptyTextGivesNull() {
        assertNull(AiConversationJson.decode(""))
        assertNull(AiConversationJson.decode("not json"))
        assertNull(AiConversationJson.decode("[]"))
    }

    @Test
    fun titleComesFromFirstUserMessageOnOneLine() {
        assertEquals("a b c", AiConversationJson.titleOf(listOf(AiChatMessage("user", "  a\n b   c "))))
        assertEquals("Conversation", AiConversationJson.titleOf(listOf(AiChatMessage("assistant", "Hi"))))
        assertEquals(60, AiConversationJson.titleOf(listOf(AiChatMessage("user", "x".repeat(200)))).length)
    }

    @Test
    fun historyTimeFormat() {
        assertEquals(
            "2023-11-14 22:13",
            formatConversationTime(1_700_000_000_000L, ZoneOffset.UTC)
        )
        // No time recorded shows as the epoch in the given zone.
        assertEquals("1970-01-01 00:00", formatConversationTime(0L, ZoneOffset.UTC))
    }
}
