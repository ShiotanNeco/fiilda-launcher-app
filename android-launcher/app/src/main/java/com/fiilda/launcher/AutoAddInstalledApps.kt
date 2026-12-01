package com.fiilda.launcher

import android.content.Context

// Zero means off; the enable time excludes apps installed before the user opted in.
private const val AutoAddInstalledAppsSinceKey = "auto_add_installed_apps_since"
internal const val AutoAddedAppInstallationsKey = "auto_added_app_installations"

internal fun readAutoAddInstalledAppsSince(context: Context): Long = context
    .getSharedPreferences(FavoritePreferencesName, Context.MODE_PRIVATE)
    .getLong(AutoAddInstalledAppsSinceKey, 0L)

internal fun saveAutoAddInstalledAppsSince(context: Context, enabledSince: Long): Boolean = context
    .getSharedPreferences(FavoritePreferencesName, Context.MODE_PRIVATE)
    .edit()
    .putLong(AutoAddInstalledAppsSinceKey, enabledSince.coerceAtLeast(0L))
    .commit()

internal fun readAutoAddedAppInstallations(context: Context): Map<String, Long> = context
    .getSharedPreferences(FavoritePreferencesName, Context.MODE_PRIVATE)
    .getString(AutoAddedAppInstallationsKey, null)
    ?.lineSequence()
    ?.mapNotNull { line ->
        val fields = line.split('\t', limit = 2)
        val time = fields.getOrNull(1)?.toLongOrNull()?.takeIf { it > 0L }
        if (fields[0].isBlank() || time == null) null else fields[0] to time
    }
    ?.toMap()
    .orEmpty()

internal fun serializeAutoAddedAppInstallations(installations: Map<String, Long>): String =
    installations.toSortedMap().entries.joinToString("\n") { (id, time) -> "$id\t$time" }

internal data class InstalledAppsHomeAddition(
    val favoriteIds: List<String>,
    val layout: HomeLayout,
    val installations: Map<String, Long>,
)

internal fun computeInstalledAppsHomeAddition(
    apps: List<LaunchableApp>,
    enabledSince: Long,
    handledInstallations: Map<String, Long>,
    favoriteIds: List<String>,
    layout: HomeLayout,
): InstalledAppsHomeAddition? {
    if (enabledSince <= 0L) return null
    val newApps = apps.filter { app ->
        app.firstInstallTime > 0L && app.firstInstallTime >= enabledSince &&
            handledInstallations[app.packageIdentity()] != app.firstInstallTime
    }
    if (newApps.isEmpty()) return null
    var updatedLayout = layout
    val updatedFavorites = favoriteIds.toMutableList()
    val favoriteSet = favoriteIds.toMutableSet()
    newApps.forEach { app ->
        val id = favoriteId(app)
        // Folder members are already favorites and must stay in their folder.
        if (favoriteSet.add(id)) {
            updatedFavorites += id
            updatedLayout = addHomeItemToLayout(updatedLayout, id, page = 0)
        }
    }
    return InstalledAppsHomeAddition(
        favoriteIds = updatedFavorites,
        layout = updatedLayout,
        // Retain absent profiles so unlocking one cannot resurrect a manually removed tile.
        installations = handledInstallations + newApps.associate { it.packageIdentity() to it.firstInstallTime },
    )
}
