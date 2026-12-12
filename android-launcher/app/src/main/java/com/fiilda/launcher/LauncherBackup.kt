package com.fiilda.launcher

import android.content.Context
import android.net.Uri
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.text.SimpleDateFormat
import java.util.Base64
import java.util.Date
import java.util.Locale
import java.util.UUID

internal const val LauncherBackupSchemaVersion = 1
private const val MaxBackupFileBytes = 10 * 1024 * 1024
private const val MaxWebLinkIconBytes = 2 * 1024 * 1024
private const val MaxBackupHomePageCount = 20
private val PngSignature = byteArrayOf(
    0x89.toByte(), 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A,
)

internal data class BackupWebLink(
    val homeId: String,
    val url: String,
    val label: String,
    val iconPngBase64: String? = null,
)

internal data class BackupHomeData(
    val favoriteIds: List<String>,
    val layout: HomeLayout,
    val appTileSizes: Map<String, AppTileSize>,
    val wideAppTileSizes: Map<String, AppTileSize>,
    val appTileContentModes: Map<String, AppTileContentMode>,
    val widgetSizes: Map<String, WidgetSizeChoice>,
    val wideWidgetSizes: Map<String, WidgetSizeChoice>,
    val folders: List<HomeFolder>,
    val webLinks: List<BackupWebLink>,
    val folderCovers: Map<String, String> = emptyMap(),
    val mainHomePage: Int = 0,
)

internal data class BackupSettingsData(
    val theme: LauncherTheme,
    val systemTheme: SystemThemeConfig,
    val themeRotation: ThemeRotationConfig,
    val glassReduceTransparency: Boolean,
    val glassAppearance: GlassAppearance,
    val showAppLabels: Boolean,
    val showNotificationBadges: Boolean,
    val separateWideHomeOrder: Boolean,
    val reduceMotion: Boolean,
    val appDisplaySizing: AppDisplaySizing,
    val autoAddInstalledApps: Boolean,
    val homeLayoutLocked: Boolean,
    val enabledSearchSources: Map<DeviceSearchSource, Boolean>,
    val appLabelOverrides: Map<String, Boolean> = emptyMap(),
)

internal data class LauncherBackupPayload(
    val schemaVersion: Int = LauncherBackupSchemaVersion,
    val appVersion: String = "",
    val exportedAtMillis: Long = 0L,
    val home: BackupHomeData,
    val settings: BackupSettingsData,
)

internal sealed interface LauncherBackupParseResult {
    data class Success(val payload: LauncherBackupPayload) : LauncherBackupParseResult
    data class Failure(val message: String) : LauncherBackupParseResult
}

/**
 * External widgets, pinned shortcuts, and photo frames depend on device-local host IDs or URI
 * grants that cannot be transferred across devices. They are omitted from backups and preserved
 * on the target device during restore.
 */
internal fun isDeviceLocalHomeId(id: String): Boolean =
    id.startsWith(ExternalWidgetIdPrefix) ||
        id.startsWith(PinnedShortcutHomeIdPrefix) ||
        isPhotoWidgetHomeId(id)

internal fun defaultBackupFileName(nowMillis: Long = System.currentTimeMillis()): String {
    val formatter = SimpleDateFormat("yyyyMMdd-HHmm", Locale.US)
    return "fiilda-backup-${formatter.format(Date(nowMillis))}.json"
}

internal fun serializeLauncherBackup(payload: LauncherBackupPayload): String {
    val root = JSONObject()
        .put("schemaVersion", payload.schemaVersion)
        .put("appVersion", payload.appVersion)
        .put("exportedAtMillis", payload.exportedAtMillis)

    val home = payload.home
    val layout = stripDeviceLocalItems(home.layout)
    val pageCount = layout.pageCount.coerceIn(1, MaxBackupHomePageCount)
    val layoutJson = JSONObject()
        .put("pageCount", pageCount)
        .put("mainHomePage", home.mainHomePage.coerceIn(0, pageCount - 1))
        .put("order", JSONArray(layout.order))
        .put("narrowOrder", JSONArray(layout.narrowOrder))
        .put(
            "narrowPageById",
            JSONObject().apply {
                layout.narrowPageById.toSortedMap().forEach { (id, page) -> put(id, page) }
            },
        )

    val foldersJson = JSONArray().apply {
        home.folders.forEach { folder ->
            put(
                JSONObject()
                    .put("id", folder.id)
                    .put("name", folder.name)
                    .put("size", folder.size.name)
                    .put("showLabel", folder.showLabel)
                    .put("coverWebp", folder.coverId?.let { home.folderCovers[folder.id].orEmpty() })
                    .put("memberIds", JSONArray(folder.memberIds)),
            )
        }
    }

    val webLinksJson = JSONArray().apply {
        home.webLinks.forEach { link ->
            put(
                JSONObject()
                    .put("homeId", link.homeId)
                    .put("url", link.url)
                    .put("label", link.label)
                    .apply {
                        if (!link.iconPngBase64.isNullOrBlank()) {
                            put("iconPngBase64", link.iconPngBase64)
                        }
                    },
            )
        }
    }

    val homeJson = JSONObject()
        .put("favoriteIds", JSONArray(home.favoriteIds.distinct()))
        .put("layout", layoutJson)
        .put("appTileSizes", mapToJsonObject(home.appTileSizes.filterValues { it != AppTileSize.SMALL }) { it.name })
        .put("wideAppTileSizes", mapToJsonObject(home.wideAppTileSizes.filterValues { it != AppTileSize.SMALL }) { it.name })
        .put(
            "appTileContentModes",
            mapToJsonObject(home.appTileContentModes.filterValues { it != AppTileContentMode.SHORTCUTS }) { it.name },
        )
        .put(
            "widgetSizes",
            mapToJsonObject(
                home.widgetSizes.filter { (id, choice) -> !isDeviceLocalHomeId(id) && !choice.isAuto },
            ) { widgetSizeChoiceToken(it) },
        )
        .put(
            "wideWidgetSizes",
            mapToJsonObject(
                home.wideWidgetSizes.filter { (id, choice) -> !isDeviceLocalHomeId(id) && !choice.isAuto },
            ) { widgetSizeChoiceToken(it) },
        )
        .put("folders", foldersJson)
        .put("webLinks", webLinksJson)

    val settings = payload.settings
    val settingsJson = JSONObject()
        .put("theme", settings.theme.token)
        .put(
            "systemTheme",
            JSONObject()
                .put("enabled", settings.systemTheme.enabled)
                .put("lightTheme", settings.systemTheme.lightTheme.token)
                .put("darkTheme", settings.systemTheme.darkTheme.token),
        )
        .put(
            "themeRotation",
            JSONObject()
                .put("enabled", settings.themeRotation.enabled)
                .put("intervalMillis", settings.themeRotation.intervalMillis)
                .put("themes", JSONArray(LauncherTheme.values().filter { it in settings.themeRotation.themes }.map { it.token })),
        )
        .put(
            "glass",
            JSONObject()
                .put("reduceTransparency", settings.glassReduceTransparency)
                .put("blurDp", settings.glassAppearance.blurDp.toDouble())
                .put("refractionDp", settings.glassAppearance.refractionDp.toDouble())
                .put("tintStrength", settings.glassAppearance.tintStrength.toDouble()),
        )
        .put("showAppLabels", settings.showAppLabels)
        .put("appLabelOverrides", JSONObject(settings.appLabelOverrides))
        .put("showNotificationBadges", settings.showNotificationBadges)
        .put("separateWideHomeOrder", settings.separateWideHomeOrder)
        .put("reduceMotion", settings.reduceMotion)
        .put(
            "appDisplaySizing",
            JSONObject()
                .put("iconScale", settings.appDisplaySizing.iconScale.toDouble())
                .put("labelScale", settings.appDisplaySizing.labelScale.toDouble()),
        )
        .put("autoAddInstalledApps", settings.autoAddInstalledApps)
        .put("homeLayoutLocked", settings.homeLayoutLocked)
        .put(
            "enabledSearchSources",
            JSONObject().apply {
                DeviceSearchSource.values().forEach { source ->
                    put(source.name, settings.enabledSearchSources[source] == true)
                }
            },
        )

    root.put("home", homeJson)
    root.put("settings", settingsJson)
    return root.toString(2)
}

internal fun parseLauncherBackup(rawJson: String): LauncherBackupParseResult {
    if (rawJson.isBlank()) {
        return LauncherBackupParseResult.Failure(
            tr("バックアップファイルが空です", "The backup file is empty"),
        )
    }
    val root = runCatching { JSONObject(rawJson) }.getOrNull()
        ?: return LauncherBackupParseResult.Failure(
            tr("バックアップファイルの形式が正しくありません", "Invalid backup file format"),
        )
    val schemaVersion = root.optInt("schemaVersion", -1)
    if (schemaVersion != LauncherBackupSchemaVersion) {
        return LauncherBackupParseResult.Failure(
            if (schemaVersion > LauncherBackupSchemaVersion) {
                tr("このバージョンのFiiLDAでは読み込めないバックアップです", "This backup requires a newer version of FiiLDA")
            } else {
                tr("FiiLDAのバックアップファイルではありません", "Not a valid FiiLDA backup file")
            },
        )
    }
    val homeJson = root.optJSONObject("home")
        ?: return LauncherBackupParseResult.Failure(
            tr("ホーム配置のデータが見つかりません", "Home layout data is missing"),
        )
    val settingsJson = root.optJSONObject("settings")
        ?: return LauncherBackupParseResult.Failure(
            tr("設定データが見つかりません", "Settings data is missing"),
        )

    val favoriteIds = jsonArrayToStringList(homeJson.optJSONArray("favoriteIds"))
        .filter { it.isNotBlank() && !isDeviceLocalHomeId(it) }
        .distinct()

    val layoutJson = homeJson.optJSONObject("layout")
    val pageCount = (layoutJson?.optInt("pageCount", DefaultHomePageCount) ?: DefaultHomePageCount)
        .coerceIn(1, MaxBackupHomePageCount)
    val order = jsonArrayToStringList(layoutJson?.optJSONArray("order"))
        .filter { it.isNotBlank() && !isDeviceLocalHomeId(it) }
        .distinct()
    val narrowOrder = jsonArrayToStringList(layoutJson?.optJSONArray("narrowOrder"))
        .filter { it.isNotBlank() && !isDeviceLocalHomeId(it) }
        .distinct()
        .ifEmpty { order }
    val narrowPageById = buildMap {
        val pageMap = layoutJson?.optJSONObject("narrowPageById")
        if (pageMap != null) {
            val keys = pageMap.keys()
            while (keys.hasNext()) {
                val id = keys.next()
                if (id.isNotBlank() && !isDeviceLocalHomeId(id)) {
                    put(id, pageMap.optInt(id, 0).coerceIn(0, pageCount - 1))
                }
            }
        }
    }
    val layout = canonicalizeHomeLayout(
        HomeLayout(
            order = order,
            narrowPageById = narrowPageById,
            narrowOrder = narrowOrder,
            pageCount = pageCount,
        ),
    )

    val appTileSizes = parseJsonStringMap(homeJson.optJSONObject("appTileSizes")) { token ->
        runCatching { AppTileSize.valueOf(token) }.getOrNull()?.takeIf { it != AppTileSize.SMALL }
    }
    val wideAppTileSizes = parseJsonStringMap(homeJson.optJSONObject("wideAppTileSizes")) { token ->
        runCatching { AppTileSize.valueOf(token) }.getOrNull()?.takeIf { it != AppTileSize.SMALL }
    }
    val appTileContentModes = parseJsonStringMap(homeJson.optJSONObject("appTileContentModes")) { token ->
        runCatching { AppTileContentMode.valueOf(token) }.getOrNull()?.takeIf { it != AppTileContentMode.SHORTCUTS }
    }
    val widgetSizes = parseJsonStringMap(homeJson.optJSONObject("widgetSizes")) { token ->
        widgetSizeChoiceForToken(token)?.takeIf { !it.isAuto }
    }.filterKeys { isWidgetHomeId(it) && !isDeviceLocalHomeId(it) }
    val wideWidgetSizes = parseJsonStringMap(homeJson.optJSONObject("wideWidgetSizes")) { token ->
        widgetSizeChoiceForToken(token)?.takeIf { !it.isAuto }
    }.filterKeys { isWidgetHomeId(it) && !isDeviceLocalHomeId(it) }

    val folderCovers = mutableMapOf<String, String>()
    val folders = buildList {
        val seenFolderIds = mutableSetOf<String>()
        val array = homeJson.optJSONArray("folders")
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val id = item.optString("id", "").trim()
                if (!id.startsWith(HomeFolderIdPrefix) || !seenFolderIds.add(id)) continue
                val name = item.optString("name", "").ifBlank { tr("フォルダ", "Folder") }
                val size = runCatching {
                    HomeFolderSize.valueOf(item.optString("size", HomeFolderSize.SMALL.name))
                }.getOrDefault(HomeFolderSize.SMALL)
                val members = jsonArrayToStringList(item.optJSONArray("memberIds"))
                    .filter { it.isNotBlank() && !isDeviceLocalHomeId(it) }
                    .distinct()
                val covered = item.has("coverWebp")
                if (covered) folderCovers[id] = item.optString("coverWebp", "")
                add(
                    HomeFolder(
                        id = id,
                        name = name,
                        memberIds = members,
                        size = size,
                        showLabel = item.optBoolean("showLabel", false),
                        coverId = if (covered) MissingFolderCover else null,
                    ),
                )
            }
        }
    }

    val webLinks = buildList {
        val seenWebLinkIds = mutableSetOf<String>()
        val array = homeJson.optJSONArray("webLinks")
        if (array != null) {
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val homeId = item.optString("homeId", "").trim()
                val url = normalizeWebLinkUrl(item.optString("url", "")) ?: continue
                if (!isWebLinkHomeId(homeId) || !seenWebLinkIds.add(homeId)) continue
                val label = item.optString("label", "")
                val iconBase64 = item.optString("iconPngBase64", "")
                    .takeIf { it.isNotBlank() && decodeValidPngBase64(it) != null }
                add(BackupWebLink(homeId = homeId, url = url, label = label, iconPngBase64 = iconBase64))
            }
        }
    }

    val theme = parseLauncherThemeToken(settingsJson.optString("theme", LauncherTheme.DEFAULT.token))
    val systemThemeJson = settingsJson.optJSONObject("systemTheme")
    val systemTheme = SystemThemeConfig(
        enabled = systemThemeJson?.optBoolean("enabled", false) ?: false,
        lightTheme = parseLauncherThemeToken(
            systemThemeJson?.optString("lightTheme", LauncherTheme.CLASSIC.token),
        ),
        darkTheme = parseLauncherThemeToken(
            systemThemeJson?.optString("darkTheme", LauncherTheme.DEFAULT.token),
        ),
    )

    val rotationJson = settingsJson.optJSONObject("themeRotation")
    val allThemes = LauncherTheme.values().toSet()
    val rotationThemes = jsonArrayToStringList(rotationJson?.optJSONArray("themes"))
        .mapNotNull { token -> allThemes.firstOrNull { it.token == token } }
        .toSet()
        .takeIf { it.size >= 2 }
        ?: allThemes
    val rotationInterval = (rotationJson?.optLong("intervalMillis", ThemeRotationInterval.ONE_HOUR.millis)
        ?: ThemeRotationInterval.ONE_HOUR.millis)
        .takeIf { millis -> ThemeRotationInterval.values().any { it.millis == millis } }
        ?: ThemeRotationInterval.ONE_HOUR.millis
    val themeRotation = ThemeRotationConfig(
        // System-following mode and timed rotation are mutually exclusive.
        enabled = !systemTheme.enabled && (rotationJson?.optBoolean("enabled", false) ?: false),
        intervalMillis = rotationInterval,
        themes = rotationThemes,
    )

    val glassJson = settingsJson.optJSONObject("glass")
    val defaultGlass = GlassAppearance()
    val glassReduceTransparency = glassJson?.optBoolean("reduceTransparency", false) ?: false
    val glassAppearance = GlassAppearance(
        blurDp = (glassJson?.optDouble("blurDp", defaultGlass.blurDp.toDouble()) ?: defaultGlass.blurDp.toDouble()).toFloat(),
        refractionDp = (glassJson?.optDouble("refractionDp", defaultGlass.refractionDp.toDouble()) ?: defaultGlass.refractionDp.toDouble()).toFloat(),
        tintStrength = (glassJson?.optDouble("tintStrength", defaultGlass.tintStrength.toDouble()) ?: defaultGlass.tintStrength.toDouble()).toFloat(),
    ).normalized()

    val sizingJson = settingsJson.optJSONObject("appDisplaySizing")
    val defaultSizing = AppDisplaySizing()
    val appDisplaySizing = AppDisplaySizing(
        iconScale = (sizingJson?.optDouble("iconScale", defaultSizing.iconScale.toDouble()) ?: defaultSizing.iconScale.toDouble()).toFloat(),
        labelScale = (sizingJson?.optDouble("labelScale", defaultSizing.labelScale.toDouble()) ?: defaultSizing.labelScale.toDouble()).toFloat(),
    ).normalized()

    val searchSourcesJson = settingsJson.optJSONObject("enabledSearchSources")
    val enabledSearchSources = DeviceSearchSource.values().associateWith { source ->
        searchSourcesJson?.optBoolean(source.name, false) ?: false
    }

    return LauncherBackupParseResult.Success(
        LauncherBackupPayload(
            schemaVersion = schemaVersion,
            appVersion = root.optString("appVersion", ""),
            exportedAtMillis = root.optLong("exportedAtMillis", 0L).coerceAtLeast(0L),
            home = BackupHomeData(
                favoriteIds = favoriteIds,
                layout = layout,
                mainHomePage = (layoutJson?.optInt("mainHomePage", 0) ?: 0).coerceIn(0, pageCount - 1),
                appTileSizes = appTileSizes,
                wideAppTileSizes = wideAppTileSizes,
                appTileContentModes = appTileContentModes,
                widgetSizes = widgetSizes,
                wideWidgetSizes = wideWidgetSizes,
                folders = folders,
                webLinks = webLinks,
                folderCovers = folderCovers,
            ),
            settings = BackupSettingsData(
                theme = theme,
                systemTheme = systemTheme,
                themeRotation = themeRotation,
                glassReduceTransparency = glassReduceTransparency,
                glassAppearance = glassAppearance,
                showAppLabels = settingsJson.optBoolean("showAppLabels", true),
                appLabelOverrides = parseAppLabelOverrides(settingsJson.optJSONObject("appLabelOverrides")),
                showNotificationBadges = settingsJson.optBoolean("showNotificationBadges", true),
                separateWideHomeOrder = settingsJson.optBoolean("separateWideHomeOrder", false),
                reduceMotion = settingsJson.optBoolean("reduceMotion", false),
                appDisplaySizing = appDisplaySizing,
                autoAddInstalledApps = settingsJson.optBoolean("autoAddInstalledApps", false),
                homeLayoutLocked = settingsJson.optBoolean("homeLayoutLocked", false),
                enabledSearchSources = enabledSearchSources,
            ),
        ),
    )
}

internal fun createLauncherBackup(context: Context): LauncherBackupPayload {
    val appVersion = runCatching {
        context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty()
    }.getOrDefault("")

    val storedFavorites = readFavoriteIds(context).orEmpty()
    val storedFolders = readHomeFolders(context)
    val storedLayout = parseHomeLayout(readHomeLayoutRaw(context))
        ?: parseHomePages(readHomePagesRaw(context))?.let(::homeLayoutFromPages)
        ?: readHomeOrder(context)?.let { HomeLayout(order = it, narrowOrder = it) }
        ?: HomeLayout.empty()
    val appTileSizes = readAppTileSizes(context)
    val wideAppTileSizes = readWideAppTileSizes(context) ?: appTileSizes
    val appTileContentModes = readAppTileContentModes(context)
    val widgetSizes = readWidgetSizeOverrides(context)
    val wideWidgetSizes = readWideWidgetSizeOverrides(context) ?: widgetSizes

    val webLinks = readWebLinks(context).map { link ->
        val iconBase64 = webLinkIconFile(context, link)?.let { file ->
            runCatching {
                val bytes = file.readBytes()
                if (bytes.size <= MaxWebLinkIconBytes && isPngBytes(bytes)) {
                    Base64.getEncoder().encodeToString(bytes)
                } else {
                    null
                }
            }.getOrNull()
        }
        BackupWebLink(
            homeId = link.homeId,
            url = link.url,
            label = link.label,
            iconPngBase64 = iconBase64,
        )
    }

    val glassPreferences = GlassThemePreferences(context)
    val searchSources = readDrawerSearchSourcePreferences(context).enabled

    return LauncherBackupPayload(
        schemaVersion = LauncherBackupSchemaVersion,
        appVersion = appVersion,
        exportedAtMillis = System.currentTimeMillis(),
        home = BackupHomeData(
            favoriteIds = storedFavorites,
            layout = stripDeviceLocalItems(storedLayout),
            mainHomePage = readMainHomePage(context),
            appTileSizes = appTileSizes,
            wideAppTileSizes = wideAppTileSizes,
            appTileContentModes = appTileContentModes,
            widgetSizes = widgetSizes.filterKeys { !isDeviceLocalHomeId(it) },
            wideWidgetSizes = wideWidgetSizes.filterKeys { !isDeviceLocalHomeId(it) },
            folders = storedFolders,
            webLinks = webLinks,
            folderCovers = storedFolders.mapNotNull { folder ->
                val file = folder.coverId?.let { folderCoverFile(context, it) } ?: return@mapNotNull null
                runCatching { folder.id to Base64.getEncoder().encodeToString(file.readBytes()) }.getOrNull()
            }.toMap(),
        ),
        settings = BackupSettingsData(
            theme = readLauncherTheme(context),
            systemTheme = readSystemThemeConfig(context),
            themeRotation = readThemeRotationConfig(context),
            glassReduceTransparency = glassPreferences.readReduceTransparency(),
            glassAppearance = glassPreferences.readAppearance(),
            showAppLabels = readShowAppLabels(context),
            appLabelOverrides = readAppLabelOverrides(context),
            showNotificationBadges = readShowNotificationBadges(context),
            separateWideHomeOrder = readSeparateWideHomeOrder(context),
            reduceMotion = readReduceMotion(context),
            appDisplaySizing = readAppDisplaySizing(context),
            autoAddInstalledApps = readAutoAddInstalledAppsSince(context) > 0L,
            homeLayoutLocked = readHomeLayoutLocked(context),
            enabledSearchSources = searchSources,
        ),
    )
}

internal fun exportLauncherBackupToUri(context: Context, uri: Uri): Boolean = runCatching {
    val bytes = serializeLauncherBackup(createLauncherBackup(context)).toByteArray(Charsets.UTF_8)
    if (bytes.size > MaxBackupFileBytes) return@runCatching false
    context.contentResolver.openOutputStream(uri)?.use { stream ->
        stream.write(bytes)
        stream.flush()
        true
    } ?: false
}.getOrDefault(false)

internal fun readLauncherBackupFromUri(context: Context, uri: Uri): LauncherBackupParseResult {
    val rawBytes = runCatching {
        context.contentResolver.openInputStream(uri)?.use { input ->
            val buffer = ByteArray(8 * 1024)
            val output = ByteArrayOutputStream()
            var total = 0
            while (true) {
                val read = input.read(buffer)
                if (read < 0) break
                total += read
                if (total > MaxBackupFileBytes) {
                    return LauncherBackupParseResult.Failure(
                        tr("ファイルサイズが大きすぎます", "The backup file is too large"),
                    )
                }
                output.write(buffer, 0, read)
            }
            output.toByteArray()
        }
    }.getOrNull() ?: return LauncherBackupParseResult.Failure(
        tr("ファイルを読み込めませんでした", "Couldn't read the file"),
    )
    return parseLauncherBackup(rawBytes.toString(Charsets.UTF_8))
}

internal fun restoreLauncherBackup(context: Context, payload: LauncherBackupPayload): Boolean =
    synchronized(LauncherUriPersistenceLock) {
        restoreLauncherBackupLocked(context, payload)
    }

private fun restoreLauncherBackupLocked(context: Context, payload: LauncherBackupPayload): Boolean = runCatching {
    val home = payload.home
    val settings = payload.settings

    // Preserve device-local items (external widgets, pinned shortcuts, photo frames) already on this device.
    val existingLayout = parseHomeLayout(readHomeLayoutRaw(context))
        ?: parseHomePages(readHomePagesRaw(context))?.let(::homeLayoutFromPages)
        ?: readHomeOrder(context)?.let { HomeLayout(order = it, narrowOrder = it) }
        ?: HomeLayout.empty()
    val existingLocalIds = (
        existingLayout.allIds.filter(::isDeviceLocalHomeId) +
            readWidgetDescriptors(context).map { it.homeId } +
            readPinnedShortcutRecords(context).map { it.homeId } +
            readPhotoUris(context).keys
        ).distinct()
    val mergedLayout = mergeRestoredLayoutWithLocalItems(
        restored = home.layout,
        existingLayout = existingLayout,
        localIds = existingLocalIds,
    )
    val existingWidgetSizes = readWidgetSizeOverrides(context).filterKeys(::isDeviceLocalHomeId)
    val existingWideWidgetSizes = (readWideWidgetSizeOverrides(context) ?: readWidgetSizeOverrides(context))
        .filterKeys(::isDeviceLocalHomeId)
    val mergedWidgetSizes = home.widgetSizes + existingWidgetSizes
    val mergedWideWidgetSizes = home.wideWidgetSizes + existingWideWidgetSizes

    // Restore web link icon files before committing preferences so links resolve immediately.
    val restoredWebLinks = home.webLinks.map { link ->
        val iconFile = link.iconPngBase64?.let { writeRestoredWebLinkIcon(context, it) }
        WebLinkTile(
            homeId = link.homeId,
            url = link.url,
            label = link.label,
            iconFile = iconFile,
        )
    }

    val restoredFolders = home.folders.map { folder ->
        if (folder.showsPreview) return@map folder
        val cover = home.folderCovers[folder.id]?.let { encoded ->
            runCatching { restoreFolderCover(context, Base64.getDecoder().decode(encoded)) }.getOrNull()
        }
        folder.copy(coverId = cover ?: MissingFolderCover)
    }
    val homeCommitted = persistHomeLayoutTransaction(
        context = context,
        layout = mergedLayout,
        mainHomePage = home.mainHomePage,
        favoriteIds = home.favoriteIds,
        appTileSizes = home.appTileSizes,
        wideAppTileSizes = home.wideAppTileSizes,
        appTileContentModes = home.appTileContentModes,
        widgetSizes = mergedWidgetSizes,
        wideWidgetSizes = mergedWideWidgetSizes,
        folders = restoredFolders,
    )
    if (!homeCommitted) return@runCatching false

    if (!saveWebLinks(context, restoredWebLinks)) return@runCatching false
    deleteUnusedWebLinkIcons(context, restoredWebLinks)

    // Restore theme & display preferences. Save system/rotation modes before the manual theme
    // so disabling system-following mode cannot overwrite the restored manual theme token.
    val systemThemeOk = saveSystemThemeConfig(context, settings.systemTheme)
    val rotationOk = saveThemeRotationConfig(
        context,
        settings.themeRotation.copy(enabled = !settings.systemTheme.enabled && settings.themeRotation.enabled),
    )
    val themeOk = saveLauncherTheme(context, settings.theme)
    val labelsOk = editAppLabelOverrides(context, settings.appLabelOverrides)
        .putBoolean(ShowAppLabelsPreferenceKey, settings.showAppLabels)
        .commit()
    val badgesOk = saveShowNotificationBadges(context, settings.showNotificationBadges)
    val wideOrderOk = saveSeparateWideHomeOrder(context, settings.separateWideHomeOrder)
    val lockOk = editHomeLayoutLock(context, settings.homeLayoutLocked).commit()
    val reduceMotionOk = saveReduceMotion(context, settings.reduceMotion)
    val sizingOk = saveAppDisplaySizing(context, settings.appDisplaySizing)
    val autoAddSince = if (settings.autoAddInstalledApps) System.currentTimeMillis().coerceAtLeast(1L) else 0L
    val autoAddOk = saveAutoAddInstalledAppsSince(context, autoAddSince)

    val glassPreferences = GlassThemePreferences(context)
    val glassTransparencyOk = glassPreferences.saveReduceTransparency(settings.glassReduceTransparency)
    val glassAppearanceOk = glassPreferences.saveAppearance(settings.glassAppearance)

    val searchSourcesOk = DeviceSearchSource.values().all { source ->
        saveDrawerSearchSourceEnabled(context, source, settings.enabledSearchSources[source] == true)
    }

    ThemeRotationScheduler.update(
        context.applicationContext,
        readThemeRotationConfig(context),
    )

    themeOk && systemThemeOk && rotationOk && labelsOk && badgesOk && wideOrderOk && lockOk &&
        reduceMotionOk && sizingOk && autoAddOk && glassTransparencyOk && glassAppearanceOk && searchSourcesOk
}.getOrDefault(false)

private fun stripDeviceLocalItems(layout: HomeLayout): HomeLayout = canonicalizeHomeLayout(
    HomeLayout(
        order = layout.order.filterNot(::isDeviceLocalHomeId),
        narrowOrder = layout.narrowOrder.filterNot(::isDeviceLocalHomeId),
        narrowPageById = layout.narrowPageById.filterKeys { !isDeviceLocalHomeId(it) },
        pageCount = layout.pageCount.coerceIn(1, MaxBackupHomePageCount),
    ),
)

private fun mergeRestoredLayoutWithLocalItems(
    restored: HomeLayout,
    existingLayout: HomeLayout,
    localIds: List<String>,
): HomeLayout {
    val cleanRestored = stripDeviceLocalItems(restored)
    if (localIds.isEmpty()) return cleanRestored
    val pageCount = cleanRestored.pageCount.coerceIn(1, MaxBackupHomePageCount)
    val localOrder = existingLayout.order.filter { it in localIds } +
        localIds.filterNot { it in existingLayout.order }
    val localNarrowOrder = existingLayout.narrowOrder.filter { it in localIds } +
        localIds.filterNot { it in existingLayout.narrowOrder }
    val localPages = localIds.associateWith { id ->
        existingLayout.pageOf(id).coerceIn(0, pageCount - 1)
    }
    return canonicalizeHomeLayout(
        HomeLayout(
            order = cleanRestored.order + localOrder,
            narrowOrder = cleanRestored.narrowOrder + localNarrowOrder,
            narrowPageById = cleanRestored.narrowPageById + localPages,
            pageCount = pageCount,
        ),
    )
}

private fun writeRestoredWebLinkIcon(context: Context, base64: String): String? = runCatching {
    val bytes = decodeValidPngBase64(base64) ?: return@runCatching null
    val directory = webLinkIconDirectory(context).apply { mkdirs() }
    val name = "icon_${UUID.randomUUID().toString().replace("-", "")}.png"
    File(directory, name).writeBytes(bytes)
    name
}.getOrNull()

private fun decodeValidPngBase64(base64: String): ByteArray? = runCatching {
    val bytes = Base64.getDecoder().decode(base64)
    bytes.takeIf { it.size in PngSignature.size..MaxWebLinkIconBytes && isPngBytes(it) }
}.getOrNull()

private fun isPngBytes(bytes: ByteArray): Boolean {
    if (bytes.size < PngSignature.size) return false
    for (i in PngSignature.indices) {
        if (bytes[i] != PngSignature[i]) return false
    }
    return true
}

private fun <V> mapToJsonObject(map: Map<String, V>, encodeValue: (V) -> String): JSONObject =
    JSONObject().apply {
        map.toSortedMap().forEach { (key, value) ->
            if (key.isNotBlank()) put(key, encodeValue(value))
        }
    }

private fun <V> parseJsonStringMap(
    json: JSONObject?,
    decodeValue: (String) -> V?,
): Map<String, V> {
    if (json == null) return emptyMap()
    val result = linkedMapOf<String, V>()
    val keys = json.keys()
    while (keys.hasNext()) {
        val key = keys.next()
        if (key.isBlank()) continue
        val raw = json.optString(key, "")
        val decoded = decodeValue(raw) ?: continue
        result[key] = decoded
    }
    return result
}

private fun jsonArrayToStringList(array: JSONArray?): List<String> {
    if (array == null) return emptyList()
    return List(array.length()) { index -> array.optString(index, "") }
}
