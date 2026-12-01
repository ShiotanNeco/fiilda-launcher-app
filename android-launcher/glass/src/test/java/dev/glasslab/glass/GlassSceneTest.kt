package dev.glasslab.glass

import androidx.compose.ui.geometry.Rect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class GlassSceneTest {
    @Test
    fun fullyClippedContentDoesNotNeedRecording() {
        assertFalse(glassSceneContentVisible(Rect.Zero))
        assertFalse(glassSceneContentVisible(Rect(20f, 20f, 20f, 100f)))
        assertFalse(glassSceneContentVisible(Rect(20f, 100f, 120f, 100f)))
    }

    @Test
    fun partialContentRemainsVisibleAndUnknownBoundsDrawConservatively() {
        assertTrue(glassSceneContentVisible(Rect(0f, 0f, 1f, 100f)))
        assertTrue(glassSceneContentVisible(Rect(0f, 0f, 100f, 1f)))
        assertTrue(glassSceneContentVisible(null))
        assertTrue(glassSceneContentVisible(Rect(Float.NaN, 0f, 100f, 100f)))
    }

    @Test
    fun contributorOrderFiltersUnavailableDisabledAndTransparentEntries() {
        val result = orderedVisibleGlassContributors(
            listOf(
                GlassSceneOrderEntry(
                    id = 4L,
                    enabled = true,
                    alpha = 1f,
                    zIndex = 2f,
                    captureReady = true,
                    hasFallback = false,
                ),
                GlassSceneOrderEntry(
                    id = 2L,
                    enabled = true,
                    alpha = 1f,
                    zIndex = 0f,
                    captureReady = false,
                    hasFallback = true,
                ),
                GlassSceneOrderEntry(
                    id = 1L,
                    enabled = false,
                    alpha = 1f,
                    zIndex = -2f,
                    captureReady = true,
                    hasFallback = false,
                ),
                GlassSceneOrderEntry(
                    id = 3L,
                    enabled = true,
                    alpha = 0f,
                    zIndex = -1f,
                    captureReady = true,
                    hasFallback = false,
                ),
                GlassSceneOrderEntry(
                    id = 5L,
                    enabled = true,
                    alpha = 1f,
                    zIndex = -1f,
                    captureReady = false,
                    hasFallback = false,
                ),
            ),
        )

        assertEquals(listOf(2L, 4L), result)
    }
}
