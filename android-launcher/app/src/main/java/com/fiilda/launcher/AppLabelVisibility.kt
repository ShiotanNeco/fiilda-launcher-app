package com.fiilda.launcher

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.Composable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.staticCompositionLocalOf
import org.json.JSONObject

internal fun Map<String, Boolean>.renameLabelOverrides(renames: Map<String, String>): Map<String, Boolean> {
    if (renames.isEmpty()) return this
    val result = toMutableMap()
    for ((old, new) in renames) {
        val visible = result.remove(old) ?: continue
        result.putIfAbsent(new, visible)
    }
    return result
}

/** Stable preference key for the launcher-wide app-name visibility setting. */
internal const val ShowAppLabelsPreferenceKey = "show_app_labels"
internal const val AppLabelOverridesPreferenceKey = "app_label_overrides"
internal const val DefaultShowAppLabels = true

/**
 * Keeps the missing-value behavior explicit and independently testable. Existing installs have no
 * record yet, so app names remain visible unless the user has deliberately disabled them.
 */
internal fun showAppLabelsFromStoredValue(storedValue: Boolean?): Boolean =
    storedValue ?: DefaultShowAppLabels

/** Returns whether a label should be drawn; shortcut labels are intentionally unaffected. */
internal fun shouldRenderAppLabel(
    showAppLabels: Boolean,
    isAppLabel: Boolean = true,
    overrideValue: Boolean? = null,
): Boolean = !isAppLabel || (overrideValue ?: showAppLabels)

@Composable
internal fun isAppLabelVisible(appId: String?): Boolean = shouldRenderAppLabel(
    showAppLabels = LocalShowAppLabels.current,
    isAppLabel = appId != null,
    overrideValue = appId?.let { LocalAppLabelOverrides.current[it] },
)

// The absence of an ID means "follow the default", even after the default changes.
internal fun parseAppLabelOverrides(json: JSONObject?): Map<String, Boolean> = buildMap {
    if (json == null) return@buildMap
    for (id in json.keys()) {
        val visible = json.opt(id) as? Boolean ?: continue
        if (id.substringBefore('/').isNotBlank() && id.substringAfter('/', "").isNotBlank()) {
            put(id, visible)
        }
    }
}

internal fun readAppLabelOverrides(context: Context): Map<String, Boolean> = runCatching {
    val raw = context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
        .getString(AppLabelOverridesPreferenceKey, null) ?: return emptyMap()
    parseAppLabelOverrides(JSONObject(raw))
}.getOrDefault(emptyMap())

internal fun editAppLabelOverrides(
    context: Context,
    overrides: Map<String, Boolean>,
): SharedPreferences.Editor = context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
    .edit().putString(AppLabelOverridesPreferenceKey, JSONObject(overrides).toString())

internal fun readShowAppLabels(context: Context): Boolean = runCatching {
    val preferences = context.getSharedPreferences(
        LauncherThemePreferencesName,
        Context.MODE_PRIVATE,
    )
    showAppLabelsFromStoredValue(
        preferences.getBoolean(ShowAppLabelsPreferenceKey, DefaultShowAppLabels),
    )
}.getOrDefault(DefaultShowAppLabels)

/** Uses commit so callers can keep Compose state unchanged when the write fails. */
internal fun saveShowAppLabels(context: Context, show: Boolean): Boolean = runCatching {
    context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
        .edit()
        .putBoolean(ShowAppLabelsPreferenceKey, show)
        .commit()
}.getOrDefault(false)

internal val LocalShowAppLabels = staticCompositionLocalOf { DefaultShowAppLabels }
internal val LocalAppLabelOverrides = compositionLocalOf { emptyMap<String, Boolean>() }
internal val LocalShowAppLabelsChanger = staticCompositionLocalOf<(Boolean) -> Boolean> {
    { false }
}
