package com.example.tail

import com.example.tail.data.AppSettings
import com.example.tail.data.HabitRename
import com.example.tail.data.HabitScreen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.lang.reflect.ParameterizedType
import java.lang.reflect.Type
import kotlin.math.ceil

/**
 * A habit rename must be ONLY a name change. These tests pin the contract
 * from both sides:
 *
 *  1. every setting [HabitRename.HABIT_KEYED_SETTINGS] lists really moves
 *     from the old name to the new one;
 *  2. every String-keyed / String-listing [AppSettings] field is either in
 *     that list or explicitly exempted in [HabitRename.NOT_HABIT_KEYED] —
 *     so a new habit-keyed setting added later fails here until the rename
 *     handles it, instead of silently orphaning a renamed habit.
 */
class HabitRenameSettingsTest {

    private companion object {
        /** Settings whose value sets list habit names (not option/characteristic names). */
        val VALUE_SETS_OF_HABITS = setOf("comboHabitMembers", "conditionalLinkedHabits")
    }

    private val old = "Old Habit"
    private val new = "New Habit"

    /** [AppSettings] with exactly one property set to a value naming [old]. */
    private fun withOnly(fieldName: String): AppSettings {
        // The synthetic default-args constructor is the widest one.
        val ctor = AppSettings::class.java.declaredConstructors.maxByOrNull { it.parameterCount }!!
        val types = ctor.parameterTypes.toList()
        val idx = fieldIndex(fieldName)
        val n = types.size
        // Kotlin's default-arg constructor ends with ceil(P/32) int masks
        // (P = real property count) and the DefaultConstructorMarker.
        var masks = ceil((n - 1) / 32.0).toInt()
        if (ceil((n - masks - 1) / 32.0).toInt() != masks) masks++
        val args = arrayOfNulls<Any?>(n)
        // Primitive parameters need a real value even when defaulted.
        for (i in 0 until n - masks - 1) {
            args[i] = when (types[i]) {
                Integer.TYPE -> 0
                java.lang.Long.TYPE -> 0L
                java.lang.Boolean.TYPE -> false
                java.lang.Double.TYPE -> 0.0
                java.lang.Float.TYPE -> 0f
                else -> null
            }
        }
        args[n - 1] = defaultConstructorMarker()
        for (m in 0 until masks) {
            args[n - masks - 1 + m] = -1 // every bit set = take the default
        }
        // Constructor parameters are erased; the matching declared field keeps
        // the generic type (constructor params and fields share one order).
        args[idx] = sampleValue(
            AppSettings::class.java.declaredFields.filter { !it.name.startsWith("$") }[idx].genericType,
            fieldName
        )
        // Clear the "use default" bit of the one field under test.
        val maskArg = args[n - masks - 1 + idx / 32] as Int
        args[n - masks - 1 + idx / 32] = maskArg and (1 shl (idx % 32)).inv()
        // A readable failure instead of reflection's bare IllegalArgumentException.
        for (i in 0 until n - masks - 1) {
            val a = args[i]
            val takesDefault = ((args[n - masks - 1 + i / 32] as Int) shr (i % 32)) and 1 == 1
            if (!takesDefault) require(a != null && (types[i].isInstance(a) || types[i].isPrimitive && a is Int || a is Boolean && types[i] == java.lang.Boolean.TYPE)) {
                "arg $i (${types[i].typeName}) got ${a?.javaClass?.name} (n=$n masks=$masks idx=$idx field=$fieldName)"
            }
        }
        return ctor.newInstance(*args) as AppSettings
    }

    /** The (otherwise unobtainable) trailing marker of Kotlin's default-args constructor. */
    private fun defaultConstructorMarker(): Any {
        val ctor = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker").declaredConstructors.single()
        ctor.isAccessible = true
        return ctor.newInstance()
    }

    private fun fieldIndex(name: String): Int {
        val fields = AppSettings::class.java.declaredFields.filter { !it.name.startsWith("$") }
        val f = fields.singleOrNull { it.name == name }
            ?: error("AppSettings has no field '$name' — remove it from HabitRename's lists")
        return fields.indexOf(f)
    }

    private fun sampleValue(type: Type, fieldName: String): Any {
        val raw = type.typeName
        return when {
            raw == "java.lang.String" -> old
            raw == "java.util.List<java.lang.String>" -> listOf("Other", old)
            raw == "java.util.Set<java.lang.String>" -> setOf("Other", old)
            raw == "java.util.Map<java.lang.String, java.lang.String>" -> mapOf("Other" to "v", old to "v")
            raw == "java.util.Map<java.lang.String, java.lang.Integer>" -> mapOf("Other" to 2, old to 3)
            raw == "java.util.Map<java.lang.String, java.util.List<java.lang.String>>" ->
                mapOf(old to listOf("a"))
            raw == "java.util.Map<java.lang.String, java.lang.Long>" -> mapOf("Other" to 2L, old to 3L)
            raw.startsWith("java.util.Map<java.lang.String, java.util.List<") -> mapOf("Other" to listOf(1), old to listOf(5))
            // combo members / conditional links hold habit names in the value
            // sets too; characteristics hold option/characteristic names, so
            // there only the key is a habit.
            raw.startsWith("java.util.Map<java.lang.String, java.util.Set<") ->
                if (fieldName in VALUE_SETS_OF_HABITS) mapOf("Other" to setOf("x"), old to setOf(old, "y"))
                else mapOf("Other" to setOf("x"), old to setOf("sweet"))
            raw.startsWith("java.util.Map<java.lang.String, java.util.Map<java.lang.String, java.lang.Integer>") ->
                if (fieldName == "pillMissedReminderDays") mapOf(old to mapOf("Pill" to 2))
                else mapOf(old to mapOf(old to 1, "Other" to 1))
            raw.startsWith("java.util.Map<java.lang.String, java.util.Map<") ->
                mapOf(old to mapOf("Option" to setOf("c")))
            raw == "java.util.List<${HabitScreen::class.qualifiedName}>" ->
                listOf(HabitScreen("s1", "Screen", listOf("Other", old)))
            raw == "java.util.List<com.example.tail.data.HabitScreen>" ->
                listOf(HabitScreen("s1", "Screen", listOf("Other", old)))
            else -> error("No sample value for type $raw (field '$fieldName')")
        }
    }

    @Test
    fun `every listed setting moves from the old name to the new one`() {
        for (name in HabitRename.HABIT_KEYED_SETTINGS) {
            val before = withOnly(name).toString()
            assertTrue("sample for '$name' must name the old habit", before.contains(old))
            // habitIcons is passed in by the caller (the UI layer also
            // materialises a default icon under the new name); the pure
            // re-key stands in for it here.
            val icons = HabitRename.key(withOnly(name).habitIcons, old, new)
            val after = HabitRename.settings(withOnly(name), old, new, habitIcons = icons).toString()
            assertFalse("'$name' still references the old name after a rename:\n$after", after.contains(old))
            assertTrue("'$name' does not reference the new name after a rename:\n$after", after.contains(new))
        }
    }

    @Test
    fun `a habit nothing refers to leaves every setting untouched`() {
        val s = withOnly("habitDividers")
        val after = HabitRename.settings(s, "Unrelated", "Whatever")
        assertEquals(s.habitDividers, after.habitDividers)
        assertTrue(after.habitDividers === s.habitDividers) // same instance: nothing was rebuilt
        assertEquals(s.habitOrder, after.habitOrder)
    }

    @Test
    fun `an unrelated habit is not touched inside the same setting`() {
        val combo = withOnly("comboHabitMembers")
        val after = HabitRename.settings(combo, old, new).comboHabitMembers
        // Key moved, the member named like the habit moved, "Other" is intact.
        assertEquals(mapOf("Other" to setOf("x"), new to setOf(new, "y")), after)
        val order = HabitRename.settings(withOnly("habitOrder"), old, new).habitOrder
        assertEquals(listOf("Other", new), order)
        assertEquals(mapOf("Other" to 2, new to 3), HabitRename.settings(withOnly("habitDividers"), old, new).habitDividers)
        val screens = HabitRename.settings(withOnly("habitScreens"), old, new).habitScreens
        assertEquals(listOf("Other", new), screens.single().habitNames)
    }

    @Test
    fun `nested maps rename the outer and the inner key`() {
        val feed = HabitRename.settings(withOnly("conditionalLinkFeedMinutes"), old, new).conditionalLinkFeedMinutes
        assertEquals(mapOf(new to mapOf(new to 1, "Other" to 1)), feed)
        val values = HabitRename.settings(withOnly("conditionalLinkValues"), old, new).conditionalLinkValues
        assertEquals(mapOf(new to mapOf("Option" to setOf("c"))), values)
    }

    @Test
    fun `no habit-keyed setting is missing from the rename`() {
        val fields = AppSettings::class.java.declaredFields
            .filter { !it.name.startsWith("$") }
            .filter { f ->
                val generic = f.genericType as? ParameterizedType
                generic != null && generic.typeName.contains("String")
            }
            .map { it.name }
        val known = HabitRename.HABIT_KEYED_SETTINGS + HabitRename.NOT_HABIT_KEYED.keys
        val unknown = fields.filter { it !in known }
        assertTrue(
            "AppSettings field(s) that may hold habit names are not handled by a rename: $unknown\n" +
                "Add them to HabitRename.settings + HABIT_KEYED_SETTINGS, or to NOT_HABIT_KEYED with the reason.",
            unknown.isEmpty()
        )
        // And nothing listed has since been deleted from the settings.
        for (name in known) fieldIndex(name)
    }
}
