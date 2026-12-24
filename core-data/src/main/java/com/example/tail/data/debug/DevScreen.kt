package com.example.tail.data.debug

/** Where the user was when an item was written. */
data class DevScreen(
    val label: String,
    /** A Tail navigation route, or another app's activity class. */
    val route: String = "",
    val sourceFile: String = "",
    val sourceFunctions: String = ""
) {
    companion object {
        /** A Tail screen: its name, file and the composables in it (ScreenContextMapper). */
        fun forRoute(route: String?): DevScreen {
            if (route == null) return DevScreen("Tail")
            val context = ScreenContextMapper.resolve(route)
            return DevScreen(context.label, route, context.sourceFile, context.sourceFunctions)
        }

        /** A screen of one of the sister apps: Tail knows the activity, not the source. */
        fun forActivity(className: String?): DevScreen {
            val name = className?.takeIf { it.isNotBlank() } ?: return DevScreen("Unknown screen")
            return DevScreen(DevFormat.activityLabel(name), name)
        }
    }
}
