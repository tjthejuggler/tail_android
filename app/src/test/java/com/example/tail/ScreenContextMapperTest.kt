package com.example.tail

import com.example.tail.data.debug.ScreenContextMapper
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * The dev bubble tells the laptop's agent which file a note is about. The
 * first version of the map pointed at three files that had all moved in a
 * reorganisation and nothing noticed for five months — so now every entry is
 * checked against the real tree.
 *
 * Paths are relative to `app/src/main/java/com/example/tail/`, which is also
 * the working directory of this module's unit tests.
 */
class ScreenContextMapperTest {

    private val sourceRoot = File("src/main/java/com/example/tail")

    @Test
    fun `every mapped screen points at a file that exists and holds the composable it names`() {
        assertTrue("expected the app module's source root at ${sourceRoot.absolutePath}", sourceRoot.isDirectory)
        for (route in ScreenContextMapper.knownRoutes) {
            val ctx = ScreenContextMapper.resolve(route)
            val file = File(sourceRoot, ctx.sourceFile)
            assertTrue("'$route' → ${ctx.sourceFile} does not exist", file.isFile)
            val composable = ctx.sourceFunctions.substringBefore(' ').substringBefore(';').substringBefore('(')
            val text = file.readText()
            assertTrue("'$route' → ${ctx.sourceFile} has no `fun $composable(`", "fun $composable(" in text)
            assertFalse("'$route' has no sourceFunctions hint", ctx.sourceFunctions.isBlank())
            assertFalse("'$route' has no label", ctx.label.isBlank())
        }
    }

    @Test
    fun `the screens the app navigates to are all mapped`() {
        // Route strings as MainActivity's NavHost spells them.
        for (route in listOf("grid", "map", "map_stats", "settings", "app_stats",
                             "chess_readiness_stats", "quick_capture_history")) {
            assertTrue("route '$route' is not mapped", route in ScreenContextMapper.knownRoutes)
        }
    }

    @Test
    fun `an unmapped route gets no file hint rather than a wrong one`() {
        val ctx = ScreenContextMapper.resolve("some_future_screen")
        assertEquals("some_future_screen", ctx.label)
        assertEquals("Unknown", ctx.sourceFile)
        assertEquals("Unknown", ctx.sourceFunctions)
    }

    @Test
    fun `no route still points at the activity`() {
        val ctx = ScreenContextMapper.resolve(null)
        assertEquals("Unknown", ctx.label)
        assertEquals("MainActivity.kt", ctx.sourceFile)
        assertTrue(File(sourceRoot, ctx.sourceFile).isFile)
    }
}
