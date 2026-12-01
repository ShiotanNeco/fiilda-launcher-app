package com.fiilda.launcher

import androidx.compose.runtime.staticCompositionLocalOf

internal const val MinAppIconScale = 0.7f
internal const val MaxAppIconScale = 1.3f
internal const val MinAppLabelScale = 0.8f
internal const val MaxAppLabelScale = 1.4f

/** Multipliers preserve each screen's existing dp/sp baseline, including Fold posture changes. */
internal data class AppDisplaySizing(
    val iconScale: Float = 1f,
    val labelScale: Float = 1f,
) {
    fun normalized() = AppDisplaySizing(
        iconScale = iconScale.takeIf(Float::isFinite)?.coerceIn(MinAppIconScale, MaxAppIconScale) ?: 1f,
        labelScale = labelScale.takeIf(Float::isFinite)?.coerceIn(MinAppLabelScale, MaxAppLabelScale) ?: 1f,
    )

    fun iconSizeDp(standardDp: Float): Float = standardDp * normalized().iconScale

    fun labelSizeSp(standardSp: Float): Float = standardSp * normalized().labelScale

    fun fittedIconSizeDp(
        preferredDp: Float,
        availableWidthDp: Float,
        availableHeightDp: Float,
        standardLabelHeightDp: Float = 0f,
        labelHeightDp: Float = standardLabelHeightDp,
    ): Float {
        val standardIcon = fittedAppIconSizeDp(
            preferredDp, availableWidthDp, availableHeightDp, standardLabelHeightDp,
        )
        // Scale the fitted baseline, so small-screen icons also grow; reserve the actual sp label.
        return minOf(
            iconSizeDp(standardIcon),
            availableWidthDp.coerceAtLeast(0f),
            (availableHeightDp - labelHeightDp).coerceAtLeast(0f),
        )
    }
}

internal val LocalAppDisplaySizing = staticCompositionLocalOf { AppDisplaySizing() }
