package com.fiilda.launcher

import android.content.Context
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AppDisplaySizingPreferencesTest {
    private val context: Context get() = RuntimeEnvironment.getApplication()
    private val preferences get() = context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)

    @Before fun reset() { preferences.edit().clear().commit() }

    @Test fun existingInstallKeepsStandardSizes() {
        assertEquals(AppDisplaySizing(), readAppDisplaySizing(context))
        assertTrue(preferences.all.isEmpty())
    }

    @Test fun savesBothScalesWithoutChangingOtherPreferences() {
        preferences.edit().putString("launcher_theme", "classic").putBoolean(ShowAppLabelsPreferenceKey, false).commit()
        val sizing = AppDisplaySizing(1.25f, 1.4f)
        assertTrue(saveAppDisplaySizing(context, sizing))
        assertEquals(sizing, readAppDisplaySizing(context))
        assertEquals("classic", preferences.getString("launcher_theme", null))
        assertEquals(false, readShowAppLabels(context))
    }

    @Test fun malformedScaleDoesNotDiscardTheOtherSetting() {
        preferences.edit().putString(AppIconScalePreferenceKey, "invalid")
            .putFloat(AppLabelScalePreferenceKey, 1.2f).commit()
        assertEquals(AppDisplaySizing(1f, 1.2f), readAppDisplaySizing(context))
    }

    @Test fun standardCanBeRestoredAfterCustomSizing() {
        saveAppDisplaySizing(context, AppDisplaySizing(0.7f, 1.4f))
        assertTrue(saveAppDisplaySizing(context, AppDisplaySizing()))
        assertEquals(AppDisplaySizing(), readAppDisplaySizing(context))
    }
}
