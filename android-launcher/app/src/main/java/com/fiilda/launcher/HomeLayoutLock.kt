package com.fiilda.launcher

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.runtime.compositionLocalOf

internal const val HomeLayoutLockedKey = "home_layout_locked"
internal val LocalHomeLayoutLocked = compositionLocalOf { false }

internal fun readHomeLayoutLocked(context: Context): Boolean =
    context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
        .getBoolean(HomeLayoutLockedKey, false)

internal fun editHomeLayoutLock(context: Context, locked: Boolean): SharedPreferences.Editor =
    context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
        .edit().putBoolean(HomeLayoutLockedKey, locked)
