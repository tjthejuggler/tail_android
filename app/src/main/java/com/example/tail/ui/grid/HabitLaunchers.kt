package com.example.tail.ui.grid

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import com.example.tail.data.launchShortcutEntry
import com.example.tail.data.normalizeLongPressUri
import com.example.tail.data.parseHabitLink

/**
 * Launch helpers behind the habit long-press. They centralize the two
 * fallback chains that used to live inline in HabitGridScreen's long-press
 * handler so the single-URL action and the link associations share one
 * implementation.
 */
internal object HabitLauncher {

    /**
     * Opens an app-association entry: a plain package name or an encoded
     * shortcut/activity reference ([com.example.tail.data.parseShortcutEntry]).
     * Shortcut entries launch their specific shortcut; when that is not
     * possible the app's own launch intent is used so the long-press never
     * dead-ends.
     */
    fun openApp(context: Context, entry: String) {
        if (!launchShortcutEntry(context, entry)) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(entry)
            if (launchIntent != null) {
                context.startActivity(launchIntent)
            }
        }
    }

    /**
     * Opens [url] with ACTION_VIEW.
     *
     * Resolution order:
     *  1. [app] when given (the single-URL action's "Open in app" choice);
     *  2. otherwise the link's preferred app — the YouTube app for
     *     youtube.com links ([com.example.tail.data.HabitLink.preferredApp]);
     *  3. whatever the system defaults to (browser for https, the target app
     *     for deep links such as `obsidian://…`).
     *
     * A preferred app that is missing or declines the link falls through
     * silently; an app the user picked explicitly gets a toast explaining
     * the fallback, as before. When nothing at all can open the link the
     * user is told instead of the long-press doing nothing.
     *
     * Returns true when something was started.
     */
    fun openLink(context: Context, url: String, app: String? = null): Boolean {
        // Normalize again at launch so legacy entries saved before URI
        // normalization exist still resolve.
        val normalizedUrl = normalizeLongPressUri(url)
        val uri = Uri.parse(normalizedUrl)
        fun viewIntent() = Intent(Intent.ACTION_VIEW, uri)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

        val explicitApp = app?.takeIf { it.isNotBlank() }
        val preferredApp = explicitApp ?: parseHabitLink(normalizedUrl).preferredApp
        if (preferredApp != null) {
            try {
                context.startActivity(viewIntent().setPackage(preferredApp))
                return true
            } catch (_: Exception) {
                // Chosen app can't handle this URL — fall back to any handler
                if (explicitApp != null) {
                    // Tell the user WHY the browser opened — the chosen app
                    // declares no intent filter for this link's host/path.
                    val appLabel = try {
                        context.packageManager.getApplicationLabel(
                            context.packageManager.getApplicationInfo(explicitApp, 0)
                        ).toString()
                    } catch (_: Exception) {
                        explicitApp
                    }
                    Toast.makeText(
                        context,
                        "$appLabel can't open this link — opening in browser",
                        Toast.LENGTH_LONG
                    ).show()
                }
            }
        }
        try {
            context.startActivity(viewIntent())
            return true
        } catch (_: Exception) {
            // No handler at all — tell the user
            val scheme = uri.scheme ?: normalizedUrl.take(20)
            Toast.makeText(
                context,
                "No app found that opens \"$scheme\" links",
                Toast.LENGTH_LONG
            ).show()
            return false
        }
    }
}
