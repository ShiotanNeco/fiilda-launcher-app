package com.fiilda.launcher

import android.content.Context
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppLabelOverridesTest {
    private val personal = launcherAppId("example.mail", ".Main")
    private val work = launcherAppId("example.mail", ".Main", 10L)

    @Test
    fun drawerOverridesSurviveBackupByProfileAndResetIndependently() {
        val context: Context = RuntimeEnvironment.getApplication()
        val overrides = mapOf(personal to true, work to false)
        assertTrue(editAppLabelOverrides(context, overrides).commit())
        assertTrue(saveShowAppLabels(context, false))
        val backup = serializeLauncherBackup(createLauncherBackup(context))
        assertTrue(editAppLabelOverrides(context, emptyMap()).commit())
        assertTrue(saveShowAppLabels(context, true))

        val parsed = parseLauncherBackup(backup) as LauncherBackupParseResult.Success
        assertTrue(restoreLauncherBackup(context, parsed.payload))
        assertFalse(readShowAppLabels(context))
        assertEquals(overrides, readAppLabelOverrides(context))

        editAppLabelOverrides(context, readAppLabelOverrides(context) - personal).apply()
        assertTrue(saveShowAppLabels(context, true))
        assertEquals(mapOf(work to false), readAppLabelOverrides(context))
    }

    @Test
    fun followsFavoriteRenamesWithoutReplacingExplicitChoicesOrDrawerOnlyApps() {
        val context: Context = RuntimeEnvironment.getApplication()
        val newId = launcherAppId("example.mail", ".Replacement")
        val drawerOnly = launcherAppId("example.maps", ".Main")
        val labels = mapOf(drawerOnly to true, personal to false, work to false)
        assertTrue(editAppLabelOverrides(context, labels).commit())
        val renames = mapOf(personal to newId)
        assertTrue(persistHomeLayoutTransaction(context, HomeLayout.empty(), appLabelRenames = renames))
        val expected = mapOf(newId to false, work to false, drawerOnly to true)
        assertEquals(expected, readAppLabelOverrides(context))
        assertEquals(expected + (newId to true), (labels + (newId to true)).renameLabelOverrides(renames))
    }

    @Test
    fun missingOrInvalidOverridesKeepTheDefaultAndRetainValidSiblings() {
        assertTrue(parseAppLabelOverrides(null).isEmpty())
        val json = JSONObject().put(personal, false).put(work, "true").put("folder:1", true)
        assertEquals(mapOf(personal to false), parseAppLabelOverrides(json))
    }
}
