package com.fiilda.launcher

import dev.glasslab.glass.GlassGeometrySignal
import android.view.HapticFeedbackConstants
import android.view.View
import android.widget.ImageView
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.tween
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.CompositingStrategy
import kotlin.math.roundToInt
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.lazy.items as lazyItems
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.onLongClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.viewinterop.AndroidView
import java.util.concurrent.atomic.AtomicBoolean
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue

/** App tile rendering, shortcut projections, and the searchable app drawer. */
private fun gridRowSpans(
    apps: List<LaunchableApp>,
    columns: Int,
    appTileSizes: Map<String, AppTileSize>,
): List<Int> {
    if (apps.isEmpty()) return listOf(1)
    val rows = mutableListOf<Int>()
    var occupied = 0
    var rowSpan = 1
    apps.forEach { app ->
        val size = appGridItemSize(app, columns, appTileSizes)
        if (occupied > 0 && occupied + size.columnSpan > columns) {
            rows += rowSpan
            occupied = 0
            rowSpan = 1
        }
        occupied += size.columnSpan
        rowSpan = maxOf(rowSpan, size.rowSpan)
        if (occupied >= columns) {
            rows += rowSpan
            occupied = 0
            rowSpan = 1
        }
    }
    if (occupied > 0) rows += rowSpan
    return rows
}

private fun appGridItemSize(
    app: LaunchableApp,
    columns: Int,
    appTileSizes: Map<String, AppTileSize>,
): GridItemSize {
    val size = appTileSizes[favoriteId(app)] ?: AppTileSize.SMALL
    return GridItemSize(
        columnSpan = minOf(size.columnSpan, columns),
        rowSpan = size.rowSpan,
    )
}

@Composable
private fun AppGrid(
    apps: List<LaunchableApp>,
    columns: Int,
    posture: Posture,
    selectedPackage: String?,
    appTileSizes: Map<String, AppTileSize> = emptyMap(),
    onOpenApp: (LaunchableApp) -> Unit,
    onLongPress: ((LaunchableApp) -> Unit)? = null,
) {
    val rowSpans = gridRowSpans(apps, columns, appTileSizes)
    androidx.compose.foundation.layout.BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
        val gap = 3.dp
        val cellWidth = (maxWidth - gap * (columns - 1)) / columns
        val gridHeight = rowSpans.foldIndexed(0.dp) { index, total, rowSpan ->
            total + cellWidth * rowSpan +
                (if (rowSpan > 1) gap else 0.dp) +
                (if (index > 0) gap else 0.dp)
        }
        LazyVerticalGrid(
            columns = GridCells.Fixed(columns),
            modifier = Modifier.fillMaxWidth().height(gridHeight),
            userScrollEnabled = false,
            contentPadding = PaddingValues(0.dp),
            horizontalArrangement = Arrangement.spacedBy(gap),
            verticalArrangement = Arrangement.spacedBy(gap),
        ) {
            items(
                items = apps,
                key = { "home-${favoriteId(it)}" },
                span = { app ->
                    GridItemSpan(appGridItemSize(app, columns, appTileSizes).columnSpan)
                },
            ) { app ->
                AppTile(
                    app = app,
                    posture = posture,
                    selected = app.packageIdentity() == selectedPackage,
                    size = appTileSizes[favoriteId(app)] ?: AppTileSize.SMALL,
                    cellSize = cellWidth,
                    onClick = { onOpenApp(app) },
                    onLongClick = onLongPress?.let { callback -> { callback(app) } },
                )
            }
        }
    }
}

@Composable
internal fun AppTile(
    app: LaunchableApp,
    posture: Posture,
    selected: Boolean,
    showSelectedBorder: Boolean = true,
    patternAccent: Boolean = false,
    size: AppTileSize = AppTileSize.SMALL,
    exactGridFootprint: Boolean = false,
    contentMode: AppTileContentMode = AppTileContentMode.SHORTCUTS,
    cellSize: Dp? = null,
    interactive: Boolean = true,
    accessibilityLabel: String? = null,
    drawerGestureSignal: AppDrawerGestureSignal? = null,
    shortcuts: List<ResolvedLauncherShortcut> = emptyList(),
    notifications: List<ActiveNotificationSnapshot> = emptyList(),
    onClick: () -> Unit,
    onShortcutClick: (ResolvedLauncherShortcut) -> Unit = {},
    onNotificationClick: (ActiveNotificationSnapshot) -> Unit = {},
    onLongClick: (() -> Unit)? = null,
) {
    val isWindows8 = LocalLauncherTheme.current == LauncherTheme.WINDOWS_8
    val displaySizing = LocalAppDisplaySizing.current
    val glassEnabled = LocalLauncherGlass.current.enabled
    val showNotificationBadges = LocalShowNotificationBadges.current
    val iconTileColor = Color(app.tileColorArgb.toLong() and 0xFFFF_FFFFL)
    val selectedTileColorArgb = selectedIconTileColor(app.tileColorArgb)
    val tileSurface = if (isWindows8) {
        Color(selectedTileColorArgb.toLong() and 0xFFFF_FFFFL)
            .takeIf { selected }
            ?: iconTileColor
    } else {
        if (selected) FiiLDASelectedSurface else FiiLDASurface
    }
    val tileContentColor = if (isWindows8) {
        val contentColorArgb = if (selected) {
            accessibleTileForegroundArgb(selectedTileColorArgb)
        } else {
            app.tileContentColorArgb
        }
        Color(contentColorArgb.toLong() and 0xFFFF_FFFFL)
    } else {
        if (selected) FiiLDAInk else FiiLDAMuted
    }
    val hasShortcutPresentation = contentMode == AppTileContentMode.SHORTCUTS &&
        size.supportsShortcuts() &&
        shortcuts.isNotEmpty()
    val hasNotificationPresentation = contentMode == AppTileContentMode.NOTIFICATIONS &&
        size != AppTileSize.SMALL &&
        notifications.isNotEmpty()
    val showLabel = isAppLabelVisible(favoriteId(app))
    val wideLabelRow = size.isWideRow && showLabel && !hasShortcutPresentation && !hasNotificationPresentation
    val shortcutAppCellSurface = if (isWindows8) {
        tileSurface
    } else {
        FiiLDAAccentSurface
    }
    val shortcutCellSurface = if (isWindows8) iconTileColor else FiiLDASurface
    val shortcutEmptyCellSurface = if (isWindows8) {
        subduedAppTileColor(iconTileColor)
    } else {
        FiiLDADeep
    }
    val shortcutDividerColor = when {
        isWindows8 -> Color.Transparent
        else -> FiiLDALine
    }
    val shortcutAppContentColor = if (isWindows8) {
        tileContentColor
    } else {
        FiiLDAInk
    }
    // On Windows 8 each shortcut cell stays on the app's own flat color, so use the foreground
    // computed for that color rather than the selected-state foreground of the outer tile.
    val shortcutContentColor = if (isWindows8) {
        Color(app.tileContentColorArgb.toLong() and 0xFFFF_FFFFL)
    } else {
        tileContentColor
    }
    val tileView = LocalView.current
    val interaction = when {
        !interactive -> Modifier
        onLongClick == null -> Modifier.clickable(onClick = onClick)
        else -> Modifier.combinedClickable(
            onClick = {
                if (drawerGestureSignal?.isContaminated() != true) {
                    onClick()
                }
            },
            hapticFeedbackEnabled = drawerGestureSignal == null,
            onLongClick = {
                if (drawerGestureSignal?.isContaminated() != true) {
                    if (drawerGestureSignal != null) {
                        tileView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS)
                    }
                    onLongClick()
                }
            },
        )
    }
    val tileShape = when {
        exactGridFootprint -> {
            // HomeBoard's custom layout already supplies the exact placement footprint, including
            // inter-cell gaps. Do not reconstruct TALL/LARGE height from an aspect ratio here.
            Modifier.fillMaxSize()
        }
        size.isWideRow && cellSize != null -> Modifier.height(cellSize)
        else -> Modifier.aspectRatio(size.columnSpan.toFloat() / size.rowSpan.toFloat())
    }
    val wideIconSize = displaySizing.fittedIconSizeDp(
        preferredDp = 63f,
        availableWidthDp = cellSize?.value ?: 63f,
        availableHeightDp = cellSize?.value ?: 63f,
        labelHeightDp = 0f,
    ).dp.let { fitted ->
        cellSize?.let { fitted.coerceAtMost((it - 12.dp).coerceAtLeast(0.dp)) } ?: fitted
    }
    val wideIconSidePadding = cellSize
        ?.let { ((it - wideIconSize) / 2).coerceAtLeast(6.dp) }
        ?: 12.dp
    val tileBorder = when {
        isWindows8 -> Color.Transparent
        size != AppTileSize.SMALL -> FiiLDACyan
        showSelectedBorder && selected -> FiiLDACyan
        patternAccent -> FiiLDACyan.copy(alpha = 0.78f)
        else -> FiiLDALine
    }
    val accessibilityModifier = accessibilityLabel?.let { label ->
        Modifier.clearAndSetSemantics {
            contentDescription = label
            role = Role.Button
            onClick(label = tr("アプリを開く", "Open app")) {
                onClick()
                true
            }
            onLongClick?.let { callback ->
                onLongClick(label = tr("アプリ操作", "App actions")) {
                    callback()
                    true
                }
            }
        }
    } ?: Modifier

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .then(tileShape)
            .clipToBounds()
            .then(
                if (glassEnabled) {
                    Modifier.launcherGlassTile(fallbackColor = tileSurface)
                } else {
                    Modifier.launcherShapedSurface(LauncherTileShape, tileBorder, tileSurface)
                },
            )
            .then(interaction)
            .then(accessibilityModifier),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .then(
                if (hasShortcutPresentation) {
                        // Child surfaces own the complete visible footprint so their 3dp internal
                        // divider matches the outer HomeGrid gap rather than inheriting tile
                        // padding.
                        Modifier.padding(0.dp)
                    } else if (wideLabelRow) {
                        Modifier.padding(
                            start = wideIconSidePadding,
                            top = 6.dp,
                            end = 6.dp,
                            bottom = 6.dp,
                        )
                    } else {
                        Modifier.padding(2.dp)
                    },
                )
                // Register only the sharp icon/label layer. The outer tile glass remains excluded
                // from the navigation scene replay.
                .launcherGlassContributor(),
            contentAlignment = Alignment.Center,
        ) {
        if (wideLabelRow) {
            Row(
                modifier = Modifier.fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LauncherIcon(app = app, size = wideIconSize)
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = app.label,
                        color = tileContentColor,
                        fontSize = displaySizing.labelSizeSp(homeAppTileLabelFontSizeSp(posture).toFloat()).sp,
                        lineHeight = displaySizing.labelSizeSp(homeAppTileLabelFontSizeSp(posture).toFloat()).sp * AppLabelLineHeightRatio,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        } else if (hasNotificationPresentation) {
            NotificationLiveTile(
                app = app,
                size = size,
                notifications = notifications,
                appContentColor = tileContentColor,
                notificationSurface = shortcutCellSurface,
                notificationContentColor = shortcutContentColor,
                onAppClick = onClick,
                onNotificationClick = onNotificationClick,
            )
        } else if (size.isWideRow && hasShortcutPresentation) {
            AppShortcutSplit(
                app = app,
                shortcut = shortcuts.first(),
                axis = AppShortcutSplitAxis.HORIZONTAL,
                appCellSurface = shortcutAppCellSurface,
                shortcutCellSurface = shortcutCellSurface,
                dividerColor = shortcutDividerColor,
                appContentColor = shortcutAppContentColor,
                shortcutContentColor = shortcutContentColor,
                onClick = onClick,
                onShortcutClick = onShortcutClick,
            )
        } else if (size.isTallPair && hasShortcutPresentation) {
            AppShortcutSplit(
                app = app,
                shortcut = shortcuts.first(),
                axis = AppShortcutSplitAxis.VERTICAL,
                appCellSurface = shortcutAppCellSurface,
                shortcutCellSurface = shortcutCellSurface,
                dividerColor = shortcutDividerColor,
                appContentColor = shortcutAppContentColor,
                shortcutContentColor = shortcutContentColor,
                onClick = onClick,
                onShortcutClick = onShortcutClick,
            )
        } else if (size.isSquareBlock && hasShortcutPresentation) {
            LargeAppShortcutGrid(
                app = app,
                shortcuts = shortcuts,
                appCellSurface = shortcutAppCellSurface,
                shortcutCellSurface = shortcutCellSurface,
                emptyCellSurface = shortcutEmptyCellSurface,
                dividerColor = shortcutDividerColor,
                appContentColor = shortcutAppContentColor,
                shortcutContentColor = shortcutContentColor,
                onClick = onClick,
                onShortcutClick = onShortcutClick,
            )
        } else if (hasShortcutPresentation) {
            AppShortcutList(
                app = app,
                size = size,
                shortcuts = shortcuts,
                appCellSurface = shortcutAppCellSurface,
                shortcutCellSurface = shortcutCellSurface,
                dividerColor = shortcutDividerColor,
                appContentColor = shortcutAppContentColor,
                shortcutContentColor = shortcutContentColor,
                onClick = onClick,
                onShortcutClick = onShortcutClick,
            )
        } else {
            val standardLabelSize = homeAppTileLabelFontSizeSp(posture).sp
            val labelFontSize = displaySizing.labelSizeSp(standardLabelSize.value).sp
            BoxWithConstraints(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                val standardLabelHeight = if (showLabel) measuredAppLabelHeight(
                    app.label, standardLabelSize, maxWidth, 1,
                    androidx.compose.ui.text.TextStyle.Default, horizontalPadding = 2.dp,
                ) + 2.dp else 0.dp
                val labelHeight = if (showLabel) measuredAppLabelHeight(
                    app.label, labelFontSize, maxWidth, 1,
                    androidx.compose.ui.text.TextStyle.Default, horizontalPadding = 2.dp,
                ) + 2.dp else 0.dp
                val iconSize = displaySizing.fittedIconSizeDp(
                    preferredDp = if (size.rowSpan >= 2 && size.columnSpan >= 2) 87f else 63f,
                    availableWidthDp = maxWidth.value,
                    availableHeightDp = maxHeight.value,
                    standardLabelHeightDp = if (showLabel) standardLabelHeight.value else 0f,
                    labelHeightDp = if (showLabel) labelHeight.value else 0f,
                ).dp
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    LauncherIcon(app = app, size = iconSize)
                    if (showLabel) {
                        FitText(
                            text = app.label,
                            color = tileContentColor,
                            maxFontSize = labelFontSize,
                            lineHeight = labelFontSize * AppLabelLineHeightRatio,
                            minFontSize = displaySizing.labelSizeSp(AppLabelMinFontSizeSp.toFloat()).sp,
                            modifier = Modifier.padding(top = 2.dp, start = 2.dp, end = 2.dp),
                        )
                    }
                }
            }
        }
        }
        if (shouldRenderNotificationBadge(
                showNotificationBadges = showNotificationBadges,
                notificationCount = notifications.size,
                isLiveTile = hasNotificationPresentation,
            )
        ) {
            NotificationBadge(
                count = notifications.size,
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .launcherGlassContributor(cornerRadius = 0.dp),
                tileSurface = tileSurface,
                tileContentColor = tileContentColor,
            )
        }
    }
}

/** Keeps Windows 8 placeholders flat and app-derived while making them visibly subdued. */
private fun subduedAppTileColor(color: Color): Color = Color(
    red = color.red * 0.58f,
    green = color.green * 0.58f,
    blue = color.blue * 0.58f,
    alpha = 1f,
)

private enum class AppShortcutSplitAxis { HORIZONTAL, VERTICAL }

@Composable
private fun NotificationBadge(
    count: Int,
    modifier: Modifier = Modifier,
    tileSurface: Color,
    tileContentColor: Color,
) {
    val label = if (count > 99) "99+" else count.toString()
    val fontScale = LocalDensity.current.fontScale
    val glassEnabled = LocalLauncherGlass.current.enabled
    val colors = notificationBadgeColors(
        tileSurface = tileSurface,
        tileContentColor = tileContentColor,
    )
    Box(
        modifier = modifier
            .padding(5.dp)
            .size(NotificationBadgeSide)
            .then(
                if (glassEnabled) {
                    Modifier.launcherBorder(1.dp, FiiLDALineStrong)
                } else {
                    Modifier
                        .launcherBorder(1.dp, colors.border)
                        .background(colors.background)
                },
            )
            .semantics {
                contentDescription = tr("${count}件の通知", "${count} notifications")
                stateDescription = tr("現在の通知", "Current notifications")
            }
            .padding(horizontal = 1.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (glassEnabled) FiiLDAInk else colors.content,
            fontSize = notificationBadgeTextSizeSp(label, fontScale).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            softWrap = false,
            textAlign = TextAlign.Center,
        )
    }
}

private val NotificationBadgeSide = 24.dp

@Composable
private fun NotificationLiveTile(
    app: LaunchableApp,
    size: AppTileSize,
    notifications: List<ActiveNotificationSnapshot>,
    appContentColor: Color,
    notificationSurface: Color,
    notificationContentColor: Color,
    onAppClick: () -> Unit,
    onNotificationClick: (ActiveNotificationSnapshot) -> Unit,
) {
    val fontScale = LocalDensity.current.fontScale
    val displaySizing = LocalAppDisplaySizing.current
    val sizing = displaySizing.normalized()
    val headerScale = maxOf(fontScale, fontScale * sizing.labelScale, sizing.iconScale)
    val adaptedCapacity = notificationTileCapacityForFontScale(size, headerScale)
    val visible = notifications.take(adaptedCapacity)
    val rowMinHeight = when {
        fontScale >= 1.7f -> 38.dp
        fontScale >= 1.3f -> 34.dp
        else -> 30.dp
    }
    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = rowMinHeight)
                .clickable(role = Role.Button, onClick = onAppClick)
                .semantics(mergeDescendants = true) {
                    role = Role.Button
                    contentDescription = tr("アプリ、${app.label}", "App, ${app.label}")
                    stateDescription = tr("${notifications.size}件の通知", "${notifications.size} notifications")
                    onClick(label = tr("アプリを開く", "Open app")) {
                        onAppClick()
                        true
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LauncherIcon(
                app = app,
                size = displaySizing.iconSizeDp(if (size.rowSpan >= 3 && size.columnSpan >= 2) 34f else 28f).dp,
            )
            if (isAppLabelVisible(favoriteId(app))) {
                Text(
                    text = app.label,
                    color = appContentColor,
                    fontSize = displaySizing.labelSizeSp(11f).sp,
                    lineHeight = displaySizing.labelSizeSp(11f).sp * AppLabelLineHeightRatio,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier
                        .weight(1f)
                        .padding(start = 5.dp),
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            Text(
                text = tr("${notifications.size}件", "${notifications.size}"),
                color = FiiLDACyan,
                fontSize = 9.sp,
                maxLines = 1,
            )
        }
        visible.forEach { notification ->
            NotificationLiveRow(
                notification = notification,
                surface = notificationSurface,
                contentColor = notificationContentColor,
                fontScale = fontScale,
                onClick = { onNotificationClick(notification) },
            )
        }
        notificationOverflowLabel(notifications.size, adaptedCapacity)?.let { overflow ->
            Text(
                text = overflow,
                color = FiiLDAMuted,
                fontSize = 9.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun NotificationLiveRow(
    notification: ActiveNotificationSnapshot,
    surface: Color,
    contentColor: Color,
    fontScale: Float,
    onClick: () -> Unit,
) {
    val title = notification.title.ifBlank {
        notification.body.ifBlank { tr("通知", "Notification") }
    }
    val glassEnabled = LocalLauncherGlass.current.enabled
    // At large accessibility scales, retaining a second text line would push a fixed-height row
    // beyond its tile. The title remains one ellipsized line and the body returns at normal scale.
    val body = notification.body.takeIf {
        fontScale < 1.3f && it.isNotBlank() && it != title
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(
                min = when {
                    fontScale >= 1.7f -> 38.dp
                    fontScale >= 1.3f -> 34.dp
                    else -> 30.dp
                },
            )
            .then(
                if (glassEnabled) {
                    Modifier.launcherBorder(1.dp, FiiLDALine)
                } else {
                    Modifier
                        .launcherBorder(1.dp, FiiLDALine)
                        .background(surface)
                },
            )
            .clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = buildString {
                    append(tr("通知、", "Notification, "))
                    append(title)
                    body?.let { append(tr("、$it", ", $it")) }
                }
                onClick(label = tr("通知を開く", "Open notification")) {
                    onClick()
                    true
                }
            }
            .padding(horizontal = 5.dp, vertical = 3.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text(
            text = title,
            color = contentColor,
            fontSize = 10.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        body?.let {
            Text(
                text = it,
                color = contentColor.copy(alpha = 0.75f),
                fontSize = 8.sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 1.dp),
            )
        }
    }
}

/** Compact shortcut list used by the two taller footprints added for notification-oriented use. */
@Composable
private fun AppShortcutList(
    app: LaunchableApp,
    size: AppTileSize,
    shortcuts: List<ResolvedLauncherShortcut>,
    appCellSurface: Color,
    shortcutCellSurface: Color,
    dividerColor: Color,
    appContentColor: Color,
    shortcutContentColor: Color,
    onClick: () -> Unit,
    onShortcutClick: (ResolvedLauncherShortcut) -> Unit,
) {
    val visible = shortcuts.take(notificationTileCapacity(size).coerceAtLeast(1))
    val iconSize = 42.dp
    Column(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
    ) {
        AppShortcutCell(
            modifier = Modifier.weight(1f).fillMaxWidth(),
            surface = appCellSurface,
            dividerColor = dividerColor,
            contentColor = appContentColor,
            iconSize = iconSize,
            label = app.label,
            description = tr("アプリ、${app.label}", "App, ${app.label}"),
            actionLabel = tr("アプリを開く", "Open app"),
            appId = favoriteId(app),
            onClick = onClick,
            icon = { fittedSize -> LauncherIcon(app = app, size = fittedSize) },
        )
        visible.forEach { shortcut ->
            AppShortcutCell(
                modifier = Modifier.weight(1f).fillMaxWidth(),
                surface = shortcutCellSurface,
                dividerColor = dividerColor,
                contentColor = shortcutContentColor,
                iconSize = iconSize,
                label = shortcut.label,
                description = tr("ショートカット、${shortcut.label}", "Shortcut, ${shortcut.label}"),
                actionLabel = tr("ショートカットを開く", "Open shortcut"),
                onClick = { onShortcutClick(shortcut) },
                icon = { fittedSize ->
                    ShortcutIcon(
                        shortcut = shortcut,
                        fallback = app,
                        size = fittedSize,
                    )
                },
            )
        }
    }
}

/** Renders the two-cell WIDE/TALL presentation without applying the legacy WIDE padding. */
@Composable
private fun AppShortcutSplit(
    app: LaunchableApp,
    shortcut: ResolvedLauncherShortcut,
    axis: AppShortcutSplitAxis,
    appCellSurface: Color,
    shortcutCellSurface: Color,
    dividerColor: Color,
    appContentColor: Color,
    shortcutContentColor: Color,
    onClick: () -> Unit,
    onShortcutClick: (ResolvedLauncherShortcut) -> Unit,
) {
    val iconSize = shortcutCellIconSizeDp().dp
    val appCell: @Composable (Modifier) -> Unit = { modifier ->
        AppShortcutCell(
            modifier = modifier,
            surface = appCellSurface,
            dividerColor = dividerColor,
            contentColor = appContentColor,
            iconSize = iconSize,
            label = app.label,
            description = tr("アプリ、${app.label}", "App, ${app.label}"),
            actionLabel = tr("アプリを開く", "Open app"),
            appId = favoriteId(app),
            onClick = onClick,
            icon = { fittedSize -> LauncherIcon(app = app, size = fittedSize) },
        )
    }
    val shortcutCell: @Composable (Modifier) -> Unit = { modifier ->
        AppShortcutCell(
            modifier = modifier,
            surface = shortcutCellSurface,
            dividerColor = dividerColor,
            contentColor = shortcutContentColor,
            iconSize = iconSize,
            label = shortcut.label,
            description = tr("ショートカット、${shortcut.label}", "Shortcut, ${shortcut.label}"),
            actionLabel = tr("ショートカットを開く", "Open shortcut"),
            onClick = { onShortcutClick(shortcut) },
            icon = { fittedSize ->
                ShortcutIcon(
                    shortcut = shortcut,
                    fallback = app,
                    size = fittedSize,
                )
            },
        )
    }
    if (axis == AppShortcutSplitAxis.HORIZONTAL) {
        Row(
            modifier = Modifier.fillMaxSize(),
            horizontalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
        ) {
            appCell(Modifier.weight(1f).fillMaxHeight())
            shortcutCell(Modifier.weight(1f).fillMaxHeight())
        }
    } else {
        Column(
            modifier = Modifier.fillMaxSize(),
            verticalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
        ) {
            appCell(Modifier.weight(1f).fillMaxWidth())
            shortcutCell(Modifier.weight(1f).fillMaxWidth())
        }
    }
}

/**
 * The populated large-tile presentation keeps the app launch in the top-left cell and exposes
 * up to three public shortcuts in the remaining cells. Empty cells intentionally have no
 * semantics or click handler: a partial shortcut list must never suggest an action that does not
 * exist.
 */
@Composable
private fun LargeAppShortcutGrid(
    app: LaunchableApp,
    shortcuts: List<ResolvedLauncherShortcut>,
    appCellSurface: Color,
    shortcutCellSurface: Color,
    emptyCellSurface: Color,
    dividerColor: Color,
    appContentColor: Color,
    shortcutContentColor: Color,
    onClick: () -> Unit,
    onShortcutClick: (ResolvedLauncherShortcut) -> Unit,
) {
    val visibleShortcuts = shortcuts.take(MaxLargeTileShortcuts)
    val iconSize = shortcutCellIconSizeDp().dp
    val appDescription = tr("アプリ、${app.label}", "App, ${app.label}")
    Column(
        modifier = Modifier
            .fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
    ) {
        repeat(2) { row ->
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
            ) {
                repeat(2) { column ->
                    val index = row * 2 + column
                    val shortcut = visibleShortcuts.getOrNull(index - 1)
                    when {
                        index == 0 -> {
                            AppShortcutCell(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                surface = appCellSurface,
                                dividerColor = dividerColor,
                                contentColor = appContentColor,
                                iconSize = iconSize,
                                label = app.label,
                                description = appDescription,
                                actionLabel = tr("アプリを開く", "Open app"),
                                appId = favoriteId(app),
                                onClick = onClick,
                                icon = { fittedSize ->
                                    LauncherIcon(app = app, size = fittedSize)
                                },
                            )
                        }

                        shortcut != null -> {
                            AppShortcutCell(
                                modifier = Modifier.weight(1f).fillMaxHeight(),
                                surface = shortcutCellSurface,
                                dividerColor = dividerColor,
                                contentColor = shortcutContentColor,
                                iconSize = iconSize,
                                label = shortcut.label,
                                description = tr("ショートカット、${shortcut.label}", "Shortcut, ${shortcut.label}"),
                                actionLabel = tr("ショートカットを開く", "Open shortcut"),
                                onClick = { onShortcutClick(shortcut) },
                                icon = { fittedSize ->
                                    ShortcutIcon(
                                        shortcut = shortcut,
                                        fallback = app,
                                        size = fittedSize,
                                    )
                                },
                            )
                        }

                        else -> {
                            // A subdued visual placeholder communicates the fixed 2x2 layout
                            // without creating a misleading accessibility or touch target.
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight()
                                    .then(
                                        if (LocalLauncherGlass.current.enabled) {
                                            Modifier
                                        } else {
                                            Modifier
                                                .launcherBorder(1.dp, dividerColor)
                                                .background(emptyCellSurface)
                                        },
                                    ),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppShortcutCell(
    modifier: Modifier,
    surface: Color,
    dividerColor: Color,
    contentColor: Color,
    iconSize: Dp,
    label: String,
    description: String,
    actionLabel: String,
    appId: String? = null,
    onClick: () -> Unit,
    icon: @Composable (Dp) -> Unit,
) {
    val glassEnabled = LocalLauncherGlass.current.enabled
    Box(
        modifier = modifier
            .then(
                if (glassEnabled) {
                    Modifier
                } else {
                    Modifier
                        .launcherBorder(1.dp, dividerColor)
                        .background(surface)
                },
            )
            .clickable(
                role = Role.Button,
                onClick = onClick,
            )
            // clickable handles touch; this semantics action supplies a useful TalkBack verb
            // while keeping the cell itself (rather than its icon/text descendants) as one node.
            .semantics(mergeDescendants = true) {
                role = Role.Button
                contentDescription = description
                onClick(label = actionLabel) {
                    onClick()
                    true
                }
            }
            .padding(2.dp),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            val displaySizing = LocalAppDisplaySizing.current
            val showLabel = isAppLabelVisible(appId)
            val labelSize = displaySizing.labelSizeSp(10f).sp
            val labelHeight = if (showLabel) measuredAppLabelHeight(
                label, labelSize, maxWidth, 2, androidx.compose.material3.LocalTextStyle.current,
            ) else 0.dp
            val fittedSize = minOf(
                displaySizing.iconSizeDp(iconSize.value).dp,
                maxWidth,
                (maxHeight - labelHeight).coerceAtLeast(0.dp),
            )
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                icon(fittedSize)
                if (showLabel) {
                    Text(
                        text = label,
                        color = contentColor,
                        fontSize = labelSize,
                        lineHeight = labelSize * AppLabelLineHeightRatio,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        }
    }
}

@Composable
private fun ShortcutIcon(
    shortcut: ResolvedLauncherShortcut,
    fallback: LaunchableApp,
    size: Dp,
) {
    AndroidView(
        factory = { viewContext ->
            DynamicIconImageView(viewContext).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            }
        },
        update = { imageView -> imageView.bindApp(fallback, overrideIcon = shortcut.icon) },
        modifier = Modifier.size(size),
    )
}

@Composable
private fun LauncherIcon(app: LaunchableApp, size: Dp) {
    AndroidView(
        factory = { viewContext ->
            DynamicIconImageView(viewContext).apply {
                scaleType = ImageView.ScaleType.FIT_CENTER
                contentDescription = app.label
            }
        },
        update = { imageView -> imageView.bindApp(app) },
        modifier = Modifier.size(size),
    )
}

internal class AppDrawerGestureSignal {
    private val contaminated = AtomicBoolean(false)

    fun resetForNextGesture() {
        contaminated.set(false)
    }

    fun isContaminated(): Boolean = contaminated.get()

    fun markContaminated() {
        contaminated.set(true)
    }
}

@Composable
internal fun AppDrawer(
    posture: Posture,
    query: String,
    apps: List<LaunchableApp>,
    navigationBottomPadding: Dp = 0.dp,
    searchController: DrawerSearchController,
    allowSearchTargetPickerWhenInactive: Boolean,
    selectedPackage: String?,
    resetRequest: Int,
    searchFieldVisible: Boolean,
    searchFocusRequest: Int,
    onQueryChange: (String) -> Unit,
    onLongPressApp: (LaunchableApp) -> Unit,
    onOpenApp: (LaunchableApp) -> Unit,
    wideRevealKey: Int = 0,
    wideExitKey: Int = 0,
    onWideExitFinished: () -> Unit = {},
    /** Rightward swipe back to Home; null where the surfaces do not sit side by side. */
    onSwipeToHome: (() -> Unit)? = null,
) {
    val drawerGestureSignal = remember { AppDrawerGestureSignal() }
    val currentOnSwipeToHome = rememberUpdatedState(onSwipeToHome)
    val swipeToHome = if (onSwipeToHome != null) {
        Modifier.pointerInput(Unit) {
            val tracker = SurfaceSwipeTracker(SurfaceSwipeDistance.toPx())
            detectHorizontalDragGestures(
                onDragEnd = { if (tracker.release()) currentOnSwipeToHome.value?.invoke() },
                onDragCancel = tracker::reset,
            ) { _, dragAmount -> tracker.onDrag(dragAmount) }
        }
    } else {
        Modifier
    }
    val drawerGridState = rememberLazyGridState()
    val drawerFloat = rememberHomeFloatState(centersMoveWithScroll = true) {
        drawerGridState.isScrollInProgress
    }
    val drawerSearchState = searchController.state
    // Starts as already consumed, so a recreated drawer (for example after a posture change)
    // does not reopen the keyboard for a search button press that was handled earlier.
    var consumedSearchFocusRequest by remember { mutableIntStateOf(searchFocusRequest) }
    var appResultsExpanded by remember { mutableStateOf(false) }
    // Elapsed ms of the wide reveal. It rests at the end, where every tile is drawn normally; a
    // drawer recreated with an already used key (for example after a posture change) stays put.
    val wideReveal = remember { Animatable(DrawerRevealDurationMs) }
    var wideRevealFirstRow by remember { mutableIntStateOf(0) }
    val seenWideRevealKey = remember { intArrayOf(wideRevealKey) }
    val seenWideExitKey = remember { intArrayOf(wideExitKey) }
    var wideRevealExiting by remember { mutableStateOf(false) }
    // The heading and search follow the tiles from an exit until the reveal settles again, so
    // coming back mid-exit fades them back in instead of popping them to full.
    var wideRevealMovesChrome by remember { mutableStateOf(false) }
    val revealMotionEnabled = LocalLauncherGlassMotionEnabled.current
    var contactsVisibleCount by remember { mutableIntStateOf(5) }
    var filesVisibleCount by remember { mutableIntStateOf(5) }

    fun resetSearchPresentation() {
        appResultsExpanded = false
        contactsVisibleCount = 5
        filesVisibleCount = 5
    }

    DrawerSearchPickerEffects(
        controller = searchController,
        allowWhenInactive = allowSearchTargetPickerWhenInactive,
    )
    LaunchedEffect(query) {
        resetSearchPresentation()
        drawerGridState.scrollToItem(0)
    }
    LaunchedEffect(resetRequest) {
        if (resetRequest != 0) {
            resetSearchPresentation()
            drawerGridState.scrollToItem(0)
        }
    }
    val drawerGestureObserver = Modifier.pointerInput(drawerGestureSignal) {
        awaitEachGesture {
            drawerGestureSignal.resetForNextGesture()
            val down = awaitFirstDown(
                requireUnconsumed = false,
                pass = PointerEventPass.Initial,
            )
            var contaminated = false
            while (true) {
                val event = awaitPointerEvent(PointerEventPass.Initial)
                if (!contaminated && event.changes.any { it.id != down.id }) {
                    drawerGestureSignal.markContaminated()
                    contaminated = true
                }
                if (event.changes.none { it.pressed }) break
            }
        }
    }
    val drawerTopPadding = WindowInsets.safeDrawing
        .only(WindowInsetsSides.Top)
        .asPaddingValues()
        .calculateTopPadding()
    val columns = if (posture == Posture.INNER_LANDSCAPE) 6 else 4
    LaunchedEffect(wideRevealKey) {
        val requested = wideRevealKey != seenWideRevealKey[0]
        seenWideRevealKey[0] = wideRevealKey
        if (!requested || !revealMotionEnabled || posture != Posture.INNER_LANDSCAPE) return@LaunchedEffect
        // The header is the grid's first item; start the diagonals at the first visible app row.
        wideRevealFirstRow = (drawerGridState.firstVisibleItemIndex - 1).coerceAtLeast(0) / columns
        // Coming back during the exit turns the tiles around from where they are.
        if (!wideRevealExiting) wideReveal.snapTo(0f)
        wideReveal.animateTo(
            DrawerRevealDurationMs,
            tween((DrawerRevealDurationMs - wideReveal.value).roundToInt(), easing = LinearEasing),
        )
        wideRevealMovesChrome = false
    }
    // Leaving for Home plays the reveal backwards while the caller keeps this layer shown.
    LaunchedEffect(wideExitKey) {
        val requested = wideExitKey != seenWideExitKey[0]
        seenWideExitKey[0] = wideExitKey
        if (!requested) return@LaunchedEffect
        try {
            if (!revealMotionEnabled || posture != Posture.INNER_LANDSCAPE || query.isNotBlank()) {
                return@LaunchedEffect
            }
            wideRevealFirstRow = (drawerGridState.firstVisibleItemIndex - 1).coerceAtLeast(0) / columns
            wideRevealExiting = true
            wideRevealMovesChrome = true
            wideReveal.animateTo(
                0f,
                tween((wideReveal.value * DrawerExitTimeScale).roundToInt(), easing = LinearEasing),
            )
            // The layer is hidden now; rest at the end again so tiles draw normally next time.
            wideReveal.snapTo(DrawerRevealDurationMs)
            wideRevealMovesChrome = false
        } finally {
            wideRevealExiting = false
            onWideExitFinished()
        }
    }
    var drawerHeaderHeightPx by remember { mutableIntStateOf(0) }
    LauncherGlassSceneScope(
        enabled = true,
        geometryVersion = if (LocalLauncherGlass.current.enabled) {
            remember(drawerGridState) {
                GlassGeometrySignal {
                    drawerGridState.firstVisibleItemIndex to drawerGridState.firstVisibleItemScrollOffset
                }
            }
        } else {
            null
        },
    ) {
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = Modifier.fillMaxSize(),
    ) {
        // Keep the resting bar height as a minimum while reading animated IME insets in layout.
        val searchBottomInsets = WindowInsets.ime
            .union(WindowInsets.systemBars)
            .union(WindowInsets.displayCutout)
            .union(WindowInsets(bottom = navigationBottomPadding))
            .only(WindowInsetsSides.Bottom)
        val gridContentPadding = searchBottomInsets
            .add(WindowInsets(bottom = if (searchFieldVisible) 64.dp else 8.dp))
            .asPaddingValues()
        val drawerViewportHeight = maxHeight
        Box(Modifier.fillMaxSize().then(swipeToHome)) {
            LazyVerticalGrid(
                modifier = Modifier
                    .fillMaxSize()
                    .homeFloatViewport(drawerFloat)
                    .then(drawerGestureObserver),
                columns = GridCells.Fixed(columns),
                state = drawerGridState,
                contentPadding = gridContentPadding,
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp),
            ) {
                item(
                    key = "drawer-header",
                    span = { GridItemSpan(maxLineSpan) },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .onSizeChanged { size ->
                                if (drawerHeaderHeightPx != size.height) {
                                    drawerHeaderHeightPx = size.height
                                }
                            }
                            .then(
                                if (posture == Posture.INNER_LANDSCAPE) {
                                    // On the way out the heading leaves with the top-left tile.
                                    Modifier.graphicsLayer {
                                        alpha = if (wideRevealMovesChrome) {
                                            drawerRevealTileAlpha(drawerRevealTileProgress(0, wideReveal.value))
                                        } else {
                                            1f
                                        }
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                    ) {
                        // The inset is part of the first lazy item. It protects the header at scroll 0,
                        // then naturally scrolls away so the drawer can pass underneath the status bar.
                        Spacer(modifier = Modifier.height(drawerTopPadding))
                        if (posture == Posture.INNER_LANDSCAPE) {
                            WideSwitcherSpace(includeTopInset = false)
                        }
                        if (query.isBlank()) {
                            ModeHeading(
                                kicker = tr("アプリドロワー", "App drawer"),
                                title = tr("すべてのアプリ", "All apps"),
                                count = tr("${apps.size}件", "${apps.size}"),
                            )
                        } else {
                            DrawerSearchAppsHeading(
                                appCount = apps.size,
                                expanded = appResultsExpanded,
                                canExpand = apps.size > columns * 2,
                            )
                        }
                        // LazyVerticalGrid inserts its 3.dp arrangement between the header and the
                        // first app. Keep the old 4.dp grid content padding by supplying the remaining
                        // 1.dp here, avoiding an initial 3/4.dp shift in the search/header geometry.
                        Spacer(modifier = Modifier.height(1.dp))
                    }
                }
                val initialAppCount = columns * 2
                val visibleApps = if (query.isBlank() || appResultsExpanded) {
                    apps
                } else {
                    apps.take(initialAppCount)
                }
                if (visibleApps.isEmpty()) {
                    item(
                        key = "drawer-empty",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        EmptyPanel(
                            text = tr("一致するアプリはありません", "No matching apps"),
                            modifier = Modifier
                                .fillMaxWidth()
                                .layout { measurable, constraints ->
                                    val minHeight = if (query.isBlank()) {
                                        drawerViewportHeight.roundToPx() - drawerHeaderHeightPx -
                                            3.dp.roundToPx() -
                                            gridContentPadding.calculateBottomPadding().roundToPx()
                                    } else {
                                        96.dp.roundToPx()
                                    }
                                    val placeable = measurable.measure(
                                        constraints.copy(
                                            minHeight = minHeight.coerceIn(
                                                constraints.minHeight, constraints.maxHeight,
                                            ),
                                        ),
                                    )
                                    layout(placeable.width, placeable.height) { placeable.place(0, 0) }
                                },
                        )
                    }
                } else {
                    itemsIndexed(items = visibleApps, key = { _, app -> "drawer-${favoriteId(app)}" }) { appIndex, app ->
                        val swayId = "drawer-${favoriteId(app)}"
                        if (drawerFloat != null) {
                            DisposableEffect(drawerFloat, swayId) {
                                onDispose { drawerFloat.simulation.remove(swayId) }
                            }
                        }
                        Box(
                            modifier = (
                                if (drawerFloat != null) {
                                    // Drawer tiles report their live center in root coordinates (its board
                                    // origin stays at zero), measured outside their own float layer.
                                    Modifier
                                        .onGloballyPositioned { coordinates ->
                                            val center = coordinates.positionInRoot() + Offset(
                                                coordinates.size.width / 2f,
                                                coordinates.size.height / 2f,
                                            )
                                            drawerFloat.simulation.place(swayId, center.x, center.y)
                                        }
                                        .homeFloatOffset(drawerFloat, swayId, enabled = true)
                                } else {
                                    Modifier
                                }
                            ).then(
                                if (posture == Posture.INNER_LANDSCAPE) {
                                    // Read while drawing only, so the reveal never recomposes tiles.
                                    Modifier.graphicsLayer {
                                        val order = drawerRevealOrder(appIndex, columns, wideRevealFirstRow)
                                        val progress = drawerRevealTileProgress(order, wideReveal.value)
                                        val scale = drawerRevealTileScale(progress)
                                        scaleX = scale
                                        scaleY = scale
                                        alpha = drawerRevealTileAlpha(progress)
                                        // Fading each draw call avoids an offscreen buffer per tile.
                                        compositingStrategy = CompositingStrategy.ModulateAlpha
                                    }
                                } else {
                                    Modifier
                                },
                            ),
                            propagateMinConstraints = true,
                        ) {
                            AppTile(
                                app = app,
                                posture = posture,
                                selected = app.packageIdentity() == selectedPackage,
                                size = AppTileSize.SMALL,
                                accessibilityLabel = tr("アプリ、${app.label}", "App, ${app.label}"),
                                drawerGestureSignal = drawerGestureSignal,
                                onClick = { onOpenApp(app) },
                                onLongClick = { onLongPressApp(app) },
                            )
                        }
                    }
                }
                if (query.isNotBlank() && apps.size > initialAppCount) {
                    item(
                        key = "drawer-app-expansion",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        DrawerSearchExpansionAction(
                            expanded = appResultsExpanded,
                            onClick = { appResultsExpanded = !appResultsExpanded },
                        )
                    }
                }
                if (query.isNotBlank()) {
                    item(
                        key = "drawer-external-search",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        DrawerSearchExternalSection(onOpen = searchController::openExternal)
                    }
                    item(
                        key = "drawer-device-search",
                        span = { GridItemSpan(maxLineSpan) },
                    ) {
                        DrawerSearchDeviceSection(
                            state = drawerSearchState,
                            controller = searchController,
                            contactsVisibleCount = contactsVisibleCount,
                            filesVisibleCount = filesVisibleCount,
                            onShowMoreContacts = { contactsVisibleCount += 20 },
                            onCollapseContacts = { contactsVisibleCount = 5 },
                            onShowMoreFiles = { filesVisibleCount += 20 },
                            onCollapseFiles = { filesVisibleCount = 5 },
                        )
                    }
                }
            }
        }
        val motionEnabled = LocalLauncherGlassMotionEnabled.current
        AnimatedVisibility(
            visible = searchFieldVisible,
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .windowInsetsPadding(searchBottomInsets)
                .padding(bottom = 8.dp)
                .then(
                    if (posture == Posture.INNER_LANDSCAPE) {
                        // The wide list always shows search; on the way out it leaves first.
                        Modifier.graphicsLayer {
                            alpha = if (wideRevealMovesChrome) {
                                drawerRevealTileAlpha(drawerRevealTileProgress(DrawerRevealMaxOrder, wideReveal.value))
                            } else {
                                1f
                            }
                        }
                    } else {
                        Modifier
                    },
                ),
            enter = if (motionEnabled) fadeIn() + slideInVertically { it / 2 } else EnterTransition.None,
            exit = if (motionEnabled) fadeOut() + slideOutVertically { it / 2 } else ExitTransition.None,
        ) {
            BasicSearchField(
                query = query,
                requestFocus = searchFocusRequest != consumedSearchFocusRequest,
                onFocusRequested = { consumedSearchFocusRequest = searchFocusRequest },
                onQueryChange = onQueryChange,
            )
        }
    }
    }
}

@Composable
private fun BasicSearchField(
    query: String,
    requestFocus: Boolean,
    onFocusRequested: () -> Unit,
    onQueryChange: (String) -> Unit,
) {
    val keyboardController = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    LaunchedEffect(requestFocus) {
        if (!requestFocus) return@LaunchedEffect
        // Wait one frame so the field just made visible is attached before it takes focus.
        withFrameNanos { }
        if (runCatching { focusRequester.requestFocus() }.isSuccess) keyboardController?.show()
        onFocusRequested()
    }
    val glassEnabled = LocalLauncherGlass.current.enabled
    androidx.compose.foundation.text.BasicTextField(
        value = query,
        onValueChange = onQueryChange,
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
        keyboardActions = KeyboardActions(onSearch = { keyboardController?.hide() }),
        textStyle = androidx.compose.ui.text.TextStyle(
            color = FiiLDAInk,
            fontSize = 15.sp,
        ),
        cursorBrush = androidx.compose.ui.graphics.SolidColor(if (glassEnabled) FiiLDACyan else Color.Black),
        modifier = Modifier
            .fillMaxWidth()
            .height(48.dp)
            .focusRequester(focusRequester)
            .then(
                if (LocalLauncherGlass.current.enabled) {
                    Modifier.launcherGlassSearchControl(
                        fallbackColor = FiiLDADeep,
                        sceneEnabled = true,
                    )
                } else {
                    Modifier.launcherShapedSurface(
                        LauncherSearchControlShape,
                        FiiLDALineStrong,
                        FiiLDADeep,
                    )
                },
            )
            .padding(start = 10.dp),
        decorationBox = { innerTextField ->
            Row(
                modifier = Modifier
                    .fillMaxSize(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Filled.Search,
                    contentDescription = null,
                    tint = FiiLDACyan,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(modifier = Modifier.width(8.dp))
                Box(modifier = Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (query.isEmpty()) {
                        Text(
                            text = tr("アプリ・Web・端末内を検索", "Search apps, web, and device"),
                            color = FiiLDAQuiet,
                            fontSize = 14.sp,
                        )
                    }
                    innerTextField()
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { onQueryChange("") },
                        modifier = Modifier.size(48.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Filled.Close,
                            contentDescription = tr("検索文字を全消去", "Clear search"),
                            tint = FiiLDAQuiet,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                } else {
                    Spacer(modifier = Modifier.width(10.dp))
                }
            }
        },
    )
}

/**
 * Shared target-page control used by app and widget add dialogs. The page is deliberately
 * controlled by the caller so a selection can be captured synchronously with the item that was
 * clicked, including the asynchronous photo and platform-widget flows.
 */
