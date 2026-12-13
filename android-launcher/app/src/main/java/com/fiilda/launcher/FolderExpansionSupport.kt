package com.fiilda.launcher

import android.animation.ValueAnimator
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.OpenInFull
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.MutableState
import androidx.compose.runtime.State
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.changedToUpIgnoreConsumed
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import dev.glasslab.glass.GlassCapability
import dev.glasslab.glass.currentGlassCapability
import dev.glasslab.glass.glassScrollEdge

/** A transient folder presentation owned by the stable launcher root. */
internal data class FolderExpansionSession(
    val folder: HomeFolder,
    /** Retained for lifecycle identity and compatibility with the board's opening callback. */
    val sourceBounds: IntRect,
    /** Retained for lifecycle identity; the sheet itself is rooted in the full overlay host. */
    val overlayOrigin: IntOffset,
    val posture: Posture,
    val lifecycleRefreshToken: Int,
    val isOpen: Boolean = true,
)

/** Full-width, bottom anchored sheet geometry used by the renewed folder presentation. */
internal fun folderSheetTargetRect(
    viewport: IntSize,
    sheetHeight: Int,
): IntRect {
    val safeWidth = viewport.width.coerceAtLeast(1)
    val safeHeight = sheetHeight.coerceIn(1, viewport.height.coerceAtLeast(1))
    return IntRect(
        left = 0,
        top = viewport.height.coerceAtLeast(safeHeight) - safeHeight,
        right = safeWidth,
        bottom = viewport.height.coerceAtLeast(safeHeight),
    )
}

/** Moves one member in a transient drag order, returning null for an invalid target. */
internal fun moveFolderMember(
    order: List<String>,
    fromIndex: Int,
    toIndex: Int,
): List<String>? {
    if (fromIndex !in order.indices || toIndex !in order.indices || fromIndex == toIndex) return null
    return order.toMutableList().apply {
        add(toIndex, removeAt(fromIndex))
    }
}

private const val FolderSheetMaxWidthDp = 640
private const val FolderSheetMaxHeightFraction = 0.65f
private val FolderCloseSize = 42.dp
private val FolderHeaderGap = 10.dp
private val FolderSheetSpring = spring<Float>(
    dampingRatio = Spring.DampingRatioNoBouncy,
    stiffness = Spring.StiffnessMediumLow,
)

/**
 * Dismisses the sheet only for a fresh, stationary outside tap.
 *
 * The folder tile can compose this overlay while the opening gesture is still in progress. A
 * handler that waits for any pointer-up would then treat that opening gesture as an outside tap,
 * producing the intermittent open-then-immediately-close animation.
 */
private fun Modifier.folderExpansionScrim(
    touchSlopPx: Float,
    onDismiss: () -> Unit,
): Modifier = pointerInput(touchSlopPx, onDismiss) {
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Initial,
        )
        var moved = false
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Initial)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if ((change.position - down.position).getDistance() > touchSlopPx) {
                moved = true
            }
            change.consume()
            if (change.changedToUpIgnoreConsumed() || !change.pressed) {
                if (!moved) onDismiss()
                break
            }
        }
    }
}

/**
 * Dismiss the sheet on a deliberate downward pull. Leave consumed events to the scrollable grid.
 */
private fun Modifier.folderSheetDismissGesture(
    enabled: Boolean,
    touchSlopPx: Float,
    dismissThresholdPx: Float,
    dragOffset: MutableState<Float>,
    onDismiss: State<() -> Unit>,
): Modifier = pointerInput(enabled, touchSlopPx, dismissThresholdPx) {
    if (!enabled) return@pointerInput
    awaitEachGesture {
        val down = awaitFirstDown(
            requireUnconsumed = false,
            pass = PointerEventPass.Main,
        )
        var dragging = false
        var totalDragY = 0f
        while (true) {
            val event = awaitPointerEvent(PointerEventPass.Main)
            val change = event.changes.firstOrNull { it.id == down.id } ?: break
            if (change.changedToUpIgnoreConsumed() || !change.pressed) break

            val fromDown = change.position - down.position
            val delta = change.position - change.previousPosition
            if (!dragging) {
                val passedSlop = fromDown.getDistance() > touchSlopPx
                val isDownward = fromDown.y > 0f &&
                    fromDown.y >= kotlin.math.abs(fromDown.x)
                if (!change.isConsumed && passedSlop && isDownward) {
                    dragging = true
                    totalDragY = fromDown.y
                    change.consume()
                    dragOffset.value = totalDragY
                }
            } else {
                totalDragY = (totalDragY + delta.y).coerceAtLeast(0f)
                change.consume()
                dragOffset.value = totalDragY
            }
        }

        if (dragging) {
            if (totalDragY >= dismissThresholdPx) {
                onDismiss.value()
            } else {
                dragOffset.value = 0f
            }
        }
    }
}

/** Opening a folder exposes its apps. Folder management lives in the tile's long-press menu. */
@Composable
internal fun FolderExpansionOverlay(
    session: FolderExpansionSession,
    apps: List<LaunchableApp>,
    onOpenApp: (LaunchableApp) -> Unit,
    onLongPressApp: (LaunchableApp) -> Unit,
    onDismiss: () -> Unit,
    onFinishedClosing: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val progress = remember(session.folder.id) { Animatable(0f) }
    val target = if (session.isOpen) 1f else 0f
    LaunchedEffect(session.folder.id, target) {
        if (!ValueAnimator.areAnimatorsEnabled()) {
            progress.snapTo(target)
        } else {
            progress.animateTo(target, FolderSheetSpring, initialVelocity = progress.velocity)
        }
        if (target == 0f) onFinishedClosing()
    }

    val currentOnDismiss by rememberUpdatedState(onDismiss)
    val scrimAlpha = (progress.value * 0.58f).coerceIn(0f, 0.58f)
    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .zIndex(100f),
    ) {
        val density = LocalDensity.current
        val viewport = IntSize(
            width = with(density) { maxWidth.roundToPx().coerceAtLeast(1) },
            height = with(density) { maxHeight.roundToPx().coerceAtLeast(1) },
        )
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = scrimAlpha))
                .clearAndSetSemantics {}
                // A full-screen pointer shield is above every launcher surface, including the
                // bottom navigation bar. It consumes outside taps before they can reach Home.
                .folderExpansionScrim(
                    touchSlopPx = with(density) { 12.dp.toPx() },
                    onDismiss = { if (session.isOpen) currentOnDismiss() },
                ),
        )
        FolderSheetSurface(
            session = session,
            apps = apps,
            progress = progress.value,
            maxHeight = maxHeight * FolderSheetMaxHeightFraction,
            viewport = viewport,
            onOpenApp = onOpenApp,
            onLongPressApp = onLongPressApp,
            onDismiss = onDismiss,
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}

@Composable
private fun FolderSheetSurface(
    session: FolderExpansionSession,
    apps: List<LaunchableApp>,
    progress: Float,
    maxHeight: Dp,
    viewport: IntSize,
    onOpenApp: (LaunchableApp) -> Unit,
    onLongPressApp: (LaunchableApp) -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    val palette = LocalLauncherPalette.current
    val p = progress.coerceIn(0f, 1f)
    val density = LocalDensity.current
    val sheetDragOffset = remember(session.folder.id) { mutableStateOf(0f) }
    val dismissThresholdPx = with(density) { 96.dp.toPx() }
    var sheetHeightPx by remember(session.folder.id) { mutableStateOf(0) }
    val currentOnDismiss = rememberUpdatedState(onDismiss)
    BackHandler { if (session.isOpen) onDismiss() }

    val sheetRect = folderSheetTargetRect(viewport = viewport, sheetHeight = sheetHeightPx)
    // Keep the first unmeasured frame below the viewport. Without this guard a 0px measurement
    // is clamped to a 1px target and briefly draws the sheet at the bottom before layout reports
    // its real height.
    val translationY = if (sheetHeightPx <= 0) {
        viewport.height.toFloat()
    } else {
        (sheetRect.height * (1f - p)).coerceAtLeast(0f)
    }
    val glassGeometryVersion = "folder-${session.folder.id}-$translationY-${sheetDragOffset.value}"

    Box(
        modifier = modifier
            .widthIn(max = FolderSheetMaxWidthDp.dp)
            .fillMaxWidth()
            .heightIn(max = maxHeight)
            .onSizeChanged { sheetHeightPx = it.height }
            .folderSheetDismissGesture(
                enabled = session.isOpen,
                touchSlopPx = with(density) { 12.dp.toPx() },
                dismissThresholdPx = dismissThresholdPx,
                dragOffset = sheetDragOffset,
                onDismiss = currentOnDismiss,
            )
            .graphicsLayer {
                this.translationY = translationY + sheetDragOffset.value
            }
            .then(
                if (LocalLauncherGlass.current.enabled) {
                    Modifier.launcherGlassFolderSheet(
                        fallbackColor = palette.surface,
                        geometryVersion = glassGeometryVersion,
                    )
                } else {
                    Modifier.launcherShapedSurface(
                        LauncherFolderSheetShape,
                        palette.accent,
                        palette.surface,
                    )
                },
            )
            .semantics {
                paneTitle = session.folder.name
            },
    ) {
        CompositionLocalProvider(
            LocalLauncherGlassGeometryVersion provides glassGeometryVersion,
        ) {
            var headerHeight by remember(density) { mutableStateOf(FolderCloseSize + FolderHeaderGap) }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .windowInsetsPadding(
                        WindowInsets.systemBars
                            .union(WindowInsets.displayCutout)
                            .only(WindowInsetsSides.Horizontal + WindowInsetsSides.Bottom),
                    )
                    .padding(horizontal = 18.dp, vertical = 12.dp),
            ) {
                FolderMemberGrid(
                    apps = apps,
                    posture = session.posture,
                    onOpenApp = onOpenApp,
                    onLongPressApp = onLongPressApp,
                    headerHeight = headerHeight,
                )
                FolderSheetHeader(
                    title = session.folder.name,
                    palette = palette,
                    onDismiss = onDismiss,
                    modifier = Modifier.onSizeChanged {
                        headerHeight = with(density) { it.height.toDp() }
                    },
                )
            }
        }
    }
}

@Composable
private fun FolderSheetHeader(
    title: String,
    palette: LauncherPalette,
    onDismiss: () -> Unit,
    modifier: Modifier,
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            // Win hit testing over obscured apps without taking the sheet's pull-down gesture.
            .pointerInput(Unit) { awaitEachGesture { awaitFirstDown(requireUnconsumed = false) } }
            .padding(bottom = FolderHeaderGap)
            .semantics { paneTitle = title },
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(
            text = title,
            color = palette.ink,
            fontSize = 18.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Box(
            modifier = Modifier
                .size(FolderCloseSize)
                .clickable(role = Role.Button, onClick = onDismiss)
                .semantics {
                    role = Role.Button
                    contentDescription = tr("閉じる", "Close")
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(Icons.Filled.Close, contentDescription = null, tint = palette.accent)
        }
    }
}

@Composable
internal fun FolderMemberGrid(
    apps: List<LaunchableApp>,
    posture: Posture,
    onOpenApp: (LaunchableApp) -> Unit = {},
    onLongPressApp: (LaunchableApp) -> Unit = {},
    onRemoveApp: ((LaunchableApp) -> Boolean)? = null,
    onReorder: ((List<String>) -> Boolean)? = null,
    headerHeight: Dp = 0.dp,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    val gridState = rememberLazyGridState()
    val glass = LocalLauncherGlass.current.style?.takeIf {
        headerHeight > 0.dp && !it.reduceTransparency && !it.highContrast &&
            currentGlassCapability() != GlassCapability.TINT_ONLY
    }
    val inset = if (glass != null) headerHeight else 0.dp
    val editable = onReorder != null && onRemoveApp != null
    val memberIds = remember(apps, editable) { if (editable) apps.map(::favoriteId) else emptyList() }
    // Drag handlers read this state directly so a fast release commits the most recent move.
    var workingOrder by remember(memberIds) { mutableStateOf(memberIds) }
    val orderedApps = remember(apps, memberIds, workingOrder) {
        if (workingOrder == memberIds) {
            apps
        } else {
            val byId = apps.associateBy(::favoriteId)
            workingOrder.mapNotNull(byId::get)
        }
    }
    val currentOnReorder by rememberUpdatedState(onReorder)
    var draggingId by remember { mutableStateOf<String?>(null) }
    var dragOffset by remember { mutableStateOf(Offset.Zero) }

    LazyVerticalGrid(
        state = gridState,
        columns = GridCells.Fixed(3),
        contentPadding = PaddingValues(top = inset),
        modifier = modifier
            .fillMaxWidth()
            .padding(top = headerHeight - inset)
            .heightIn(max = 430.dp + inset)
            .clipToBounds()
            .then(
                if (glass != null) {
                    Modifier.glassScrollEdge(glass, headerHeight) { gridState.canScrollBackward }
                } else Modifier,
            ),
        horizontalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
        verticalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
    ) {
        items(
            items = orderedApps,
            key = ::favoriteId,
        ) { app ->
            val id = favoriteId(app)
            val isDragging = draggingId == id
            val accessibilityReorderActions = if (editable) {
                listOf(
                    CustomAccessibilityAction(tr("前へ移動", "Move earlier")) {
                        val base = workingOrder
                        val fromIndex = base.indexOf(id)
                        val updated = moveFolderMember(base, fromIndex, fromIndex - 1)
                        if (updated == null || currentOnReorder?.invoke(updated) != true) {
                            false
                        } else {
                            workingOrder = updated
                            true
                        }
                    },
                    CustomAccessibilityAction(tr("次へ移動", "Move later")) {
                        val base = workingOrder
                        val fromIndex = base.indexOf(id)
                        val updated = moveFolderMember(base, fromIndex, fromIndex + 1)
                        if (updated == null || currentOnReorder?.invoke(updated) != true) {
                            false
                        } else {
                            workingOrder = updated
                            true
                        }
                    },
                )
            } else {
                emptyList()
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .graphicsLayer {
                        alpha = if (isDragging) 0.76f else 1f
                        if (isDragging) {
                            translationX = dragOffset.x
                            translationY = dragOffset.y
                        }
                    },
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                BoxWithConstraints(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(86.dp)
                        .then(
                            if (editable) {
                                Modifier.pointerInput(id, memberIds) {
                                    var dragStartOrder = emptyList<String>()
                                    detectDragGesturesAfterLongPress(
                                        onDragStart = {
                                            draggingId = id
                                            dragOffset = Offset.Zero
                                            dragStartOrder = workingOrder
                                        },
                                        onDragCancel = {
                                            // Disposing the grid can cancel several cells. Only the owner rolls back.
                                            if (draggingId == id) {
                                                draggingId = null
                                                dragOffset = Offset.Zero
                                                workingOrder = dragStartOrder
                                            }
                                        },
                                        onDragEnd = {
                                            if (draggingId == id) {
                                                draggingId = null
                                                dragOffset = Offset.Zero
                                                val finalOrder = workingOrder
                                                if (finalOrder != dragStartOrder && currentOnReorder?.invoke(finalOrder) != true) {
                                                    workingOrder = dragStartOrder
                                                }
                                            }
                                        },
                                        onDrag = { change, amount ->
                                            change.consume()
                                            dragOffset += amount
                                            val draggedInfo = gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { it.key == id }
                                                ?: return@detectDragGesturesAfterLongPress
                                            val center = Offset(
                                                draggedInfo.offset.x + draggedInfo.size.width / 2f + dragOffset.x,
                                                draggedInfo.offset.y + draggedInfo.size.height / 2f + dragOffset.y,
                                            )
                                            val target = gridState.layoutInfo.visibleItemsInfo
                                                .firstOrNull { info ->
                                                    info.key != id &&
                                                        center.x in info.offset.x.toFloat()..(info.offset.x + info.size.width).toFloat() &&
                                                        center.y in info.offset.y.toFloat()..(info.offset.y + info.size.height).toFloat()
                                                }
                                            val targetIndex = target?.index
                                                ?: return@detectDragGesturesAfterLongPress
                                            val sourceIndex = workingOrder.indexOf(id)
                                            val nextOrder = moveFolderMember(
                                                order = workingOrder,
                                                fromIndex = sourceIndex,
                                                toIndex = targetIndex,
                                            ) ?: return@detectDragGesturesAfterLongPress
                                            workingOrder = nextOrder
                                            dragOffset = Offset.Zero
                                        },
                                    )
                                }
                            } else {
                                Modifier.combinedClickable(
                                    role = Role.Button,
                                    onClick = { onOpenApp(app) },
                                    onLongClickLabel = tr("アプリ操作", "App actions"),
                                    onLongClick = { onLongPressApp(app) },
                                )
                            },
                        )
                        .semantics {
                            contentDescription = if (editable) {
                                tr("${app.label}、長押しで並べ替え", "${app.label}, long press to reorder")
                            } else {
                                tr("アプリ、${app.label}", "App, ${app.label}")
                            }
                            role = Role.Button
                            if (accessibilityReorderActions.isNotEmpty()) {
                                customActions = accessibilityReorderActions
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    FolderAppIcon(
                        app,
                        minOf(LocalAppDisplaySizing.current.iconSizeDp(shortcutCellIconSizeDp().toFloat()).dp, maxWidth, maxHeight),
                    )
                    if (editable) {
                        Icon(
                            imageVector = Icons.Filled.DragHandle,
                            contentDescription = null,
                            tint = palette.accent,
                            modifier = Modifier
                                .align(Alignment.TopEnd)
                                .size(18.dp),
                        )
                    }
                }
                if (editable || isAppLabelVisible(id)) {
                    val labelSize = LocalAppDisplaySizing.current.labelSizeSp(homeAppTileLabelFontSizeSp(posture).toFloat()).sp
                    Text(
                        text = app.label,
                        color = palette.ink,
                        fontSize = labelSize,
                        lineHeight = labelSize * AppLabelLineHeightRatio,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(horizontal = 2.dp),
                    )
                }
                if (editable) {
                    Box(
                        modifier = Modifier
                            .padding(top = 2.dp)
                            .clickable(role = Role.Button) {
                                if (onRemoveApp?.invoke(app) == true) {
                                    workingOrder = workingOrder.filterNot { it == id }
                                }
                            }
                            .semantics {
                                role = Role.Button
                                contentDescription = tr("${app.label}をホームへ戻す", "Move ${app.label} back to Home")
                            },
                    ) {
                        Text(tr("ホームへ", "To Home"), color = palette.accent, fontSize = 10.sp)
                    }
                }
            }
        }
    }
}

@Composable
internal fun FolderAddGrid(
    apps: List<LaunchableApp>,
    posture: Posture,
    selectedIds: Set<String>,
    onToggle: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalLauncherPalette.current
    LazyVerticalGrid(
        columns = GridCells.Fixed(3),
        modifier = modifier
            .fillMaxWidth()
            .heightIn(min = 0.dp, max = 430.dp),
        horizontalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
        verticalArrangement = Arrangement.spacedBy(HomeGridGapDp.dp),
    ) {
        items(apps, key = ::favoriteId) { app ->
            val id = favoriteId(app)
            val selected = id in selectedIds
            BoxWithConstraints(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(102.dp)
                    .clickable(role = Role.Checkbox) { onToggle(id) }
                    .semantics {
                        role = Role.Checkbox
                        contentDescription = if (selected) {
                            tr("${app.label}、選択中", "${app.label}, selected")
                        } else {
                            app.label
                        }
                    },
                contentAlignment = Alignment.Center,
            ) {
                val displaySizing = LocalAppDisplaySizing.current
                val labelSize = displaySizing.labelSizeSp(homeAppTileLabelFontSizeSp(posture).toFloat()).sp
                val labelHeight = measuredAppLabelHeight(
                    app.label, labelSize, maxWidth, 1, androidx.compose.material3.LocalTextStyle.current,
                )
                val iconSize = minOf(
                    displaySizing.iconSizeDp(shortcutCellIconSizeDp().toFloat()).dp,
                    maxWidth,
                    (maxHeight - labelHeight).coerceAtLeast(0.dp),
                )
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(contentAlignment = Alignment.TopEnd) {
                        FolderAppIcon(app, iconSize)
                        if (selected) {
                            Icon(
                                imageVector = Icons.Filled.Check,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                    Text(
                        text = app.label,
                        color = palette.ink,
                        fontSize = labelSize,
                        lineHeight = labelSize * AppLabelLineHeightRatio,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

@Composable
internal fun FolderTile(
    folder: HomeFolder,
    apps: List<LaunchableApp>,
    directLaunchEnabled: Boolean,
    onOpenApp: (LaunchableApp) -> Unit,
    onOpenFolder: () -> Unit,
) {
    val palette = LocalLauncherPalette.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .then(
                if (LocalLauncherGlass.current.enabled) {
                    Modifier.launcherGlassTile(fallbackColor = palette.surface)
                } else {
                    // The folder outline is intentionally drawn in every non-Glass theme.
                    Modifier
                        .clip(LauncherTileShape)
                        .background(palette.surface, LauncherTileShape)
                        .border(1.dp, palette.accent, LauncherTileShape)
                },
            ),
    ) {
        val sizing = LocalAppDisplaySizing.current
        Column(
            Modifier.fillMaxSize().clip(LauncherTileShape).launcherGlassContributor(),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            BoxWithConstraints(Modifier.weight(1f).fillMaxWidth()) {
                if (folder.coverId != null) {
                    FolderCover(folder.coverId, Modifier.fillMaxSize())
                } else {
                    val standardIconSize = (maxWidth / 3f * 0.66f).coerceIn(12.dp, 34.dp)
                    FolderTileGrid(
                        folder = folder,
                        apps = apps,
                        directLaunchEnabled = directLaunchEnabled,
                        onOpenApp = onOpenApp,
                        onOpenFolder = onOpenFolder,
                        iconSize = minOf(
                            sizing.iconSizeDp(standardIconSize.value).dp,
                            ((maxWidth - 10.dp) / 3f).coerceAtLeast(0.dp),
                            ((maxHeight - 10.dp) / 3f).coerceAtLeast(0.dp),
                        ),
                        modifier = Modifier.fillMaxSize().padding(3.dp),
                    )
                }
            }
            if (folder.showLabel) {
                val size = sizing.labelSizeSp(10f).sp
                Text(
                    text = folder.name,
                    color = palette.ink,
                    fontSize = size,
                    lineHeight = size * AppLabelLineHeightRatio,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                )
            }
        }
    }
}

@Composable
private fun FolderTileGrid(
    folder: HomeFolder,
    apps: List<LaunchableApp>,
    directLaunchEnabled: Boolean,
    onOpenApp: (LaunchableApp) -> Unit,
    onOpenFolder: () -> Unit,
    iconSize: Dp,
    modifier: Modifier,
) {
    val palette = LocalLauncherPalette.current
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        repeat(3) { row ->
            Row(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                repeat(3) { column ->
                    val index = row * 3 + column
                    val app = apps.getOrNull(index)
                    val expandCell = folder.size == HomeFolderSize.LARGE && index == 8
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxSize()
                            .then(
                                if (expandCell) {
                                    Modifier
                                        .clickable(role = Role.Button) { onOpenFolder() }
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = tr("${folder.name}を開く", "Open ${folder.name}")
                                        }
                                } else if (directLaunchEnabled && app != null) {
                                    Modifier
                                        .clickable(role = Role.Button) { onOpenApp(app) }
                                        .semantics {
                                            role = Role.Button
                                            contentDescription = tr("アプリ、${app.label}", "App, ${app.label}")
                                        }
                                } else {
                                    Modifier
                                },
                            ),
                        contentAlignment = Alignment.Center,
                    ) {
                        when {
                            expandCell -> Icon(
                                imageVector = Icons.Filled.OpenInFull,
                                contentDescription = null,
                                tint = palette.accent,
                                modifier = Modifier.size(iconSize),
                            )
                            app != null -> FolderAppIcon(app, iconSize)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }
}
