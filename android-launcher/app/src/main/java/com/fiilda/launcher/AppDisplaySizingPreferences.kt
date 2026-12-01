package com.fiilda.launcher

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.unit.Dp

internal const val AppIconScalePreferenceKey = "app_icon_scale"
internal const val AppLabelScalePreferenceKey = "app_label_scale"

internal fun readAppDisplaySizing(context: Context): AppDisplaySizing {
    val preferences = context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
    return AppDisplaySizing(
        iconScale = runCatching { preferences.getFloat(AppIconScalePreferenceKey, 1f) }.getOrDefault(1f),
        labelScale = runCatching { preferences.getFloat(AppLabelScalePreferenceKey, 1f) }.getOrDefault(1f),
    ).normalized()
}

/** Caller runs the atomic write on IO; slider movement only changes its preview draft. */
internal fun saveAppDisplaySizing(context: Context, sizing: AppDisplaySizing): Boolean = runCatching {
    val value = sizing.normalized()
    context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE).edit()
        .putFloat(AppIconScalePreferenceKey, value.iconScale)
        .putFloat(AppLabelScalePreferenceKey, value.labelScale)
        .commit()
}.getOrDefault(false)

internal val LocalAppDisplaySizingChanger =
    staticCompositionLocalOf<suspend (AppDisplaySizing) -> Boolean> { { false } }

internal data class AppSizePreviewCell(val posture: Posture, val size: Dp)

/** Measured by the real Home grid, including the height-based sideways Home canvas. */
internal class AppSizePreviewMetrics {
    var home by mutableStateOf<AppSizePreviewCell?>(null)
}

internal val LocalAppSizePreviewMetrics = staticCompositionLocalOf { AppSizePreviewMetrics() }
