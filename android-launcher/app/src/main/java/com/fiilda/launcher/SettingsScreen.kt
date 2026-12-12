package com.fiilda.launcher

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.Context
import android.content.SharedPreferences
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.consumeWindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.saveable.rememberSaveableStateHolder
import androidx.compose.runtime.setValue
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

private enum class SettingsPage(val icon: Int) {
    SEARCH(R.drawable.ms_search),
    DISPLAY(R.drawable.ms_display_settings),
    SIZING(R.drawable.ms_display_settings),
    THEME(R.drawable.ms_palette),
    ROTATION(R.drawable.ms_autorenew),
    NOTIFICATIONS(R.drawable.ms_notifications),
    GLASS(R.drawable.ms_blur_on),
    BACKUP(R.drawable.ms_description),
    DEVICE(R.drawable.ms_smartphone),
    ABOUT(R.drawable.ms_info);

    val title: String get() = when (this) {
        SEARCH -> tr("検索", "Search")
        DISPLAY -> tr("表示", "Display")
        SIZING -> tr("アイコンと文字のサイズ", "Icon and label size")
        THEME -> tr("テーマ", "Theme")
        ROTATION -> tr("テーマローテーション", "Theme rotation")
        NOTIFICATIONS -> tr("通知", "Notifications")
        GLASS -> tr("ガラス", "Glass")
        BACKUP -> tr("バックアップと復元", "Backup & restore")
        DEVICE -> tr("端末の設定", "Device settings")
        ABOUT -> tr("ランチャー情報", "About")
    }

    val summary: String get() = when (this) {
        SEARCH -> tr("検索対象・ファイルとフォルダ", "Search sources, files and folders")
        DISPLAY -> tr("アプリ名・横スクロールの配置・アニメーション", "App names, sideways layout and animation")
        SIZING -> tr("プレビューを見ながらサイズを調整", "Adjust sizes with a preview")
        THEME -> tr("テーマの選択・システムの明暗との連動", "Theme selection and system light/dark mode")
        ROTATION -> tr("切替間隔・自動で切り替えるテーマ", "Timing and themes to cycle through")
        NOTIFICATIONS -> tr("通知件数バッジ・通知へのアクセス", "Notification badges and access")
        GLASS -> tr("壁紙・透明度", "Wallpaper and transparency")
        BACKUP -> tr("ホーム配置と設定の保存・復元", "Save and restore Home layout and settings")
        DEVICE -> tr("ホームアプリの選択", "Choose your Home app")
        ABOUT -> tr("バージョン・使い方", "Version and introduction")
    }
}

/** Each category can contain multiple related groups without sharing a scroll position. */
private data class SettingsSection(
    val page: SettingsPage,
    val title: String,
    val rows: List<SettingsRow> = emptyList(),
    val content: (@Composable () -> Unit)? = null,
)

/** A null [onClick] marks an informational row and keeps it from looking actionable. */
private data class SettingsRow(
    val title: String,
    val summary: String? = null,
    val value: String? = null,
    val selected: Boolean = false,
    val isThemeOption: Boolean = false,
    val isToggle: Boolean = false,
    val onValueChange: ((Boolean) -> Unit)? = null,
    val onClick: (() -> Unit)? = null,
)

private const val PrivacyPolicyUrl = "https://shiotanneco.github.io/fiilda-launcher-app/privacy"

@Composable
internal fun SettingsScreen(
    previewApps: List<LaunchableApp>,
    posture: Posture,
    searchController: DrawerSearchController,
    autoAddInstalledApps: Boolean,
    onAutoAddInstalledAppsChange: (Boolean) -> Unit,
    onBackupRestored: () -> Unit = {},
    onBack: () -> Unit,
) {
    SettingsMaterialTheme {
        SettingsScreenContent(
            previewApps = previewApps,
            posture = posture,
            searchController = searchController,
            autoAddInstalledApps = autoAddInstalledApps,
            onAutoAddInstalledAppsChange = onAutoAddInstalledAppsChange,
            onBackupRestored = onBackupRestored,
            onBack = onBack,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SettingsScreenContent(
    previewApps: List<LaunchableApp>,
    posture: Posture,
    searchController: DrawerSearchController,
    autoAddInstalledApps: Boolean,
    onAutoAddInstalledAppsChange: (Boolean) -> Unit,
    onBackupRestored: () -> Unit,
    onBack: () -> Unit,
) {
    var page by rememberSaveable { mutableStateOf<SettingsPage?>(null) }
    val pageStates = rememberSaveableStateHolder()
    val goBack: () -> Unit = { if (page == null) onBack() else page = null }
    BackHandler(enabled = page != null) { goBack() }
    val context = LocalContext.current
    val currentTheme = LocalLauncherTheme.current
    val changeTheme = LocalLauncherThemeChanger.current
    val systemThemeConfig = LocalSystemThemeConfig.current
    val changeSystemThemeConfig = LocalSystemThemeConfigChanger.current
    var editingLightTheme by remember { mutableStateOf<Boolean?>(null) }
    val showAppLabels = LocalShowAppLabels.current
    val changeAppLabels = LocalShowAppLabelsChanger.current
    val showNotificationBadges = LocalShowNotificationBadges.current
    val changeNotificationBadges = LocalShowNotificationBadgesChanger.current
    val separateWideHomeOrder = LocalSeparateWideHomeOrder.current
    val homeLayoutLocked = LocalHomeLayoutLocked.current
    val changeSeparateWideHomeOrder = LocalSeparateWideHomeOrderChanger.current
    val reduceMotion = LocalReduceMotion.current
    val changeReduceMotion = LocalReduceMotionChanger.current
    var themeRotation by remember { mutableStateOf(readThemeRotationConfig(context)) }
    DisposableEffect(context) {
        val preferences = context.getSharedPreferences(LauncherThemePreferencesName, Context.MODE_PRIVATE)
        val listener = SharedPreferences.OnSharedPreferenceChangeListener { _, key ->
            if (key == ThemeRotationEnabledKey) themeRotation = readThemeRotationConfig(context)
        }
        preferences.registerOnSharedPreferenceChangeListener(listener)
        onDispose { preferences.unregisterOnSharedPreferenceChangeListener(listener) }
    }
    var showThemeRotationIntervalDialog by remember { mutableStateOf(false) }
    val notificationAccessGranted = notificationListenerAccessGranted(context)
    val versionName = runCatching {
        context.packageManager
            .getPackageInfo(context.packageName, 0)
            .versionName
    }.getOrNull()?.takeIf { it.isNotBlank() } ?: tr("不明", "Unknown")
    fun openSystemSettings(intent: Intent, destinationLabel: String) {
        val unavailableMessage = tr("${destinationLabel}を開けませんでした", "Couldn't open ${destinationLabel}")
        try {
            context.startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, unavailableMessage, Toast.LENGTH_SHORT).show()
        } catch (_: SecurityException) {
            Toast.makeText(context, unavailableMessage, Toast.LENGTH_SHORT).show()
        }
    }
    fun selectTheme(theme: LauncherTheme) {
        if (theme == currentTheme) return
        if (!changeTheme(theme)) {
            Toast.makeText(context, tr("テーマを保存できませんでした", "Couldn't save the theme"), Toast.LENGTH_SHORT).show()
        }
    }
    fun setAppLabelsVisible(visible: Boolean) {
        if (visible == showAppLabels) return
        if (!changeAppLabels(visible)) {
            Toast.makeText(context, tr("アプリ名の表示設定を保存できませんでした", "Couldn't save the app name setting"), Toast.LENGTH_SHORT).show()
        }
    }
    fun setNotificationBadgesVisible(visible: Boolean) {
        if (visible == showNotificationBadges) return
        if (!changeNotificationBadges(visible)) {
            Toast.makeText(context, tr("通知件数バッジの表示設定を保存できませんでした", "Couldn't save the badge setting"), Toast.LENGTH_SHORT).show()
        }
    }
    fun setReduceMotion(reduce: Boolean) {
        if (reduce == reduceMotion) return
        if (!changeReduceMotion(reduce)) {
            Toast.makeText(context, tr("アニメーション効果の設定を保存できませんでした", "Couldn't save the animation setting"), Toast.LENGTH_SHORT).show()
        }
    }
    fun setSeparateWideHomeOrder(separate: Boolean) {
        if (separate == separateWideHomeOrder) return
        if (!changeSeparateWideHomeOrder(separate)) {
            Toast.makeText(context, tr("横スクロール時の配置設定を保存できませんでした", "Couldn't save the sideways layout setting"), Toast.LENGTH_SHORT).show()
        }
    }
    fun saveSystemTheme(updated: SystemThemeConfig) {
        if (!changeSystemThemeConfig(updated)) {
            Toast.makeText(context, tr("システム連動設定を保存できませんでした", "Couldn't save the system theme setting"), Toast.LENGTH_SHORT).show()
        }
    }
    fun saveThemeRotation(updated: ThemeRotationConfig) {
        val previousRotation = themeRotation
        val previousSystemTheme = systemThemeConfig
        if (!saveThemeRotationConfig(context, updated)) {
            Toast.makeText(context, tr("テーマローテーション設定を保存できませんでした", "Couldn't save the theme rotation setting"), Toast.LENGTH_SHORT).show()
            return
        }
        if (!ThemeRotationScheduler.update(context, updated)) {
            saveThemeRotationConfig(context, previousRotation)
            changeSystemThemeConfig(previousSystemTheme)
            ThemeRotationScheduler.update(context, previousRotation)
            Toast.makeText(context, tr("テーマ切替を予約できませんでした", "Couldn't schedule the theme change"), Toast.LENGTH_SHORT).show()
            return
        }
        themeRotation = updated
    }
    val showOnboarding = LocalShowOnboarding.current
    val glassWallpaperController = LocalGlassWallpaperController.current
    val backupScope = rememberCoroutineScope()
    var backupBusy by remember { mutableStateOf(false) }
    var pendingRestoreBackup by remember { mutableStateOf<LauncherBackupPayload?>(null) }
    val exportBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json"),
    ) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        backupScope.launch {
            val exported = withContext(Dispatchers.IO) {
                exportLauncherBackupToUri(context, uri)
            }
            backupBusy = false
            Toast.makeText(
                context,
                if (exported) {
                    tr("バックアップを保存しました", "Backup saved")
                } else {
                    tr("バックアップを保存できませんでした", "Couldn't save the backup")
                },
                Toast.LENGTH_SHORT,
            ).show()
        }
    }
    val importBackupLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri == null || backupBusy) return@rememberLauncherForActivityResult
        backupBusy = true
        backupScope.launch {
            val result = withContext(Dispatchers.IO) {
                readLauncherBackupFromUri(context, uri)
            }
            backupBusy = false
            when (result) {
                is LauncherBackupParseResult.Success -> pendingRestoreBackup = result.payload
                is LauncherBackupParseResult.Failure -> {
                    Toast.makeText(context, result.message, Toast.LENGTH_LONG).show()
                }
            }
        }
    }
    val sections = listOf(
        SettingsSection(
            page = SettingsPage.ABOUT,
            title = tr("ランチャー情報", "About"),
            rows = listOf(
                SettingsRow(
                    title = tr("バージョン", "Version"),
                    value = versionName,
                ),
                SettingsRow(
                    title = tr("使い方を見る", "How to use"),
                    summary = tr("はじめに表示される案内をもう一度表示します", "Shows the introduction again"),
                    onClick = showOnboarding,
                ),
                SettingsRow(
                    title = tr("プライバシーポリシー", "Privacy policy"),
                    onClick = {
                        openSystemSettings(
                            Intent(Intent.ACTION_VIEW, Uri.parse(PrivacyPolicyUrl)),
                            tr("プライバシーポリシー", "the privacy policy"),
                        )
                    },
                ),
            ),
        ),
        SettingsSection(
            page = SettingsPage.SEARCH,
            title = tr("検索", "Search"),
            content = {
                SettingsSearchTargetManagement(
                    state = searchController.state,
                    controller = searchController,
                )
            },
        ),
        SettingsSection(
            page = SettingsPage.DISPLAY,
            title = tr("表示", "Display"),
            rows = listOf(
                SettingsRow(
                    title = tr("ホームの配置をロック", "Lock Home layout"),
                    summary = tr("アプリやウィジェットの追加、移動、サイズ変更、削除を止めます", "Prevents adding, moving, resizing or removing Home items"),
                    selected = homeLayoutLocked,
                    isToggle = true,
                    onValueChange = { editHomeLayoutLock(context, it).apply() },
                ),
                SettingsRow(
                    title = tr("新しいアプリをホームに追加", "Add new apps to Home"),
                    summary = tr("オンの間にインストールしたアプリをホーム1の末尾に自動追加します", "Automatically adds apps installed while this is on to the end of Home 1"),
                    value = if (autoAddInstalledApps) tr("オン", "On") else tr("オフ", "Off"),
                    selected = autoAddInstalledApps,
                    isToggle = true,
                    onValueChange = onAutoAddInstalledAppsChange,
                ),
                SettingsRow(
                    title = tr("アプリ名を表示", "Show app names"),
                    summary = tr(
                        "アプリ名の標準設定です。ホーム、アプリ一覧、フォルダ内でアプリを長押しすると個別に変更できます",
                        "Sets the default for app names. Long-press an app on Home, in the app list, or in a folder to change it individually.",
                    ),
                    value = if (showAppLabels) tr("オン", "On") else tr("オフ", "Off"),
                    selected = showAppLabels,
                    isToggle = true,
                    onValueChange = ::setAppLabelsVisible,
                ),
                SettingsRow(
                    title = tr("横スクロール時の配置を分ける", "Separate sideways layout"),
                    summary = tr("通常表示と横スクロール時で、並び順とタイル／ウィジェットサイズを別々に保存します", "Saves a separate order and tile/widget sizes for the sideways layout"),
                    value = if (separateWideHomeOrder) tr("オン", "On") else tr("オフ", "Off"),
                    selected = separateWideHomeOrder,
                    isToggle = true,
                    onValueChange = if (homeLayoutLocked) null else ::setSeparateWideHomeOrder,
                ),
                SettingsRow(
                    title = tr("アニメーション効果を減らす", "Reduce animation"),
                    summary = tr("ホームをスクロールしたときにタイルが浮かぶ動きを止めます", "Stops tiles floating when you scroll Home"),
                    value = if (reduceMotion) tr("オン", "On") else tr("オフ", "Off"),
                    selected = reduceMotion,
                    isToggle = true,
                    onValueChange = ::setReduceMotion,
                ),
            ),
        ),
        SettingsSection(
            page = SettingsPage.THEME,
            title = tr("テーマ", "Theme"),
            rows = listOf(
                SettingsRow(
                    title = tr("システムの明暗設定に合わせる", "Follow system light/dark mode"),
                    summary = tr("ライト用・ダーク用のテーマを自動で使い分けます。オンにするとローテーションはオフになります", "Uses your light and dark themes automatically. Turning this on turns off rotation"),
                    selected = systemThemeConfig.enabled,
                    isToggle = true,
                    onValueChange = { saveSystemTheme(systemThemeConfig.copy(enabled = it)) },
                ),
                SettingsRow(
                    title = tr("ライトモードのテーマ", "Light mode theme"),
                    value = systemThemeConfig.lightTheme.displayName,
                    onClick = { editingLightTheme = true },
                ),
                SettingsRow(
                    title = tr("ダークモードのテーマ", "Dark mode theme"),
                    value = systemThemeConfig.darkTheme.displayName,
                    onClick = { editingLightTheme = false },
                ),
            ) + if (systemThemeConfig.enabled) emptyList() else LauncherTheme.values().map { theme ->
                SettingsRow(
                    title = theme.displayName,
                    summary = theme.description,
                    value = if (theme == currentTheme) tr("選択中", "Selected") else null,
                    selected = theme == currentTheme,
                    isThemeOption = true,
                    onClick = { selectTheme(theme) },
                )
            },
        ),
        SettingsSection(
            page = SettingsPage.ROTATION,
            title = tr("テーマローテーション", "Theme rotation"),
            rows = listOf(
                SettingsRow(
                    title = tr("テーマを自動で切り替える", "Switch themes automatically"),
                    summary = tr("選択したテーマを順番に切り替えます。省電力中は時刻が前後する場合があります。オンにするとシステム連動はオフになります", "Cycles through the selected themes. Timing may shift in battery saver. Turning this on turns off system following"),
                    selected = themeRotation.enabled,
                    isToggle = true,
                    onValueChange = { enabled ->
                        saveThemeRotation(themeRotation.copy(enabled = enabled))
                    },
                ),
                SettingsRow(
                    title = tr("切替間隔", "Interval"),
                    value = ThemeRotationInterval.values()
                        .first { it.millis == themeRotation.intervalMillis }.label,
                    onClick = { showThemeRotationIntervalDialog = true },
                ),
            ),
        ),
        SettingsSection(
            page = SettingsPage.ROTATION,
            title = tr("ローテーション対象", "Themes to rotate"),
            rows = LauncherTheme.values().map { theme ->
                SettingsRow(
                    title = theme.displayName,
                    summary = theme.description,
                    selected = theme in themeRotation.themes,
                    isToggle = true,
                    onValueChange = { selected ->
                        val updatedThemes = themeRotation.themes.toMutableSet().apply {
                            if (selected) add(theme) else remove(theme)
                        }
                        if (updatedThemes.size < 2) {
                            Toast.makeText(context, tr("対象テーマを2つ以上選んでください", "Choose at least two themes"), Toast.LENGTH_SHORT).show()
                        } else {
                            saveThemeRotation(themeRotation.copy(themes = updatedThemes))
                        }
                    },
                )
            },
        ),
        SettingsSection(
            page = SettingsPage.DEVICE,
            title = tr("端末の設定", "Device settings"),
            rows = listOf(
                SettingsRow(
                    title = tr("ホームランチャー", "Home app"),
                    summary = tr("ホームアプリを選ぶ画面を開きます", "Opens the screen for choosing your Home app"),
                    onClick = {
                        openSystemSettings(
                            Intent(Settings.ACTION_HOME_SETTINGS),
                            tr("ホームランチャーの設定", "Home app settings"),
                        )
                    },
                ),
            ),
        ),
        SettingsSection(
            page = SettingsPage.NOTIFICATIONS,
            title = tr("通知", "Notifications"),
            rows = listOf(
                SettingsRow(
                    title = tr("通知件数バッジを表示", "Show notification badges"),
                    summary = tr("通常のホームタイルに通知件数を表示します。通知ライブタイルの内容と件数には影響しません", "Shows notification counts on regular Home tiles. Live notification tiles are not affected"),
                    value = if (showNotificationBadges) tr("オン", "On") else tr("オフ", "Off"),
                    selected = showNotificationBadges,
                    isToggle = true,
                    onValueChange = ::setNotificationBadgesVisible,
                ),
                SettingsRow(
                    title = tr("通知へのアクセス", "Notification access"),
                    summary = tr("通知ライブタイルにアプリの通知を表示します", "Shows app notifications on live notification tiles"),
                    value = if (notificationAccessGranted) tr("許可済み", "Allowed") else tr("未許可", "Not allowed"),
                    selected = notificationAccessGranted,
                    onClick = {
                        openSystemSettings(
                            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS),
                            tr("通知へのアクセス設定", "Notification access settings"),
                        )
                    },
                ),
            ),
        ),
        SettingsSection(
            page = SettingsPage.BACKUP,
            title = tr("バックアップと復元", "Backup & restore"),
            rows = listOf(
                SettingsRow(
                    title = tr("バックアップを保存", "Save backup"),
                    summary = tr("ホームの配置・フォルダとカバー画像・Webリンク・テーマや表示設定をJSONファイルに保存します", "Saves Home layout, folders and their cover images, web links, theme, and display settings to a JSON file"),
                    onClick = {
                        if (!backupBusy) {
                            runCatching { exportBackupLauncher.launch(defaultBackupFileName()) }
                                .onFailure {
                                    Toast.makeText(
                                        context,
                                        tr("ファイルの保存画面を開けませんでした", "Couldn't open the file picker"),
                                        Toast.LENGTH_SHORT,
                                    ).show()
                                }
                        }
                    },
                ),
                SettingsRow(
                    title = tr("バックアップから復元", "Restore from backup"),
                    summary = tr("保存したJSONファイルからホームの配置と設定を復元します", "Restores Home layout and settings from a saved JSON file"),
                    onClick = {
                        if (!backupBusy) {
                            runCatching {
                                importBackupLauncher.launch(
                                    arrayOf("application/json", "text/plain", "*/*"),
                                )
                            }.onFailure {
                                Toast.makeText(
                                    context,
                                    tr("ファイルの選択画面を開けませんでした", "Couldn't open the file picker"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ),
                SettingsRow(
                    title = tr("含まれないデータ", "Not included"),
                    summary = tr("外部ウィジェット、ピン留めショートカット、写真・動画、ガラスの壁紙画像、検索フォルダは端末固有のため含まれません", "External widgets, pinned shortcuts, photos/videos, Glass wallpaper images, and search folders are device-specific and not included"),
                ),
            ),
        ),
    )
    val displayedSections = if (currentTheme.isGlass || page == SettingsPage.GLASS) {
        sections + SettingsSection(
            page = SettingsPage.GLASS,
            title = if (currentTheme.isGlass) currentTheme.displayName else SettingsPage.GLASS.title,
            content = { GlassThemeSettings() },
        )
    } else {
        sections
    }
    val settingsTrailingPadding = WindowInsets.systemBars
        .union(WindowInsets.displayCutout)
        .asPaddingValues()
        .calculateBottomPadding()

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .zIndex(1f)
            .semantics {
                contentDescription = tr("設定画面", "Settings")
            },
        contentAlignment = Alignment.TopCenter,
    ) {
        // Keep taps outside the content from reaching the launcher underneath. The shield is a
        // sibling behind the settings column, so the column's own controls and scroll gestures
        // remain interactive while the rest of the full-screen surface is inert.
        Box(
            modifier = Modifier
                .matchParentSize()
                .pointerInput(Unit) {
                    awaitEachGesture {
                        while (true) {
                            val event = awaitPointerEvent(PointerEventPass.Main)
                            event.changes.forEach { it.consume() }
                            if (event.changes.none { it.pressed }) break
                        }
                    }
                },
        )
        Scaffold(
            modifier = Modifier
                .widthIn(max = 720.dp)
                .fillMaxSize(),
            containerColor = MaterialTheme.colorScheme.background,
            contentWindowInsets = WindowInsets(0, 0, 0, 0),
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            text = page?.title ?: tr("設定", "Settings"),
                            style = MaterialTheme.typography.titleLarge,
                        )
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = goBack,
                            modifier = Modifier.semantics {
                                contentDescription = if (page == null) {
                                    tr("ランチャーに戻る", "Back to launcher")
                                } else {
                                    tr("設定一覧に戻る", "Back to settings")
                                }
                                role = Role.Button
                            },
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ms_arrow_back),
                                contentDescription = null,
                            )
                        }
                    },
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surface,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    ),
                    windowInsets = WindowInsets.safeDrawing.only(
                        WindowInsetsSides.Top + WindowInsetsSides.Horizontal,
                    ),
                )
            },
        ) { innerPadding ->
            pageStates.SaveableStateProvider(page?.name ?: "settings-overview") {
                if (page == SettingsPage.SIZING) {
                    Box(Modifier.fillMaxSize().padding(innerPadding).consumeWindowInsets(innerPadding)
                        .windowInsetsPadding(WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal))
                        .padding(start = 12.dp, end = 12.dp, top = 12.dp, bottom = 12.dp + settingsTrailingPadding)) {
                        AppDisplaySizingSettings(previewApps, posture)
                    }
                } else Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .padding(innerPadding)
                        .consumeWindowInsets(innerPadding)
                        .windowInsetsPadding(
                            WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                        )
                        .verticalScroll(rememberScrollState())
                        .padding(
                            start = 12.dp,
                            top = 8.dp,
                            end = 12.dp,
                            bottom = 8.dp + settingsTrailingPadding,
                        ),
                    verticalArrangement = Arrangement.spacedBy(18.dp),
                ) {
                    if (page == null) {
                        SettingsPageList(
                            pages = SettingsPage.entries.filter { candidate ->
                                candidate != SettingsPage.GLASS || currentTheme.isGlass
                            },
                            onOpen = { page = it },
                        )
                    } else {
                        displayedSections.filter { it.page == page }.forEach { section ->
                            SettingsSectionContent(section, showTitle = section.title != page?.title)
                        }
                    }
                }
            }
        }
    }
    pendingRestoreBackup?.let { payload ->
        val exportedAtText = payload.exportedAtMillis
            .takeIf { it > 0L }
            ?.let { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(it)) }
        val summaryLines = buildList {
            if (exportedAtText != null) {
                add(tr("作成日時：$exportedAtText", "Created: $exportedAtText"))
            }
            add(
                tr(
                    "ホーム：${payload.home.layout.pageCount}ページ・アプリ${payload.home.favoriteIds.size}件・フォルダ${payload.home.folders.size}件・Webリンク${payload.home.webLinks.size}件",
                    "Home: ${payload.home.layout.pageCount} pages, ${payload.home.favoriteIds.size} apps, ${payload.home.folders.size} folders, ${payload.home.webLinks.size} web links",
                ),
            )
            add(tr("テーマ：${payload.settings.theme.displayName}", "Theme: ${payload.settings.theme.displayName}"))
            add("")
            add(
                tr(
                    "現在のホーム配置と設定を上書きします。外部ウィジェットや写真・動画は残ります。",
                    "This replaces your current Home layout and settings. External widgets and photos/videos are kept.",
                ),
            )
        }
        AlertDialog(
            onDismissRequest = { if (!backupBusy) pendingRestoreBackup = null },
            title = { Text(tr("バックアップから復元", "Restore from backup")) },
            text = { Text(summaryLines.joinToString("\n")) },
            confirmButton = {
                TextButton(
                    enabled = !backupBusy,
                    onClick = {
                        backupBusy = true
                        backupScope.launch {
                            val restored = withContext(Dispatchers.IO) {
                                restoreLauncherBackup(context, payload)
                            }
                            backupBusy = false
                            pendingRestoreBackup = null
                            if (restored) {
                                glassWallpaperController?.reloadPreferences()
                                searchController.refresh()
                                themeRotation = readThemeRotationConfig(context)
                                onBackupRestored()
                                Toast.makeText(
                                    context,
                                    tr("バックアップを復元しました", "Backup restored"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            } else {
                                Toast.makeText(
                                    context,
                                    tr("バックアップを復元できませんでした", "Couldn't restore the backup"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                            }
                        }
                    },
                ) {
                    Text(tr("復元", "Restore"))
                }
            },
            dismissButton = {
                TextButton(
                    enabled = !backupBusy,
                    onClick = { pendingRestoreBackup = null },
                ) {
                    Text(tr("キャンセル", "Cancel"))
                }
            },
        )
    }
    editingLightTheme?.let { isLight ->
        val selectedTheme = if (isLight) systemThemeConfig.lightTheme else systemThemeConfig.darkTheme
        AlertDialog(
            onDismissRequest = { editingLightTheme = null },
            title = { Text(if (isLight) tr("ライトモードのテーマ", "Light mode theme") else tr("ダークモードのテーマ", "Dark mode theme")) },
            text = {
                Column(modifier = Modifier.verticalScroll(rememberScrollState())) {
                    LauncherTheme.values().forEach { theme ->
                        Row(
                            modifier = Modifier.fillMaxWidth()
                                .selectable(
                                    selected = theme == selectedTheme,
                                    role = Role.RadioButton,
                                    onClick = {
                                        saveSystemTheme(if (isLight) systemThemeConfig.copy(lightTheme = theme) else systemThemeConfig.copy(darkTheme = theme))
                                        editingLightTheme = null
                                    },
                                )
                                .padding(vertical = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = theme == selectedTheme, onClick = null)
                            Text(theme.displayName, modifier = Modifier.padding(start = 12.dp))
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { editingLightTheme = null }) { Text(tr("閉じる", "Close")) }
            },
        )
    }
    if (showThemeRotationIntervalDialog) {
        AlertDialog(
            onDismissRequest = { showThemeRotationIntervalDialog = false },
            title = { Text(tr("テーマの切替間隔", "Theme change interval")) },
            text = {
                Column {
                    ThemeRotationInterval.values().forEach { interval ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .selectable(
                                    selected = themeRotation.intervalMillis == interval.millis,
                                    role = Role.RadioButton,
                                    onClick = {
                                        showThemeRotationIntervalDialog = false
                                        saveThemeRotation(themeRotation.copy(intervalMillis = interval.millis))
                                    },
                                )
                                .semantics(mergeDescendants = true) {
                                    stateDescription = if (themeRotation.intervalMillis == interval.millis) {
                                        tr("選択中", "Selected")
                                    } else {
                                        tr("選択可能", "Available")
                                    }
                                }
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = themeRotation.intervalMillis == interval.millis,
                                onClick = null,
                            )
                            Text(
                                text = interval.label,
                                modifier = Modifier.padding(start = 12.dp),
                                style = MaterialTheme.typography.bodyLarge,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(onClick = { showThemeRotationIntervalDialog = false }) {
                    Text(tr("閉じる", "Close"))
                }
            },
        )
    }
}

@Composable
private fun SettingsPageList(pages: List<SettingsPage>, onOpen: (SettingsPage) -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.large,
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column {
            pages.forEachIndexed { index, page ->
                ListItem(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable(role = Role.Button, onClick = { onOpen(page) })
                        .semantics(mergeDescendants = true) {},
                    leadingContent = {
                        Icon(painterResource(page.icon), contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    headlineContent = { Text(page.title) },
                    supportingContent = { Text(page.summary) },
                    trailingContent = {
                        Icon(painterResource(R.drawable.ms_chevron_right), contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant)
                    },
                    colors = ListItemDefaults.colors(containerColor = androidx.compose.ui.graphics.Color.Transparent),
                )
                if (index < pages.lastIndex) {
                    HorizontalDivider(modifier = Modifier.padding(horizontal = 16.dp),
                        color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        }
    }
}

@Composable
private fun SettingsSectionContent(section: SettingsSection, showTitle: Boolean) {
    Column(
        modifier = Modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showTitle) {
            Text(
                text = section.title,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.labelMedium,
            )
        }
        Surface(
            modifier = Modifier.fillMaxWidth(),
            shape = MaterialTheme.shapes.large,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            tonalElevation = 1.dp,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) {
            val content = section.content
            if (content != null) {
                content()
            } else {
                Column {
                    section.rows.forEachIndexed { index, row ->
                        SettingsRowContent(row)
                        if (index < section.rows.lastIndex) {
                            HorizontalDivider(
                                modifier = Modifier.padding(horizontal = 16.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsRowContent(row: SettingsRow) {
    val action = row.onClick
    val onValueChange = row.onValueChange
    val interactiveModifier = when {
        row.isToggle && onValueChange != null -> {
            Modifier
                .toggleable(
                    value = row.selected,
                    role = Role.Switch,
                    onValueChange = onValueChange,
                )
                // toggleable owns the switch role, state, and accessibility click action. This
                // outer merged node only supplies the stable label/state wording and deliberately
                // does not add a second onClick action.
                .semantics(mergeDescendants = true) {
                    stateDescription = if (row.selected) tr("オン", "On") else tr("オフ", "Off")
                }
        }

        row.isThemeOption && action != null -> {
            Modifier
                .selectable(
                    selected = row.selected,
                    role = Role.RadioButton,
                    onClick = action,
                )
                .semantics(mergeDescendants = true) {
                    stateDescription = if (row.selected) tr("選択中", "Selected") else tr("選択可能", "Available")
                }
        }

        action != null -> {
            Modifier
                .clickable(
                    role = Role.Button,
                    onClickLabel = row.title,
                    onClick = action,
                )
                .semantics(mergeDescendants = true) {}
        }

        else -> Modifier
    }
    ListItem(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 60.dp)
            .then(interactiveModifier),
        headlineContent = {
            Text(
                text = row.title,
                color = MaterialTheme.colorScheme.onSurface,
                style = MaterialTheme.typography.bodyLarge,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        },
        supportingContent = row.summary?.let { summary ->
            {
                Text(
                    text = summary,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.bodyMedium,
                    maxLines = 4,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        },
        trailingContent = {
            when {
                row.isToggle -> {
                    Switch(
                        checked = row.selected,
                        enabled = row.onValueChange != null,
                        onCheckedChange = null,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }

                row.isThemeOption -> {
                    RadioButton(
                        selected = row.selected,
                        onClick = null,
                        modifier = Modifier.clearAndSetSemantics {},
                    )
                }

                row.value != null || action != null -> {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        row.value?.let { value ->
                            Text(
                                text = value,
                                color = MaterialTheme.colorScheme.primary,
                                style = MaterialTheme.typography.labelLarge,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (action != null) {
                            Icon(
                                painter = painterResource(R.drawable.ms_chevron_right),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        },
        colors = ListItemDefaults.colors(
            containerColor = if (row.isThemeOption && row.selected) {
                MaterialTheme.colorScheme.secondaryContainer
            } else {
                androidx.compose.ui.graphics.Color.Transparent
            },
        ),
    )
}
