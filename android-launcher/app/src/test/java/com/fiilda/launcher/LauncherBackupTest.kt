package com.fiilda.launcher

import android.content.Context
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import java.io.File
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class LauncherBackupTest {
    private lateinit var context: Context

    private val samplePngBytes = byteArrayOf(
        0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
        0x00, 0x00, 0x00, 0x0D, 0x49, 0x48, 0x44, 0x52,
    )

    @Before
    fun setUp() {
        context = RuntimeEnvironment.getApplication()
        clearAllStorage()
    }

    @After
    fun tearDown() {
        clearAllStorage()
    }

    @Test
    fun serializeAndParseRoundTripPreservesHomeAndSettings() {
        val iconBase64 = Base64.getEncoder().encodeToString(samplePngBytes)
        val original = LauncherBackupPayload(
            schemaVersion = LauncherBackupSchemaVersion,
            appVersion = "03.2.2",
            exportedAtMillis = 1763600000000L,
            home = BackupHomeData(
                favoriteIds = listOf("com.example.a/.Main", "com.example.b/.Main"),
                mainHomePage = 1,
                layout = HomeLayout(
                    order = listOf(
                        "widget:clock",
                        "com.example.a/.Main",
                        "folder:work",
                        "widget:weblink:abc123",
                    ),
                    narrowOrder = listOf(
                        "com.example.a/.Main",
                        "widget:clock",
                        "folder:work",
                        "widget:weblink:abc123",
                    ),
                    narrowPageById = mapOf(
                        "com.example.a/.Main" to 0,
                        "widget:clock" to 0,
                        "folder:work" to 1,
                        "widget:weblink:abc123" to 1,
                    ),
                    pageCount = 2,
                ),
                appTileSizes = mapOf("com.example.a/.Main" to AppTileSize.LARGE),
                wideAppTileSizes = mapOf("com.example.a/.Main" to AppTileSize.WIDE),
                appTileContentModes = mapOf("com.example.a/.Main" to AppTileContentMode.NOTIFICATIONS),
                widgetSizes = mapOf("widget:clock" to WidgetSizeChoice.ROW_2_COLUMN_4),
                wideWidgetSizes = mapOf("widget:clock" to WidgetSizeChoice.of(3, 3)),
                folders = listOf(
                    HomeFolder(
                        id = "folder:work",
                        name = "仕事",
                        memberIds = listOf("com.example.b/.Main"),
                        size = HomeFolderSize.LARGE,
                    ),
                ),
                webLinks = listOf(
                    BackupWebLink(
                        homeId = "widget:weblink:abc123",
                        url = "https://example.com/docs",
                        label = "Docs",
                        iconPngBase64 = iconBase64,
                    ),
                ),
            ),
            settings = BackupSettingsData(
                theme = LauncherTheme.GLASS,
                systemTheme = SystemThemeConfig(
                    enabled = false,
                    lightTheme = LauncherTheme.CLASSIC,
                    darkTheme = LauncherTheme.DARK_GLASS,
                ),
                themeRotation = ThemeRotationConfig(
                    enabled = true,
                    intervalMillis = ThemeRotationInterval.THREE_HOURS.millis,
                    themes = setOf(LauncherTheme.DEFAULT, LauncherTheme.GLASS, LauncherTheme.WINDOWS_8),
                ),
                glassReduceTransparency = true,
                glassAppearance = GlassAppearance(blurDp = 16f, refractionDp = 12f, tintStrength = 0.35f),
                showAppLabels = false,
                showNotificationBadges = false,
                separateWideHomeOrder = true,
                reduceMotion = true,
                appDisplaySizing = AppDisplaySizing(iconScale = 1.15f, labelScale = 0.9f),
                autoAddInstalledApps = true,
                homeLayoutLocked = true,
                enabledSearchSources = DeviceSearchSource.values().associateWith {
                    it == DeviceSearchSource.CONTACTS
                },
            ),
        )

        val json = serializeLauncherBackup(original)
        val parsed = parseLauncherBackup(json)
        assertTrue(parsed is LauncherBackupParseResult.Success)
        val restored = (parsed as LauncherBackupParseResult.Success).payload
        assertEquals(original, restored)
    }

    @Test
    fun parseRejectsInvalidAndUnsupportedPayloads() {
        assertTrue(parseLauncherBackup("") is LauncherBackupParseResult.Failure)
        assertTrue(parseLauncherBackup("{not json") is LauncherBackupParseResult.Failure)
        assertTrue(parseLauncherBackup("""{"schemaVersion":999,"home":{},"settings":{}}""") is LauncherBackupParseResult.Failure)
        assertTrue(parseLauncherBackup("""{"schemaVersion":1,"settings":{}}""") is LauncherBackupParseResult.Failure)
        assertTrue(parseLauncherBackup("""{"schemaVersion":1,"home":{}}""") is LauncherBackupParseResult.Failure)
    }

    @Test
    fun parseEnforcesSystemThemeAndRotationMutualExclusion() {
        val json = """
            {
              "schemaVersion": 1,
              "home": { "favoriteIds": [], "layout": { "pageCount": 1, "order": [], "narrowOrder": [], "narrowPageById": {} } },
              "settings": {
                "theme": "default",
                "systemTheme": { "enabled": true, "lightTheme": "classic", "darkTheme": "dark_glass" },
                "themeRotation": { "enabled": true, "intervalMillis": 3600000, "themes": ["default", "classic"] }
              }
            }
        """.trimIndent()
        val result = parseLauncherBackup(json) as LauncherBackupParseResult.Success
        assertEquals(0, result.payload.home.mainHomePage)
        assertFalse(result.payload.settings.homeLayoutLocked)
        assertTrue(result.payload.settings.systemTheme.enabled)
        assertFalse(result.payload.settings.themeRotation.enabled)
    }

    @Test
    fun createAndRestorePreservesDeviceLocalItemsAndRestoresAllState() {
        // Prepare source state on a device, including a web link icon and a device-local widget.
        val iconDir = webLinkIconDirectory(context).apply { mkdirs() }
        val sourceIconFile = File(iconDir, "icon_source.png").apply { writeBytes(samplePngBytes) }
        val sourceLink = WebLinkTile(
            homeId = "widget:weblink:link1",
            url = "https://example.org",
            label = "Example",
            iconFile = sourceIconFile.name,
        )
        assertTrue(saveWebLinks(context, listOf(sourceLink)))
        assertTrue(
            persistHomeLayoutTransaction(
                context = context,
                layout = HomeLayout(
                    order = listOf("widget:clock", "com.example.mail/.Main", "widget:weblink:link1", "widget:external:42"),
                    narrowOrder = listOf("com.example.mail/.Main", "widget:clock", "widget:weblink:link1", "widget:external:42"),
                    narrowPageById = mapOf(
                        "com.example.mail/.Main" to 0,
                        "widget:clock" to 0,
                        "widget:weblink:link1" to 1,
                        "widget:external:42" to 1,
                    ),
                    pageCount = 2,
                ),
                favoriteIds = listOf("com.example.mail/.Main"),
                appTileSizes = mapOf("com.example.mail/.Main" to AppTileSize.LARGE),
                wideAppTileSizes = mapOf("com.example.mail/.Main" to AppTileSize.TALL),
                appTileContentModes = mapOf("com.example.mail/.Main" to AppTileContentMode.APP_ONLY),
                widgetSizes = mapOf(
                    "widget:clock" to WidgetSizeChoice.ROW_2_COLUMN_4,
                    "widget:external:42" to WidgetSizeChoice.ROW_2_COLUMN_2,
                ),
                wideWidgetSizes = mapOf("widget:clock" to WidgetSizeChoice.ROW_1_COLUMN_4),
                folders = emptyList(),
            ),
        )
        setMainHomePage(context, 1)
        assertTrue(saveLauncherTheme(context, LauncherTheme.WINDOWS_8))
        assertTrue(saveSystemThemeConfig(context, SystemThemeConfig(enabled = false)))
        assertTrue(saveShowAppLabels(context, false))
        assertTrue(saveShowNotificationBadges(context, false))
        assertTrue(saveSeparateWideHomeOrder(context, true))
        assertTrue(editHomeLayoutLock(context, true).commit())
        assertTrue(editHomeLayoutLock(context, true).commit())
        assertTrue(saveReduceMotion(context, true))
        assertTrue(saveAppDisplaySizing(context, AppDisplaySizing(iconScale = 1.2f, labelScale = 0.85f)))
        assertTrue(saveAutoAddInstalledAppsSince(context, 123456L))
        val glassPrefs = GlassThemePreferences(context)
        assertTrue(glassPrefs.saveReduceTransparency(true))
        assertTrue(glassPrefs.saveAppearance(GlassAppearance(blurDp = 20f, refractionDp = 10f, tintStrength = 0.4f)))
        assertTrue(saveDrawerSearchSourceEnabled(context, DeviceSearchSource.CONTACTS, true))

        val exportedJson = serializeLauncherBackup(createLauncherBackup(context))
        val parsed = parseLauncherBackup(exportedJson) as LauncherBackupParseResult.Success
        // Device-local external widget must be excluded from the exported backup.
        assertFalse("widget:external:42" in parsed.payload.home.layout.allIds)
        assertFalse("widget:external:42" in parsed.payload.home.widgetSizes)

        // Reset storage to simulate a target device with its own external widget and system theme enabled.
        clearAllStorage()
        assertTrue(
            persistHomeLayoutTransaction(
                context = context,
                layout = HomeLayout(
                    order = listOf("widget:external:99", "widget:photo"),
                    narrowOrder = listOf("widget:external:99", "widget:photo"),
                    narrowPageById = mapOf("widget:external:99" to 0, "widget:photo" to 0),
                    pageCount = 1,
                ),
                widgetSizes = mapOf("widget:external:99" to WidgetSizeChoice.ROW_2_COLUMN_4),
            ),
        )
        assertTrue(
            saveSystemThemeConfig(
                context,
                SystemThemeConfig(
                    enabled = true,
                    lightTheme = LauncherTheme.CLASSIC,
                    darkTheme = LauncherTheme.DEFAULT,
                ),
            ),
        )

        assertTrue(restoreLauncherBackup(context, parsed.payload))
        assertEquals(1, readMainHomePage(context))
        assertTrue(readHomeLayoutLocked(context))

        // Restored home layout contains backed-up items AND preserves the target device's local items.
        val restoredLayout = parseHomeLayout(readHomeLayoutRaw(context))
        assertNotNull(restoredLayout)
        assertEquals(2, restoredLayout!!.pageCount)
        assertTrue("com.example.mail/.Main" in restoredLayout.allIds)
        assertTrue("widget:weblink:link1" in restoredLayout.allIds)
        assertTrue("widget:external:99" in restoredLayout.allIds)
        assertTrue("widget:photo" in restoredLayout.allIds)
        assertEquals(WidgetSizeChoice.ROW_2_COLUMN_4, readWidgetSizeOverrides(context)["widget:clock"])
        assertEquals(WidgetSizeChoice.ROW_2_COLUMN_4, readWidgetSizeOverrides(context)["widget:external:99"])
        assertEquals(AppTileSize.LARGE, readAppTileSizes(context)["com.example.mail/.Main"])
        assertEquals(AppTileSize.TALL, readWideAppTileSizes(context)?.get("com.example.mail/.Main"))
        assertEquals(AppTileContentMode.APP_ONLY, readAppTileContentModes(context)["com.example.mail/.Main"])

        // Restored web link and its PNG icon file exist on disk.
        val restoredLinks = readWebLinks(context)
        assertEquals(1, restoredLinks.size)
        val restoredIconFile = webLinkIconFile(context, restoredLinks.first())
        assertNotNull(restoredIconFile)
        assertArrayEquals(samplePngBytes, restoredIconFile!!.readBytes())

        // Restored manual theme is not overwritten by disabling the previous system-theme mode.
        assertFalse(readSystemThemeConfig(context).enabled)
        assertEquals(LauncherTheme.WINDOWS_8, readLauncherTheme(context))
        assertFalse(readShowAppLabels(context))
        assertFalse(readShowNotificationBadges(context))
        assertTrue(readSeparateWideHomeOrder(context))
        assertTrue(readReduceMotion(context))
        assertEquals(AppDisplaySizing(iconScale = 1.2f, labelScale = 0.85f), readAppDisplaySizing(context))
        assertTrue(readAutoAddInstalledAppsSince(context) > 0L)
        assertTrue(GlassThemePreferences(context).readReduceTransparency())
        assertEquals(
            GlassAppearance(blurDp = 20f, refractionDp = 10f, tintStrength = 0.4f),
            GlassThemePreferences(context).readAppearance(),
        )
        assertTrue(readDrawerSearchSourcePreferences(context).isEnabled(DeviceSearchSource.CONTACTS))
    }

    private fun clearAllStorage() {
        listOf(
            FavoritePreferencesName,
            GlassThemePreferencesName,
            DrawerSearchPreferencesName,
        ).forEach { name ->
            context.getSharedPreferences(name, Context.MODE_PRIVATE).edit().clear().commit()
        }
        webLinkIconDirectory(context).deleteRecursively()
    }
}
