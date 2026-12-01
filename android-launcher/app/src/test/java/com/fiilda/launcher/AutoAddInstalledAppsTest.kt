package com.fiilda.launcher

import android.content.Context
import android.content.pm.ActivityInfo
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.ResolveInfo
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.UserHandle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class AutoAddInstalledAppsTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val original = HomeLayout(
        order = listOf("widget:clock", "old/Main", "folder:1"),
        narrowOrder = listOf("folder:1", "old/Main", "widget:clock"),
        narrowPageById = mapOf("widget:clock" to 0, "old/Main" to 2, "folder:1" to 1),
        pageCount = 4,
    )

    @Before fun resetPreferences() {
        context.getSharedPreferences(FavoritePreferencesName, Context.MODE_PRIVATE).edit().clear().commit()
    }

    @Test fun defaultsOffAndSettingSurvivesReads() {
        assertEquals(0L, readAutoAddInstalledAppsSince(context))
        assertTrue(saveAutoAddInstalledAppsSince(context, 100L))
        assertEquals(100L, readAutoAddInstalledAppsSince(context))
        assertTrue(saveAutoAddInstalledAppsSince(context, 0L))
        assertEquals(0L, readAutoAddInstalledAppsSince(context))
        assertNull(add(listOf(app("new", 150L)), since = 0L))
    }

    @Test fun onlyNewInstallationsAreAppendedAndBothOrdersAndPagesSurvive() {
        val result = add(listOf(app("old", 99L), app("new", 150L), app("unknown", 0L)))!!
        assertEquals(listOf("old/Main", "new/Main"), result.favoriteIds)
        assertEquals(original.order + "new/Main", result.layout.order)
        assertEquals(original.narrowOrder + "new/Main", result.layout.narrowOrder)
        assertEquals(0, result.layout.pageOf("new/Main"))
        assertEquals(2, result.layout.pageOf("old/Main"))
        assertEquals(4, result.layout.pageCount)
    }

    @Test fun refreshUpdateAndRenamedActivityDoNotReAddRemovedTiles() {
        val handled = mapOf("new" to 150L)
        assertNull(add(listOf(app("new", 150L)), handled = handled))
        assertNull(add(listOf(app("new", 150L, activity = "Renamed")), handled = handled))
        // The same package installed again is a new installation.
        assertEquals("new/Main", add(listOf(app("new", 200L)), handled = handled)!!.favoriteIds.last())
    }

    @Test fun manuallyAddedAndFolderFavoritesAreNotMovedOrDuplicated() {
        val result = add(
            listOf(app("old", 150L), app("member", 150L), app("new", 150L)),
            favorites = listOf("old/Main", "member/Main"),
        )!!
        assertEquals(listOf("old/Main", "member/Main", "new/Main"), result.favoriteIds)
        assertFalse("member/Main" in result.layout.allIds)
        assertEquals(2, result.layout.pageOf("old/Main"))
        assertEquals(setOf("old", "member", "new"), result.installations.keys)
    }

    @Test fun allLauncherEntriesAreAddedOnceAndProfilesHaveSeparateIdentities() {
        val personal = app("new", 150L)
        val work = personal.copy(profile = LauncherAppProfile(UserHandle.getUserHandleForUid(1_000_000), 42L))
        val result = add(listOf(personal, personal, personal.copy(className = "Second"), work))!!
        assertEquals(listOf("old/Main", "new/Main", "new/Second", "new@42/Main"), result.favoriteIds)
        assertEquals(setOf("new", "new@42"), result.installations.keys)
        assertNull(add(listOf(work), handled = result.installations))
    }

    @Test fun reEnablingDoesNotBackfillAppsInstalledWhileOff() {
        assertNull(add(listOf(app("off-period", 180L)), since = 200L))
        assertEquals("later/Main", add(listOf(app("later", 201L)), since = 200L)!!.favoriteIds.last())
    }

    @Test fun absentProfilesRemainHandledAndUnknownInstallTimesCanBeRetried() {
        val result = add(listOf(app("new", 150L)), handled = mapOf("work@42" to 120L))!!
        assertEquals(120L, result.installations["work@42"])
        assertFalse("unknown" in result.installations)
        assertNull(add(listOf(app("unknown", 0L))))
        assertNotNull(add(listOf(app("unknown", 160L))))
    }

    @Test fun installationAndHomeRecordsCommitTogetherAndStaleLayoutDoesNotConsumeInstall() {
        assertTrue(persistHomeLayoutTransaction(context, original, favoriteIds = listOf("old/Main")))
        val result = add(listOf(app("new", 150L)))!!
        assertFalse(persistHomeLayoutTransaction(
            context, result.layout, favoriteIds = result.favoriteIds,
            expectedLayout = HomeLayout.empty(), autoAddedAppInstallations = result.installations,
        ))
        assertTrue(readAutoAddedAppInstallations(context).isEmpty())
        assertEquals(original, parseHomeLayout(readHomeLayoutRaw(context)))
        assertTrue(persistHomeLayoutTransaction(
            context, result.layout, favoriteIds = result.favoriteIds,
            expectedLayout = original, autoAddedAppInstallations = result.installations,
        ))
        assertEquals(result.installations, readAutoAddedAppInstallations(context))
        assertEquals(result.favoriteIds, readFavoriteIds(context))
        assertEquals(result.layout, parseHomeLayout(readHomeLayoutRaw(context)))
        assertEquals(result.layout.toHomePages(), parseHomePages(readHomePagesRaw(context)))
        assertEquals(result.layout.toHomePages()[0], readHomeOrder(context))
        assertNull(add(listOf(app("new", 150L)), handled = readAutoAddedAppInstallations(context)))
    }

    @Test fun lockingAfterAnAutoAddIsPlannedKeepsTheLayoutAndInstallRecordUnchanged() {
        assertTrue(persistHomeLayoutTransaction(context, original))
        val addition = requireNotNull(add(listOf(app("new", 150L))))
        assertFalse(readHomeLayoutLocked(context))
        editHomeLayoutLock(context, true).apply()
        assertFalse(persistHomeLayoutTransaction(
            context, addition.layout, favoriteIds = addition.favoriteIds,
            expectedLayout = original, autoAddedAppInstallations = addition.installations,
        ))
        assertEquals(original, parseHomeLayout(readHomeLayoutRaw(context)))
        assertTrue(readAutoAddedAppInstallations(context).isEmpty())
    }

    @Test fun catalogReusesPackageFirstInstallTimeRatherThanUpdateTime() = runTest {
        val appInfo = ApplicationInfo().apply { packageName = "new" }
        shadowOf(context.packageManager).installPackage(PackageInfo().apply {
            packageName = "new"
            applicationInfo = appInfo
            firstInstallTime = 50L
            lastUpdateTime = 150L
        })
        val resolved = ResolveInfo().apply {
            nonLocalizedLabel = "New"
            activityInfo = ActivityInfo().apply {
                packageName = "new"
                name = "Main"
                applicationInfo = appInfo
            }
        }
        shadowOf(context.packageManager).addResolveInfoForIntent(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER), resolved,
        )
        val apps = queryLaunchableApps(context).filter { it.packageName == "new" }
        assertEquals(50L, apps.single().firstInstallTime)
        assertNull(add(apps))
    }

    private fun add(
        apps: List<LaunchableApp>,
        since: Long = 100L,
        handled: Map<String, Long> = emptyMap(),
        favorites: List<String> = listOf("old/Main"),
    ) = computeInstalledAppsHomeAddition(apps, since, handled, favorites, original)

    private fun app(pkg: String, installed: Long, activity: String = "Main") = LaunchableApp(
        packageName = pkg, className = activity, label = pkg, icon = ColorDrawable(),
        tileColorArgb = 0, tileContentColorArgb = 0, firstInstallTime = installed,
    )
}
