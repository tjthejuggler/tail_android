package com.example.tail.data.debug

/**
 * Maps a navigation route to human-readable context that helps a programmer LLM
 * find the right source files quickly. Each entry provides the screen label,
 * the primary source file, and key functions/composables in that file.
 *
 * [ScreenContext.sourceFile] is relative to `app/src/main/java/com/example/tail/`.
 * `ScreenContextMapperTest` checks every entry against the tree, so a
 * reorganisation cannot leave the bubble pointing at a file that moved —
 * which is what happened to the first version of this map.
 */
object ScreenContextMapper {

    data class ScreenContext(
        val label: String,
        val sourceFile: String,
        val sourceFunctions: String
    )

    private const val VM = "its state lives in ui/viewmodel/HabitViewModel*.kt"

    private val routeMap: Map<String, ScreenContext> = mapOf(
        "grid" to ScreenContext(
            "Habit Grid", "ui/grid/HabitGridScreen.kt", "HabitGridScreen; $VM"
        ),
        "map" to ScreenContext(
            "Map", "ui/map/MapScreen.kt", "MapScreen; $VM"
        ),
        "map_stats" to ScreenContext(
            "Map Stats", "ui/stats/MapStatsScreen.kt", "MapStatsScreen; $VM"
        ),
        "settings" to ScreenContext(
            "Settings", "ui/settings/SettingsScreen.kt",
            "SettingsScreen — a very large file; search for the section's card by name"
        ),
        "app_stats" to ScreenContext(
            "App Stats", "ui/stats/AppStatsScreen.kt", "AppStatsScreen; $VM"
        ),
        "chess_readiness_stats" to ScreenContext(
            "Chess Readiness Stats", "ui/chess/ChessReadinessStatsScreen.kt",
            "ChessReadinessStatsScreen; $VM (chess parts: HabitViewModelChess.kt)"
        ),
        "quick_capture_history" to ScreenContext(
            "Quick Capture History", "ui/common/QuickCaptureHistoryScreen.kt",
            "QuickCaptureHistoryScreen"
        )
    )

    /** Every route this mapper knows — [ScreenContextMapperTest] walks them all. */
    val knownRoutes: Set<String> get() = routeMap.keys

    /**
     * Resolves a navigation route string to a [ScreenContext].
     * A route without an entry gets its own name as the label and no file
     * hint — never a wrong one.
     */
    fun resolve(route: String?): ScreenContext {
        if (route == null) return ScreenContext("Unknown", "MainActivity.kt", "MainActivity")

        return routeMap[route]
            ?: ScreenContext(route, "Unknown", "Unknown")
    }
}
