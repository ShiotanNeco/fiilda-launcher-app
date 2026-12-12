package com.fiilda.launcher

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import kotlin.math.roundToInt

internal class HomePageActions(
    val pages: HomePages,
    val mainPage: Int,
    val saving: Boolean,
    val add: ((Int?) -> Unit) -> Unit,
    val remove: (Int, (Int?) -> Unit) -> Unit,
    val move: (HomePageMove, () -> Unit) -> Unit,
    val setMain: (Int) -> Unit,
)

private val PageWidth = 104.dp
private val PageGap = 8.dp

@Composable
internal fun SetMainHomeButton(page: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Text(
            tr("ホーム${page + 1}をメインにする", "Set Home ${page + 1} as main"),
            color = actionMenuColors().ink,
        )
    }
}

private data class PageDrag(
    val page: Int,
    val startScroll: Int,
    val startX: Float,
    val distance: Float = 0f,
) {
    fun offset(scroll: Int) = distance + scroll - startScroll

    fun move(scroll: Int, stride: Int, count: Int): HomePageMove {
        val to = (page + offset(scroll) / stride).roundToInt().coerceIn(0, count - 1)
        return HomePageMove(page, to)
    }
}

@Composable
internal fun HomePageTargetSelector(
    selectedHomePage: Int,
    pageActions: HomePageActions,
    onHomePageSelected: (Int) -> Unit,
    label: String? = null,
    modifier: Modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 12.dp, bottom = 4.dp),
) {
    val colors = actionMenuColors()
    val count = pageActions.pages.count
    val selected = selectedHomePage.coerceIn(0, count - 1)
    val canMove = !LocalHomeLayoutLocked.current && !pageActions.saving && count > 1
    val onMove by rememberUpdatedState<(HomePageMove) -> Unit> { move ->
        if (canMove && move.from != move.to) {
            pageActions.move(move) { onHomePageSelected(move.remap(selected)) }
        }
    }

    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        // The Home menu has Add and Set main actions of its own.
        if (label != null) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(label, color = colors.muted, style = MaterialTheme.typography.labelLarge, modifier = Modifier.weight(1f))
                if (selected != pageActions.mainPage) {
                    SetMainHomeButton(selected) { pageActions.setMain(selected) }
                }
                IconButton(onClick = { pageActions.add { added -> if (added != null) onHomePageSelected(added) } }) {
                    Icon(Icons.Filled.Add, contentDescription = tr("ホーム画面を追加", "Add Home page"), tint = colors.ink)
                }
            }
        }
        val scroll = rememberScrollState()
        val stride = with(LocalDensity.current) { PageWidth.roundToPx() + PageGap.roundToPx() }
        val direction = if (LocalLayoutDirection.current == LayoutDirection.Rtl) -1 else 1
        val haptics = LocalHapticFeedback.current
        var drag by remember(count, canMove, stride, direction) { mutableStateOf<PageDrag?>(null) }
        LaunchedEffect(selected, count, stride) {
            val center = selected * stride - (scroll.viewportSize - stride) / 2
            scroll.animateScrollTo(center.coerceAtLeast(0))
        }
        // Keep the grabbed page under the finger as the list scrolls at either edge.
        LaunchedEffect(drag?.page) {
            if (drag == null) return@LaunchedEffect
            var previous = withFrameNanos { it }
            while (true) {
                val now = withFrameNanos { it }
                val active = drag ?: break
                val x = active.startX + active.distance
                val edge = stride * 0.32f
                val speed = when {
                    active.distance < -edge && x < edge -> -1
                    active.distance > edge && x > scroll.viewportSize - edge -> 1
                    else -> 0
                }
                if (speed != 0) scroll.scrollBy(speed * stride * 3f * ((now - previous) / 1e9f))
                previous = now
            }
        }
        val preview = drag?.move(scroll.value, stride, count)
        Row(
            modifier = Modifier.fillMaxWidth().horizontalScroll(scroll).selectableGroup(),
            horizontalArrangement = Arrangement.spacedBy(PageGap),
        ) {
            repeat(count) { page ->
                val grabbed = drag?.page == page
                val chosen = selected == page
                val shift = if (preview == null || grabbed) 0 else preview.remap(page) - page
                val translation by animateFloatAsState(
                    shift * stride.toFloat(),
                    animationSpec = if (drag == null || !LocalLauncherGlassMotionEnabled.current) snap() else spring(),
                    label = "page shift",
                )
                val name = tr("ホーム${page + 1}", "Home ${page + 1}")
                val itemCount = pageActions.pages[page].size
                val items = tr("${itemCount}件", if (itemCount == 1) "1 item" else "$itemCount items")
                val detail = if (page == pageActions.mainPage) tr("メイン · $items", "Main · $items") else items
                // Keep the gesture on a fixed slot. Only its content moves during the preview.
                Box(
                    Modifier.width(PageWidth).zIndex(if (grabbed) 1f else 0f)
                        .pointerInput(count, canMove, stride, direction) {
                            if (!canMove) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { point ->
                                    val localX = if (direction > 0) point.x else size.width - point.x
                                    drag = PageDrag(page, scroll.value, page * stride + localX - scroll.value)
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    drag = drag?.let { it.copy(distance = it.distance + direction * amount.x) }
                                },
                                onDragEnd = {
                                    drag?.move(scroll.value, stride, count)?.let(onMove)
                                    drag = null
                                },
                                onDragCancel = { drag = null },
                            )
                        },
                ) {
                    Column(
                        horizontalAlignment = Alignment.CenterHorizontally,
                        modifier = Modifier.fillMaxWidth()
                            .graphicsLayer {
                                translationX = direction * (if (grabbed) drag?.offset(scroll.value) ?: 0f else translation)
                                scaleX = if (grabbed) 1.05f else 1f
                                scaleY = scaleX
                            }
                            .clip(LauncherTileShape)
                            .background(if (grabbed) colors.group else Color.Transparent)
                            .background(colors.selected.copy(alpha = if (grabbed) 0.26f else if (chosen) 0.14f else 0f))
                            .border(
                                if (grabbed || chosen) 2.dp else 1.dp,
                                if (grabbed || chosen) colors.selected else colors.outline,
                                LauncherTileShape,
                            )
                            .selectable(selected = chosen, role = Role.RadioButton, onClick = {
                                if (drag == null) onHomePageSelected(page)
                            })
                            .semantics(mergeDescendants = true) {
                                contentDescription = if (label == null) name else tr("$label、$name", "$label, $name")
                                if (canMove) customActions = buildList {
                                    if (page > 0) add(CustomAccessibilityAction(tr("前へ移動", "Move earlier")) {
                                        onMove(HomePageMove(page, page - 1))
                                        true
                                    })
                                    if (page < count - 1) add(CustomAccessibilityAction(tr("後ろへ移動", "Move later")) {
                                        onMove(HomePageMove(page, page + 1))
                                        true
                                    })
                                }
                            }
                            .padding(vertical = 8.dp),
                    ) {
                        Text(name, color = colors.ink, style = MaterialTheme.typography.labelLarge)
                        Text(detail, color = colors.muted, style = MaterialTheme.typography.labelSmall)
                    }
                }
            }
        }
        if (canMove) {
            Text(
                tr("長押しして左右にドラッグすると並べ替えられます", "Touch and hold a page, then drag to reorder"),
                color = colors.muted,
                style = MaterialTheme.typography.bodySmall,
            )
        }
    }
}
