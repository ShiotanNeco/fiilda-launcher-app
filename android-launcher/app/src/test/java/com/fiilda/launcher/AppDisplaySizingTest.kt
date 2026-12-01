package com.fiilda.launcher

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AppDisplaySizingTest {
    @Test
    fun defaultKeepsEachDevicesFittedBaseline() {
        for (cellDp in listOf(70f, 83f, 110f, 170f)) {
            for (labelDp in listOf(20f, 25f, 32f)) {
                assertEquals(
                    fittedAppIconSizeDp(63f, cellDp, cellDp, labelDp),
                    AppDisplaySizing().fittedIconSizeDp(63f, cellDp, cellDp, labelDp),
                    0.001f,
                )
            }
        }
    }

    @Test
    fun smallDeviceIconGrowsFromItsFittedStandardSize() {
        val standard = AppDisplaySizing().fittedIconSizeDp(63f, 83f, 83f, 25f)
        val larger = AppDisplaySizing(iconScale = 1.3f).fittedIconSizeDp(63f, 83f, 83f, 25f)
        assertTrue(larger > standard)
        assertTrue(larger + 25f <= 83f)
    }

    @Test
    fun largeTextReservesRoomEvenWithMaximumIconScale() {
        for (cellDp in listOf(20f, 60f, 83f, 110f, 170f)) {
            for (fontScale in listOf(1f, 1.3f, 2f, 3f)) {
                val standardLabel = 17f * fontScale * AppLabelLineHeightRatio + 2f
                val actualLabel = 17f * 1.4f * fontScale * AppLabelLineHeightRatio + 2f
                val icon = AppDisplaySizing(1.3f, 1.4f).fittedIconSizeDp(
                    63f, cellDp, cellDp, standardLabel, actualLabel,
                )
                assertTrue(icon >= 0f)
                assertTrue(icon <= cellDp)
                assertTrue(icon <= (cellDp - actualLabel).coerceAtLeast(0f))
            }
        }
    }

    @Test
    fun iconScaleDoesNotChangeLabelsAndLabelScaleDoesNotChangeIconBaseline() {
        assertEquals(17f, AppDisplaySizing(iconScale = 1.3f).labelSizeSp(17f), 0f)
        assertEquals(63f, AppDisplaySizing(labelScale = 1.4f).iconSizeDp(63f), 0f)
        assertEquals(15f * 1.4f, AppDisplaySizing(labelScale = 1.4f).labelSizeSp(15f), 0f)
    }

    @Test
    fun persistedInvalidValuesReturnToSafeRanges() {
        assertEquals(AppDisplaySizing(), AppDisplaySizing(Float.NaN, Float.POSITIVE_INFINITY).normalized())
        assertEquals(AppDisplaySizing(0.7f, 1.4f), AppDisplaySizing(-1f, 9f).normalized())
    }
}
