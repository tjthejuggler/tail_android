package com.example.tail.data.debug

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * The dev popup's repository as the app builds it: the laptop's bridge and
 * the server's, the items and the bridges' last answers where the app keeps
 * them, and whether the server is used as the laptop's backup, as the user
 * set it (Settings → Bridge).
 *
 * In a file of its own only so that DevRepository stays about behaviour.
 */
internal fun buildDevRepository(context: Context): DevRepository {
    val prefs = DebugPreferences(context)
    prefs.cleanLegacyOnce(context)
    return DevRepository(
        store = DevItemStore(prefs.loadDevItems()) { prefs.saveDevItems(it) },
        cache = DevCache({ prefs.devCacheJson }, { prefs.devCacheJson = it }),
        api = DevJobClient(context),
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Default),
        installedLabel = { packageName -> installedLabel(context, packageName) },
        ignored = DevIgnoreList(prefs.ignoredApps) { prefs.ignoredApps = it },
        server = DevJobClient(context, DevHost.SERVER),
        serverAsBackup = { prefs.devJobsOnServer }
    )
}

/** `1.0, installed 2026-12-22 07:30` — tells the agent which build the phone runs. */
private fun installedLabel(context: Context, packageName: String): String? = try {
    val info = context.packageManager.getPackageInfo(packageName, 0)
    val installed = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date(info.lastUpdateTime))
    "${info.versionName}, installed $installed"
} catch (_: PackageManager.NameNotFoundException) {
    null
} catch (_: Exception) {
    null
}
