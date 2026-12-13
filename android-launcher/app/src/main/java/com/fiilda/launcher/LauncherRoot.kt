package com.fiilda.launcher

import android.os.Build
import androidx.compose.runtime.derivedStateOf
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.runtime.State
import dev.glasslab.glass.GlassGeometrySignal
import android.appwidget.AppWidgetHost
import android.appwidget.AppWidgetManager
import android.content.Context
import android.content.Intent
import android.content.pm.LauncherApps
import android.content.pm.PackageManager
import android.provider.Settings
import android.view.HapticFeedbackConstants
import android.widget.Toast
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntOffsetAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Link
import androidx.compose.material.icons.outlined.Widgets
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.blur
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import kotlinx.coroutines.launch
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.time.LocalDateTime
import kotlin.math.roundToInt
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect

/** State coordinator and top level navigation for the launcher surfaces. */

private val LauncherPageSaver = Saver<LauncherPage, String>(
    save = { launcherPageToken(it) },
    restore = { launcherPageFromToken(it) },
)

private val LauncherDestinationSaver = Saver<LauncherDestination, String>(
    save = { it.name },
    restore = { raw ->
        runCatching { LauncherDestination.valueOf(raw) }
            .getOrDefault(LauncherDestination.HOME)
    },
)

private val StartCanvasScrollPositionSaver = Saver<StartCanvasScrollPosition, List<Int>>(
    save = { listOf(it.itemIndex.coerceAtLeast(0), it.itemOffsetPx.coerceAtLeast(0)) },
    restore = { raw ->
        if (raw.size != 2) {
            StartCanvasScrollPosition(0, 0)
        } else {
            StartCanvasScrollPosition(
                itemIndex = raw[0].coerceAtLeast(0),
                itemOffsetPx = raw[1].coerceAtLeast(0),
            )
        }
    },
)

/**
 * Shields a hidden surface's full shell from pointer and accessibility interaction. The shield
 * is only installed on hidden layers and consumes at Initial so no child pager/search gesture can
 * win through an uncovered part of the visible layer.
 */
private fun Modifier.hiddenSurfaceInteractionShield(): Modifier =
    this
        .zIndex(1f)
        .clearAndSetSemantics {}
        .pointerInput(Unit) {
            awaitEachGesture {
                while (true) {
                    val event = awaitPointerEvent(PointerEventPass.Initial)
                    event.changes.forEach { it.consume() }
                    if (event.changes.none { it.pressed }) break
                }
            }
        }

/**
 * Applies surface opacity and the wide reveal while keeping the interaction shell intact. The
 * values are read while drawing, so the transition does not recompose the surface every frame.
 */
private fun Modifier.launcherSurfaceVisual(
    enabled: Boolean,
    alpha: () -> Float,
    scale: () -> Float,
    blurRadiusDp: () -> Float,
): Modifier {
    if (!enabled) return this
    // A blurred layer is clipped to its bounds, so widen it over the side margins that Home and
    // the drawer draw into; otherwise their outer tiles would only appear once the blur ends.
    return this.extendIntoSideMargin().graphicsLayer {
        val currentAlpha = alpha()
        this.alpha = currentAlpha
        val currentScale = scale()
        scaleX = currentScale
        scaleY = currentScale
        transformOrigin = TransformOrigin.Center
        // Compose ignores RenderEffect blur on API < 31; no effect at zero keeps the settled
        // surface free of an extra offscreen layer.
        val radius = blurRadiusDp().dp.toPx()
        val blur = currentAlpha > 0f && radius > 0f && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
        renderEffect = if (blur) BlurEffect(radius, radius, TileMode.Clamp) else null
        clip = blur
    }.padding(horizontal = LauncherHorizontalMargin)
}

/** Animated surface values, read through [State] so only drawing observes each frame. */
private class LauncherSurfaceAnimationStates(
    val homeAlpha: State<Float>,
    val homeScale: State<Float>,
    val homeBlurRadiusDp: State<Float>,
    val drawerAlpha: State<Float>,
    val drawerScale: State<Float>,
    val drawerBlurRadiusDp: State<Float>,
)

@Composable
internal fun FiiLDALauncher(
    appWidgetHost: AppWidgetHost,
    appWidgetManager: AppWidgetManager,
    onPickExternalWidget: (WidgetPickerProvider, Int) -> Unit,
    onWidgetResultListener: (WidgetResultListener?) -> Unit,
    onAppLaunchFailure: () -> Unit,
    lifecycleRefreshToken: Int,
    onboardingVisible: Boolean,
    appCatalogRefreshToken: Int = 0,
    homeIntentRequest: Int = 0,
) {
    val context = LocalContext.current
    val separateWideHomeOrder = LocalSeparateWideHomeOrder.current
    // Reorder gestures may finish after a settings recomposition. Read the latest mode at the
    // commit boundary instead of relying on the lambda's creation-time capture.
    val currentSeparateWideHomeOrder = rememberUpdatedState(separateWideHomeOrder)
    val configuration = LocalConfiguration.current
    val currentPosture = launcherPostureForWindow(
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp,
    )
    var installedApps by remember { mutableStateOf(emptyList<LaunchableApp>()) }
    var favoriteIds by remember { mutableStateOf(emptyList<String>()) }
    var appTileSizes by remember { mutableStateOf(emptyMap<String, AppTileSize>()) }
    var wideAppTileSizes by remember { mutableStateOf(emptyMap<String, AppTileSize>()) }
    var appTileContentModes by remember { mutableStateOf(emptyMap<String, AppTileContentMode>()) }
    var widgetSizeOverrides by remember { mutableStateOf(emptyMap<String, WidgetSizeChoice>()) }
    var wideWidgetSizeOverrides by remember { mutableStateOf(emptyMap<String, WidgetSizeChoice>()) }
    var externalWidgets by remember { mutableStateOf(emptyList<LauncherWidgetDescriptor>()) }
    var pinnedShortcuts by remember { mutableStateOf(emptyList<ResolvedPinnedShortcut>()) }
    var webLinks by remember { mutableStateOf(readWebLinks(context)) }
    var webLinkEditor by remember { mutableStateOf<WebLinkEditorRequest?>(null) }
    var homeFolders by remember { mutableStateOf(emptyList<HomeFolder>()) }
    var folderExpansionSession by remember { mutableStateOf<FolderExpansionSession?>(null) }
    // Give the pager its real bounds before the asynchronous catalog load, including empty pages.
    var homePages by remember {
        val count = storedHomePageCount(readHomeLayoutRaw(context)) ?: DefaultHomePageCount
        mutableStateOf(HomePages(List(count) { emptyList() }))
    }
    // v4 keeps an independent wide order and a narrow order represented by HomePages. The latter
    // remains the pager-friendly projection and compatibility mirror.
    var wideHomeOrder by remember { mutableStateOf(emptyList<String>()) }
    // Keep the v4 record as the single in-memory source of truth. HomePages is only its narrow
    // projection; rebuilding a layout from that projection would lose an interleaved global
    // narrow order such as page0=[a,c], page1=[b], narrowOrder=[b,a,c].
    var committedHomeLayout by remember { mutableStateOf(HomeLayout.empty()) }
    // The last committed order is intentionally separate from the live drag preview so a cancel
    // after a posture change or app-area drop can restore the persisted snapshot exactly.
    var persistedWideHomeOrder by remember { mutableStateOf(emptyList<String>()) }
    var autoAddInstalledAppsSince by remember { mutableStateOf(readAutoAddInstalledAppsSince(context)) }
    val homeLayoutLocked = LocalHomeLayoutLocked.current
    var autoAddSettingPending by remember { mutableStateOf(false) }
    var mainHomePage by remember { mutableIntStateOf(readMainHomePage(context).coerceIn(0, homePages.count - 1)) }
    var selectedHomePage by rememberSaveable { mutableIntStateOf(mainHomePage) }
    var navigationBarHeightPx by remember { mutableIntStateOf(0) }
    // Narrow page ownership to restore when the wide canvas returns to a pager posture. This is
    // captured when entering the wide posture and never inferred from the global wide order.
    var wideHomeOwnerPage by rememberSaveable { mutableIntStateOf(selectedHomePage) }
    var wideCanvasAnchor by rememberSaveable(stateSaver = LauncherDestinationSaver) {
        mutableStateOf(LauncherDestination.HOME)
    }
    var wideCanvasLastHomePosition by rememberSaveable(stateSaver = StartCanvasScrollPositionSaver) {
        mutableStateOf(StartCanvasScrollPosition(itemIndex = 0, itemOffsetPx = 0))
    }
    var photoUris by remember { mutableStateOf(emptyMap<String, String>()) }
    var photoVideoMutes by remember { mutableStateOf(emptyMap<String, Boolean>()) }
    var photoSelectionAddsWidget by rememberSaveable { mutableStateOf(false) }
    var photoSelectionHomePage by rememberSaveable { mutableIntStateOf(0) }
    var photoSelectionWidgetId by rememberSaveable { mutableStateOf<String?>(null) }
    var photoPreviewWidgetId by remember { mutableStateOf<String?>(null) }
    // Drag reordering is preview-only until the finger is released successfully.
    var homePreviewPage by remember { mutableStateOf<Int?>(null) }
    var homePreviewOrder by remember { mutableStateOf<List<String>?>(null) }
    // A wide drag in shared mode previews against the narrow order without overwriting the
    // preserved independent wide snapshot until the drop is committed.
    var homePreviewWideOrder by remember { mutableStateOf<List<String>?>(null) }
    var page by rememberSaveable(stateSaver = LauncherPageSaver) {
        mutableStateOf(LauncherPage.HOME)
    }
    // Bumped each time the wide posture switches to the app list, so its tiles pop in.
    var wideDrawerRevealKey by remember { mutableIntStateOf(0) }
    // Bumped when the wide app list switches to Home; the list stays shown until its tiles leave.
    var wideDrawerExitKey by remember { mutableIntStateOf(0) }
    var wideDrawerExiting by remember { mutableStateOf(false) }
    // Home's tiles pop in from the opposite corner while the app list's tiles leave.
    val wideHomeReveal = remember { WideHomeReveal() }
    LaunchedEffect(wideDrawerExitKey) {
        if (wideDrawerExitKey == 0) return@LaunchedEffect
        wideHomeReveal.elapsed.snapTo(0f)
        wideHomeReveal.elapsed.animateTo(
            DrawerRevealDurationMs,
            tween(DrawerRevealDurationMs.toInt(), easing = LinearEasing),
        )
    }
    var contextMode by remember { mutableStateOf(ContextMode.GLANCE) }
    var query by remember { mutableStateOf("") }
    var drawerResetRequest by remember { mutableIntStateOf(0) }
    // The bottom bar's search button opens the drawer's search field; it is hidden otherwise.
    var drawerSearchOpen by remember { mutableStateOf(false) }
    var drawerSearchFocusRequest by remember { mutableIntStateOf(0) }
    var selectedPackage by remember { mutableStateOf<String?>(null) }
    var backgroundMenuPage by remember { mutableStateOf<Int?>(null) }
    var actionApp by remember { mutableStateOf<LaunchableApp?>(null) }
    var actionAppHomePage by remember { mutableStateOf<Int?>(null) }
    var actionAppPresentation by remember { mutableStateOf(HomeSizePresentation.NARROW) }
    var actionWidget by remember { mutableStateOf<HomeItem?>(null) }
    var actionWidgetHomePage by remember { mutableIntStateOf(0) }
    var actionWidgetPresentation by remember { mutableStateOf(HomeSizePresentation.NARROW) }
    var actionPinnedShortcut by remember { mutableStateOf<ResolvedPinnedShortcut?>(null) }
    var actionFolderId by rememberSaveable { mutableStateOf<String?>(null) }
    var pendingPinnedShortcutCleanupRevision by remember { mutableIntStateOf(0) }
    val currentActionAppPresentation = rememberUpdatedState(actionAppPresentation)
    val currentActionWidgetPresentation = rememberUpdatedState(actionWidgetPresentation)
    val currentActionWidgetHomePage = rememberUpdatedState(actionWidgetHomePage)
    val currentNarrowHomeSizes = rememberUpdatedState(
        HomeSizeMaps(
            appTileSizes = appTileSizes,
            widgetSizeOverrides = widgetSizeOverrides,
        ),
    )
    val currentWideHomeSizes = rememberUpdatedState(
        HomeSizeMaps(
            appTileSizes = wideAppTileSizes,
            widgetSizeOverrides = wideWidgetSizeOverrides,
        ),
    )
    var showSettingsScreen by rememberSaveable { mutableStateOf(false) }
    val drawerSearchController = rememberDrawerSearchController(
        query = query,
        active = page == LauncherPage.DRAWER && !showSettingsScreen,
        refreshToken = lifecycleRefreshToken,
    )
    var showWidgetSelector by remember { mutableStateOf(false) }
    var preferredWidgetPackage by remember { mutableStateOf<String?>(null) }
    var widgetPickerHomePage by remember { mutableIntStateOf(0) }

    fun openWidgetPicker(homePage: Int, preferredPackage: String? = null) {
        preferredWidgetPackage = preferredPackage
        widgetPickerHomePage = homePage.coerceIn(0, homePages.count - 1)
        showWidgetSelector = true
    }
    var externalWidgetRefreshToken by remember { mutableStateOf(0) }
    var latestWidgetResultId by remember { mutableStateOf<Int?>(null) }
    var latestWidgetResultHomePage by remember { mutableIntStateOf(0) }
    var latestWidgetResultAcknowledgement by remember { mutableStateOf<(() -> Unit)?>(null) }
    var launcherStateLoaded by remember { mutableStateOf(false) }
    var backupReloadToken by remember { mutableStateOf(0) }
    val launcherView = LocalView.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current
    val homePagerState = rememberPagerState(
        initialPage = selectedHomePage,
        pageCount = { homePages.count },
    )
    fun openHomePageMenu() {
        backgroundMenuPage = if (currentPosture == Posture.INNER_LANDSCAPE) {
            wideHomeOwnerPage
        } else {
            homePagerState.currentPage
        }
    }

    val homeDragCoordinator = remember { HomeDragCoordinator() }
    var previousPosture by remember { mutableStateOf<Posture?>(null) }
    var hasObservedInitialSettledPage by remember { mutableStateOf(false) }
    // True while a tab-driven animation owns the pager. Between a canceled animation and its
    // replacement the pager is briefly idle at an intermediate page; that settledPage must not
    // overwrite the tapped target, or rapid taps lose or reverse steps.
    val explicitPagerTarget = remember { HomePagerTargetGuard() }

    fun navigateToDestination(
        destination: LauncherDestination,
        withHaptic: Boolean,
        presentation: LauncherHomePresentation = LauncherHomePresentation.PAGER,
        explicitHomeTap: Boolean = false,
    ) {
        val currentDestination = launcherDestinationFor(
            page = page,
            selectedHomePage = selectedHomePage,
            presentation = presentation,
        )
        if (shouldResetDrawerOnExplicitTabTap(
                currentDestination = currentDestination,
                destination = destination,
                explicitTabTap = explicitHomeTap,
            )
        ) {
            query = ""
            drawerSearchOpen = false
            drawerResetRequest++
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        if (presentation == LauncherHomePresentation.START_CANVAS) {
            if (destination == LauncherDestination.HOME || destination == LauncherDestination.DRAWER) {
                if (page == LauncherPage.DRAWER && destination == LauncherDestination.HOME) {
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                }
                if (page != LauncherPage.DRAWER && destination == LauncherDestination.DRAWER) wideDrawerRevealKey++
                if (page == LauncherPage.DRAWER && destination == LauncherDestination.HOME) {
                    wideDrawerExiting = true
                    wideDrawerExitKey++
                }
                page = destination.page
                wideCanvasAnchor = destination
                if (withHaptic) launcherView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                return
            }
        }
        if (currentDestination == destination && !explicitHomeTap) return
        if (page == LauncherPage.DRAWER && destination.page != LauncherPage.DRAWER) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
        if (destination == LauncherDestination.HOME) {
            val targetHomePage = launcherHomePageAfterExplicitTap(
                selectedHomePage = selectedHomePage,
                currentDestination = currentDestination,
                presentation = presentation,
                explicitHomeTap = explicitHomeTap,
                homePageCount = homePages.count,
            )
            selectedHomePage = targetHomePage
        }
        page = destination.page
        if (withHaptic) {
            // A commit cue for a tab tap or a finished Home/app list swipe. Page swipes and
            // recompositions never call this path, so the pager settling cannot repeat it.
            launcherView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        }
    }

    fun closeDrawerSearch() {
        query = ""
        drawerSearchOpen = false
        focusManager.clearFocus(force = true)
        keyboardController?.hide()
    }

    fun toggleDrawerSearch(presentation: LauncherHomePresentation) {
        launcherView.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
        if (page == LauncherPage.DRAWER &&
            drawerSearchFieldVisible(navigationVisible = true, searchOpen = drawerSearchOpen, query = query)
        ) {
            closeDrawerSearch()
            return
        }
        if (page != LauncherPage.DRAWER) {
            navigateToDestination(
                destination = LauncherDestination.DRAWER,
                withHaptic = false,
                presentation = presentation,
            )
        }
        drawerSearchOpen = true
        drawerSearchFocusRequest++
    }

    LaunchedEffect(homeIntentRequest) {
        if (homeIntentRequest == 0) return@LaunchedEffect
        showSettingsScreen = false
        if (page == LauncherPage.DRAWER) {
            val presentation = launcherHomePresentationFor(currentPosture)
            if (presentation == LauncherHomePresentation.START_CANVAS) {
                page = LauncherPage.HOME
                wideCanvasAnchor = LauncherDestination.HOME
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
            } else {
                navigateToDestination(
                    destination = launcherHomeDestination(selectedHomePage),
                    withHaptic = false,
                    presentation = presentation,
                    explicitHomeTap = false,
                )
            }
            contextMode = ContextMode.GLANCE
        }
        selectedHomePage = mainHomePage
        wideHomeOwnerPage = mainHomePage
        backgroundMenuPage = null
        folderExpansionSession = null
        actionFolderId = null
        actionApp = null
        actionWidget = null
        actionPinnedShortcut = null
    }

    // Keep the pager selection synchronized here, outside HomeSurface. HomeSurface is animated in
    // and out of the destination stack; currentPage changes while a swipe or explicit HOME
    // animation is in flight, so it must not overwrite the logical selected target. settledPage
    // updates only after the gesture/animation settles and still preserves swipe behavior.
    LaunchedEffect(homePagerState.settledPage) {
        if (!hasObservedInitialSettledPage) {
            hasObservedInitialSettledPage = true
            return@LaunchedEffect
        }
        if (explicitPagerTarget.active) return@LaunchedEffect
        val settledPage = homePagerState.settledPage.coerceIn(0, homePages.count - 1)
        // The pager already shows this page; record it without asking the pager to move again.
        if (settledPage != selectedHomePage) explicitPagerTarget.fromPager = settledPage
        selectedHomePage = settledPage
        if (homePreviewPage != settledPage) {
            homePreviewPage = null
            homePreviewOrder = null
        }
    }
    LaunchedEffect(selectedHomePage, homePages.count) {
        // Always retarget the pager, including when the logical target is already currentPage.
        // currentPage can still be at that page while an interrupted animation leaves a
        // fractional offset; animateScrollToPage then settles the presentation at the boundary.
        val target = selectedHomePage.coerceIn(0, homePages.count - 1)
        val fromPager = explicitPagerTarget.fromPager
        explicitPagerTarget.fromPager = null
        // A selection that came from the pager itself (a swipe settling) needs no animation.
        // Animating here could also land on top of the user's next fling and cancel it, which
        // made quick repeated swipes snap back to the previous page.
        if (fromPager == target) return@LaunchedEffect
        explicitPagerTarget.active = true
        try {
            homePagerState.animateScrollToPage(target)
            explicitPagerTarget.active = false
        } catch (cancellation: CancellationException) {
            if (!currentCoroutineContext().isActive) {
                // A new logical target canceled this effect. Let that replacement effect own the
                // pager (the guard stays active) so rapid taps retarget from the current offset.
                throw cancellation
            }
            explicitPagerTarget.active = false
            // User input can cancel the animation without changing settledPage. Reconcile the
            // logical selection now so the next target effect follows the actual settled page.
            val settledPage = homePagerState.settledPage.coerceIn(0, homePages.count - 1)
            if (settledPage != selectedHomePage) explicitPagerTarget.fromPager = settledPage
            selectedHomePage = settledPage
            if (homePreviewPage != settledPage) {
                homePreviewPage = null
                homePreviewOrder = null
            }
        }
    }

    androidx.compose.runtime.DisposableEffect(appWidgetHost) {
        onWidgetResultListener { appWidgetId, targetHomePage, acknowledgePersistence ->
            latestWidgetResultId = appWidgetId
            latestWidgetResultHomePage = targetHomePage.coerceAtLeast(0)
            latestWidgetResultAcknowledgement = acknowledgePersistence
            externalWidgetRefreshToken++
        }
        onDispose { onWidgetResultListener(null) }
    }

    val now by produceState(initialValue = LocalDateTime.now()) {
        while (true) {
            value = LocalDateTime.now()
            delay(30_000)
        }
    }
    // NotificationListenerService publishes only its current in-memory active set. The same
    // snapshot feeds home badges/live rows and the favorite app action sheet without any durable
    // notification history.
    val notificationState = rememberNotificationState(context, lifecycleRefreshToken)

    fun currentHomeLayout(): HomeLayout = canonicalizeHomeLayout(committedHomeLayout)

    fun applyCommittedHomeLayout(layout: HomeLayout) {
        val canonical = canonicalizeHomeLayout(layout)
        committedHomeLayout = canonical
        homePages = canonical.toHomePages()
        wideHomeOrder = canonical.order
        persistedWideHomeOrder = canonical.order
        selectedHomePage = selectedHomePage.coerceIn(0, canonical.pageCount - 1)
        wideHomeOwnerPage = wideHomeOwnerPage.coerceIn(0, canonical.pageCount - 1)
    }

    var homePageChangePending by remember { mutableStateOf(false) }
    val homePageScope = androidx.compose.runtime.rememberCoroutineScope()

    fun changeHomePages(
        removedPage: Int? = null,
        move: HomePageMove? = null,
        onFinished: (Int?) -> Unit,
    ) {
        if (homePageChangePending) return
        if (readHomeLayoutLocked(context)) {
            onFinished(null)
            return
        }
        val current = currentHomeLayout()
        val updated = when {
            move != null -> move.applyTo(current)
            removedPage != null -> removeHomePage(current, removedPage)
            else -> addHomePage(current)
        }
        if (updated == null) {
            onFinished(null)
            return
        }
        val adding = removedPage == null && move == null
        fun remap(page: Int): Int = when {
            move != null -> move.remap(page)
            removedPage != null -> homePageAfterRemoval(page, removedPage, updated.pageCount)
            else -> page
        }
        val remappedMain = if (adding) null else remap(mainHomePage)
        homePageChangePending = true
        homePageScope.launch {
            val persisted = withContext(Dispatchers.IO) {
                runCatching {
                    persistHomeLayoutTransaction(
                        context = context,
                        layout = updated,
                        expectedLayout = current,
                        mainHomePage = remappedMain,
                    )
                }.getOrDefault(false)
            }
            homePageChangePending = false
            if (!persisted) {
                Toast.makeText(context, tr("ホーム画面を保存できませんでした", "Couldn't save Home"), Toast.LENGTH_SHORT).show()
                onFinished(null)
            } else {
                homePreviewPage = null
                homePreviewOrder = null
                homePreviewWideOrder = null
                selectedHomePage = if (adding) updated.pageCount - 1 else remap(selectedHomePage)
                wideHomeOwnerPage = remap(wideHomeOwnerPage)
                photoSelectionHomePage = remap(photoSelectionHomePage)
                latestWidgetResultHomePage = remap(latestWidgetResultHomePage)
                actionWidgetHomePage = remap(actionWidgetHomePage)
                widgetPickerHomePage = remap(widgetPickerHomePage)
                actionAppHomePage = actionAppHomePage?.let(::remap)
                if (remappedMain != null) mainHomePage = remappedMain
                applyCommittedHomeLayout(updated)
                onFinished(move?.to ?: removedPage ?: selectedHomePage)
            }
        }
    }

    fun currentHomeSizeMaps(presentation: HomeSizePresentation): HomeSizeMaps =
        homeSizeMapsForPresentation(
            narrow = currentNarrowHomeSizes.value,
            wide = currentWideHomeSizes.value,
            separateWideOrder = currentSeparateWideHomeOrder.value,
            presentation = presentation,
        )

    val photoPickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { selectedUri ->
        val shouldAddWidget = photoSelectionAddsWidget
        val targetHomePage = photoSelectionHomePage.coerceAtLeast(0)
        val targetWidgetId = photoSelectionWidgetId ?: PhotoWidgetHomeId
        photoSelectionAddsWidget = false
        photoSelectionWidgetId = null
        if (selectedUri == null) {
            // Cancellation deliberately leaves both the old image and home order untouched.
        } else {
            val selectedIsVideo = isPhotoFrameVideo(context, selectedUri.toString())
            val persistedSelection = persistPhotoSelection(
                context = context,
                widgetId = targetWidgetId,
                uri = selectedUri,
                addToHome = shouldAddWidget,
                targetHomePage = targetHomePage,
                videoMuted = selectedIsVideo,
            )
            if (persistedSelection == null) {
                // No Compose state is changed until the URI and (for first add) home order have
                // committed together. The helper also releases only a newly taken grant on error.
                Toast.makeText(context, tr("画像または動画へのアクセスを保存できませんでした", "Couldn't save access to the image or video"), Toast.LENGTH_SHORT).show()
            } else {
                // Apply the exact maps/layout that were committed. This matters when the result
                // arrives before the asynchronous launcher-state load, because the live Compose
                // snapshot is still empty while preferences already contain the user's board.
                photoUris = persistedSelection.photoUris
                photoVideoMutes = persistedSelection.photoVideoMutes
                applyCommittedHomeLayout(persistedSelection.layout)
                Toast.makeText(context, tr("画像または動画をフォトフレームに設定しました", "Set the image or video in the photo frame"), Toast.LENGTH_SHORT).show()
            }
        }
    }

    // PackageManager queries, icon loading, and the tiny drawable raster pass can be expensive on
    // a foldable. A producer is cancelled with this composition, does the whole query off the
    // main thread, and publishes the completed immutable list back on the main snapshot context.
    // Keeping the prior installedApps value while a refresh is in flight avoids a visible blank
    // drawer and prevents stale work from mutating state after navigation away. The query is keyed
    // on package changes only; an ordinary resume reuses the catalog (and its Drawables) as is.
    val queriedApps by produceState<List<LaunchableApp>?>(
        initialValue = null,
        key1 = context,
        key2 = appCatalogRefreshToken,
    ) {
        value = withContext(Dispatchers.Default) {
            queryLaunchableApps(context)
        }
    }

    // Standalone pins are resolved through LauncherApps off the main thread. The durable records
    // are read before querying so a locked profile/package outage still produces a retained
    // placeholder instead of shrinking the user's home layout during a refresh.
    val queriedPinnedShortcuts by produceState<List<ResolvedPinnedShortcut>?>(
        initialValue = null,
        key1 = context,
        key2 = lifecycleRefreshToken,
    ) {
        val records = readPinnedShortcutRecords(context)
        value = withContext(Dispatchers.Default) {
            queryResolvedPinnedShortcuts(context, records)
        }
    }

    // App packages can change while this Activity instance remains alive. Tie the query to the
    // Activity's lifecycle refresh token so a newly installed launcher activity becomes searchable
    // without replaying the persisted home/favorite migration. The first completed pass also
    // performs the complete launcher-state load; subsequent passes intentionally update only the
    // app catalog.
    LaunchedEffect(queriedApps, lifecycleRefreshToken, backupReloadToken) {
        val apps = queriedApps ?: return@LaunchedEffect
        installedApps = apps
        if (launcherStateLoaded) return@LaunchedEffect

        photoUris = readPhotoUris(context)
        photoVideoMutes = readPhotoVideoMutes(context)
        val storedFavorites = readFavoriteIds(context)
        val installedAppIds = apps.map(::favoriteId)
        // Favorites missing from this catalog snapshot are retained unless their package is
        // confirmed uninstalled; a renamed launcher activity is followed to its replacement.
        val reconciliation = storedFavorites?.let { stored ->
            withContext(Dispatchers.IO) {
                reconcileStoredFavorites(stored, installedAppIds) { packageName ->
                    isFavoritePackageInstalled(context, packageName)
                }
            }
        }
        val retainedFavorites = reconciliation?.favoriteIds.orEmpty()
        val favoriteRenames = reconciliation?.renamedIds.orEmpty()
        val shouldRestoreDefaults = storedFavorites != null && storedFavorites.isNotEmpty() &&
            retainedFavorites.isEmpty() && installedAppIds.isNotEmpty()
        val resolvedFavoriteIds = if (storedFavorites == null || shouldRestoreDefaults) {
            val rolePackages = withContext(Dispatchers.IO) { starterRolePackages(context) }
            pickStarterApps(apps, rolePackages).map(::favoriteId)
        } else {
            retainedFavorites
        }
        val favoritesChanged = storedFavorites != resolvedFavoriteIds
        favoriteIds = resolvedFavoriteIds
        val favoriteIdSet = resolvedFavoriteIds.toSet()
        val storedAppTileSizes = readAppTileSizes(context)
        val normalizedAppTileSizes = pruneAppTileSizes(
            sizes = storedAppTileSizes.renameHomeIdKeys(favoriteRenames),
            favoriteIds = favoriteIdSet,
        )
        val storedWideAppTileSizes = readWideAppTileSizes(context)
        val normalizedWideAppTileSizes = pruneAppTileSizes(
            sizes = migrateWideHomeSizeMaps(
                narrow = HomeSizeMaps(appTileSizes = normalizedAppTileSizes),
                storedWide = storedWideAppTileSizes?.let {
                    HomeSizeMaps(appTileSizes = it.renameHomeIdKeys(favoriteRenames))
                },
            ).appTileSizes,
            favoriteIds = favoriteIdSet,
        )
        appTileSizes = normalizedAppTileSizes
        wideAppTileSizes = normalizedWideAppTileSizes
        val storedAppTileContentModes = readAppTileContentModes(context)
        val normalizedAppTileContentModes = pruneAppTileContentModes(
            modes = storedAppTileContentModes.renameHomeIdKeys(favoriteRenames),
            favoriteIds = favoriteIdSet,
        )
        appTileContentModes = normalizedAppTileContentModes
        externalWidgets = loadValidWidgetDescriptors(context, appWidgetManager, appWidgetHost)
        val storedPinnedShortcutRecords = readPinnedShortcutRecords(context)
        val storedPinnedShortcutIds = storedPinnedShortcutRecords.map { it.homeId }
        val storedHomePagesRaw = readHomePagesRaw(context)
        val storedHomeLayoutRaw = readHomeLayoutRaw(context)
        val storedLegacyOrder = readHomeOrder(context)
        val storedHomeFoldersRaw = readHomeFoldersRaw(context)
        val normalizedHomeFolders = normalizeHomeFolders(
            stored = parseHomeFolders(storedHomeFoldersRaw)?.renameHomeFolderMembers(favoriteRenames),
            favoriteIds = favoriteIdSet,
        )
        val storedHomeLayout = parseHomeLayout(storedHomeLayoutRaw)?.renameHomeIds(favoriteRenames)
        // A valid v4 payload is canonical. The v3/v2 records and legacy key are migration
        // fallbacks; once the canonical payload exists, mirrors cannot reorder either presentation
        // on a later launch.
        val normalizedHomeLayout = normalizeHomeLayout(
            storedLayout = storedHomeLayout,
            storedPages = parseHomePages(storedHomePagesRaw)?.renameHomeIds(favoriteRenames),
            legacyOrder = storedLegacyOrder?.renameHomeIds(favoriteRenames),
            favoriteIds = resolvedFavoriteIds,
            externalWidgetIds = (externalWidgets.map { it.homeId } + storedPinnedShortcutIds).distinct(),
            homeFolders = normalizedHomeFolders,
        )
        val storedWidgetSizes = readWidgetSizeOverrides(context)
        val normalizedWidgetSizes = pruneWidgetSizeOverrides(
            overrides = storedWidgetSizes,
            presentHomeIds = normalizedHomeLayout.allIds,
        )
        val storedWideWidgetSizes = readWideWidgetSizeOverrides(context)
        val normalizedWideWidgetSizes = pruneWidgetSizeOverrides(
            overrides = migrateWideHomeSizeMaps(
                narrow = HomeSizeMaps(widgetSizeOverrides = normalizedWidgetSizes),
                storedWide = storedWideWidgetSizes?.let {
                    HomeSizeMaps(widgetSizeOverrides = it)
                },
            ).widgetSizeOverrides,
            presentHomeIds = normalizedHomeLayout.allIds,
        )
        val needsCanonicalMigration = homeLayoutMirrorsNeedMigration(
            storedLayoutRaw = storedHomeLayoutRaw,
            storedPagesRaw = storedHomePagesRaw,
            storedLegacyOrder = storedLegacyOrder,
            canonicalLayout = normalizedHomeLayout,
        ) ||
            storedHomeFoldersRaw != serializeHomeFolders(normalizedHomeFolders) ||
            storedAppTileSizes != normalizedAppTileSizes ||
            storedWidgetSizes != normalizedWidgetSizes ||
            storedWideAppTileSizes == null ||
            storedWideAppTileSizes != normalizedWideAppTileSizes ||
            storedWideWidgetSizes == null ||
            storedWideWidgetSizes != normalizedWideWidgetSizes ||
            storedAppTileContentModes != normalizedAppTileContentModes ||
            favoritesChanged
        val migrationCommitted = if (needsCanonicalMigration) {
            persistHomeLayoutTransaction(
                context = context,
                layout = normalizedHomeLayout,
                favoriteIds = resolvedFavoriteIds.takeIf { favoritesChanged },
                appLabelRenames = favoriteRenames,
                appTileSizes = normalizedAppTileSizes,
                wideAppTileSizes = normalizedWideAppTileSizes,
                widgetSizes = normalizedWidgetSizes,
                wideWidgetSizes = normalizedWideWidgetSizes,
                appTileContentModes = normalizedAppTileContentModes,
                folders = normalizedHomeFolders,
            )
        } else {
            true
        }
        // Render the canonical v4 projection even when a first-run commit is unavailable; the
        // next lifecycle refresh will retry the same migration without exposing a partial mirror.
        applyCommittedHomeLayout(normalizedHomeLayout)
        homeFolders = normalizedHomeFolders
        widgetSizeOverrides = normalizedWidgetSizes
        wideWidgetSizeOverrides = normalizedWideWidgetSizes
        appTileContentModes = normalizedAppTileContentModes
        if (!migrationCommitted) {
            Toast.makeText(context, tr("ホーム配置を保存できませんでした", "Couldn't save the Home layout"), Toast.LENGTH_SHORT).show()
        }
        launcherStateLoaded = launcherStateLoadCompletedAfterMigration(
            needsCanonicalMigration = needsCanonicalMigration,
            migrationCommitted = migrationCommitted,
        )
    }

    LaunchedEffect(queriedApps, launcherStateLoaded, autoAddInstalledAppsSince, homeLayoutLocked) {
        val apps = queriedApps ?: return@LaunchedEffect
        if (homeLayoutLocked || !launcherStateLoaded || autoAddInstalledAppsSince <= 0L) return@LaunchedEffect
        val enabledSince = autoAddInstalledAppsSince
        val handled = withContext(Dispatchers.IO) { readAutoAddedAppInstallations(context) }
        if (computeInstalledAppsHomeAddition(apps, enabledSince, handled, favoriteIds, currentHomeLayout()) == null) {
            return@LaunchedEffect
        }
        // Finish publishing a successful save even if another catalog result cancels this effect.
        withContext(NonCancellable) {
            while (true) {
                val originalLayout = currentHomeLayout()
                val originalFavorites = favoriteIds
                val addition = computeInstalledAppsHomeAddition(
                    apps, enabledSince, handled, originalFavorites, originalLayout,
                ) ?: break
                val committed = withContext(Dispatchers.IO) {
                    runCatching {
                        persistHomeLayoutTransaction(
                            context = context,
                            layout = addition.layout,
                            favoriteIds = addition.favoriteIds,
                            expectedLayout = originalLayout,
                            autoAddedAppInstallations = addition.installations,
                        )
                    }.getOrDefault(false)
                }
                // A user edit can win while IO is running. Merge into that board and retry,
                // keeping the original installation candidates until they are visible in state.
                if (currentHomeLayout() != originalLayout || favoriteIds != originalFavorites) continue
                if (committed) {
                    favoriteIds = addition.favoriteIds
                    applyCommittedHomeLayout(addition.layout)
                } else if (!readHomeLayoutLocked(context)) {
                    Toast.makeText(context, tr("新しいアプリの追加を保存できませんでした", "Couldn't save new apps to Home"), Toast.LENGTH_SHORT).show()
                }
                break
            }
        }
    }

    LaunchedEffect(queriedPinnedShortcuts, lifecycleRefreshToken, launcherStateLoaded) {
        val resolved = queriedPinnedShortcuts ?: return@LaunchedEffect
        pinnedShortcuts = resolved
        if (!launcherStateLoaded) return@LaunchedEffect
        val persistedPinnedIds = readPinnedShortcutRecords(context).map { it.homeId }
        val storedLayout = parseHomeLayout(readHomeLayoutRaw(context))
        val storedFolders = normalizeHomeFolders(
            stored = parseHomeFolders(readHomeFoldersRaw(context)),
            favoriteIds = favoriteIds.toSet(),
        )
        val normalized = normalizeHomeLayout(
            storedLayout = storedLayout,
            storedPages = parseHomePages(readHomePagesRaw(context)),
            legacyOrder = readHomeOrder(context),
            favoriteIds = favoriteIds,
            externalWidgetIds = (
                externalWidgets.map { it.homeId } + persistedPinnedIds
                ).distinct(),
            homeFolders = storedFolders,
        )
        // A refresh may discover an accepted record after the separate confirmation Activity has
        // returned. Recover its placement through the same canonical transaction while preserving
        // the existing wide order and narrow ownership.
        if (normalized != currentHomeLayout()) {
            if (persistHomeLayoutTransaction(
                    context = context,
                    layout = normalized,
                    folders = storedFolders,
                )
            ) {
                applyCommittedHomeLayout(normalized)
                homeFolders = storedFolders
            }
        }
        if (actionPinnedShortcut?.record?.instanceId !in resolved.map { it.record.instanceId }) {
            actionPinnedShortcut = null
        }
    }

    // Local removal commits a durable platform-cleanup entry before attempting the binder call.
    // Retry it after resume and package/profile callbacks so a temporary locked profile or query
    // failure cannot leave the platform pin permanently behind.
    LaunchedEffect(
        lifecycleRefreshToken,
        launcherStateLoaded,
        pendingPinnedShortcutCleanupRevision,
    ) {
        if (!launcherStateLoaded) return@LaunchedEffect
        val attempt = withContext(Dispatchers.Default) {
            cleanupPendingPinnedShortcutUnpins(context)
        }
        if (attempt == PinnedShortcutCleanupAttempt.RETRY &&
            readPendingPinnedShortcutUnpins(context).isNotEmpty()
        ) {
            Toast.makeText(
                context,
                tr("ショートカットの削除を完了できませんでした。次回もう一度試します", "Couldn't finish removing the shortcut. It will be retried next time"),
                Toast.LENGTH_LONG,
            ).show()
        }
    }

    // Only favorite tiles with a shortcut-capable size in either presentation need shortcut
    // metadata. The union is important when an app is small in the pager but large on the wide
    // canvas; otherwise the wide presentation would render without its published shortcuts.
    // Platform calls remain isolated in a cancellable producer keyed by this current subset.
    val shortcutApps = remember(
        installedApps,
        appTileSizes,
        wideAppTileSizes,
        appTileContentModes,
        favoriteIds,
    ) {
        installedApps.filter {
            val id = favoriteId(it)
            favoriteId(it) in favoriteIds &&
                appTileContentModeFor(id, appTileContentModes) == AppTileContentMode.SHORTCUTS &&
                (
                    appTileSizes[id]?.supportsShortcuts() == true ||
                        wideAppTileSizes[id]?.supportsShortcuts() == true
                    )
        }
    }
    val appShortcuts by produceState<Map<String, List<ResolvedLauncherShortcut>>>(
        initialValue = emptyMap(),
        key1 = context,
        key2 = lifecycleRefreshToken,
        key3 = shortcutApps,
    ) {
        value = withContext(Dispatchers.Default) {
            queryAppShortcuts(context, shortcutApps)
        }
    }

    // Provider installs, updates, and removals arrive as package changes. A resume alone does not
    // revalidate every descriptor; a tile whose provider was locked retries its own info on resume.
    LaunchedEffect(externalWidgetRefreshToken, appCatalogRefreshToken, launcherStateLoaded) {
        if (!launcherStateLoaded ||
            (externalWidgetRefreshToken == 0 && appCatalogRefreshToken == 0)
        ) return@LaunchedEffect
        val pendingResultId = latestWidgetResultId
            ?.takeIf { latestWidgetResultAcknowledgement != null }
        val newDescriptor = pendingResultId
            ?.let { descriptorForWidget(context, appWidgetManager, it) }
        val existing = readWidgetDescriptors(context)
        val merged = if (newDescriptor == null) {
            existing
        } else {
            existing.filterNot { it.appWidgetId == newDescriptor.appWidgetId } + newDescriptor
        }
        if (newDescriptor == null && pendingResultId != null) {
            (context as? MainActivity)?.deleteAppWidgetIdSafely(pendingResultId)
            Toast.makeText(context, tr("ウィジェットを読み込めませんでした", "Couldn't load the widget"), Toast.LENGTH_SHORT).show()
        }
        // Validate the candidate list in memory. The descriptor, canonical layout, mirrors, and
        // size overrides are committed below by one editor transaction; a failed write therefore
        // leaves both the old board and the framework result marker retryable.
        val loaded = loadValidWidgetDescriptors(
            context = context,
            appWidgetManager = appWidgetManager,
            appWidgetHost = appWidgetHost,
            storedDescriptors = merged,
        )
        val storedPagesRaw = readHomePagesRaw(context)
        val storedLayoutRaw = readHomeLayoutRaw(context)
        val storedFolders = normalizeHomeFolders(
            stored = parseHomeFolders(readHomeFoldersRaw(context)),
            favoriteIds = favoriteIds.toSet(),
        )
        // Keep a successfully parsed v4/v3 order and assignment authoritative; mirrors are
        // only used when the canonical record is absent or malformed.
        var normalizedLayout = normalizeHomeLayout(
            storedLayout = parseHomeLayout(storedLayoutRaw),
            storedPages = parseHomePages(storedPagesRaw),
            legacyOrder = readHomeOrder(context),
            favoriteIds = favoriteIds,
            externalWidgetIds = (
                loaded.map { it.homeId } + readPinnedShortcutRecords(context).map { it.homeId }
                ).distinct(),
            homeFolders = storedFolders,
        )
        if (newDescriptor != null) {
            // A recycled framework ID may still have a stale page assignment after a crash.
            // Re-home the completed picker result explicitly to the page captured at launch.
            normalizedLayout = addHomeItemToLayout(
                layout = normalizedLayout.copy(
                    order = normalizedLayout.order.filterNot { it == newDescriptor.homeId },
                ),
                id = newDescriptor.homeId,
                page = latestWidgetResultHomePage,
            )
        }
        val normalized = normalizedLayout.toHomePages()
        val normalizedWidgetSizes = pruneWidgetSizeOverrides(
            overrides = widgetSizeOverrides,
            presentHomeIds = normalized.allIds,
        )
        val normalizedWideWidgetSizes = pruneWidgetSizeOverrides(
            overrides = wideWidgetSizeOverrides,
            presentHomeIds = normalized.allIds,
        )
        val persisted = persistHomeLayoutTransaction(
            context = context,
            layout = normalizedLayout,
            widgetSizes = normalizedWidgetSizes,
            wideWidgetSizes = normalizedWideWidgetSizes,
            descriptors = loaded,
            folders = storedFolders,
        )
        if (persisted) {
            externalWidgets = loaded
            applyCommittedHomeLayout(normalizedLayout)
            homeFolders = storedFolders
            widgetSizeOverrides = normalizedWidgetSizes
            wideWidgetSizeOverrides = normalizedWideWidgetSizes
            if (actionWidget?.id != null && actionWidget?.id !in normalized.allIds) {
                actionWidget = null
            }
            latestWidgetResultAcknowledgement?.invoke()
            latestWidgetResultAcknowledgement = null
            latestWidgetResultId = null
        }
    }

    LaunchedEffect(page, showSettingsScreen) {
        if (page != LauncherPage.DRAWER || showSettingsScreen) {
            query = ""
            drawerSearchOpen = false
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }
    // Apps, search results, and external searches opened from the drawer all leave the launcher.
    // Clear once it is hidden, so a return starts empty without the results collapsing during the
    // launch animation. A failed launch keeps the launcher visible and the query for a retry.
    LifecycleEventEffect(Lifecycle.Event.ON_STOP) {
        query = ""
        drawerSearchOpen = false
        focusManager.clearFocus(force = true)
    }
    LaunchedEffect(page) {
        if (page != LauncherPage.HOME) {
            homePreviewOrder = null
            homePreviewPage = null
            homePreviewWideOrder = null
            homeDragCoordinator.reset()
        }
    }
    LaunchedEffect(separateWideHomeOrder) {
        // A setting change is a presentation boundary; do not carry a transient wide preview
        // into the newly selected source order.
        homePreviewWideOrder = null
    }
    val filteredApps = remember(installedApps, query) {
        rankLaunchableAppsForDrawerSearch(query, installedApps)
    }

    val addFavorite: (LaunchableApp, Int) -> Boolean = { app, requestedTargetHomePage ->
        val id = favoriteId(app)
        val currentPages = currentHomeLayout().toHomePages()
        val addition = computeFavoriteHomePageAddition(
            favoriteIds = favoriteIds,
            homePages = currentPages,
            id = id,
            targetHomePage = requestedTargetHomePage,
        )
        if (addition == null) {
            Toast.makeText(context, tr("お気に入りに登録済みです", "Already on Home"), Toast.LENGTH_SHORT).show()
            true
        } else {
            val layout = addHomeItemToLayout(
                removeHomeItemFromLayout(currentHomeLayout(), id),
                id = id,
                page = requestedTargetHomePage,
            )
            val committed = persistHomeLayoutTransaction(
                context = context,
                layout = layout,
                favoriteIds = addition.favoriteIds,
                folders = homeFolders,
            )
            if (committed) {
            // Do not expose either half of the transition to Compose until both durable records
            // (including the page-1 legacy mirror) have committed successfully.
            favoriteIds = addition.favoriteIds
            applyCommittedHomeLayout(layout)
            Toast.makeText(context, tr("お気に入りに追加しました", "Added to Home"), Toast.LENGTH_SHORT).show()
                true
            } else {
            Toast.makeText(context, tr("お気に入りへの追加を保存できませんでした", "Couldn't save adding to Home"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }
    // An action sheet can outlive a package, favorite, or widget refresh. A stale item is never
    // recreated or written; the sheet stays open so the user can dismiss it explicitly.
    val moveHomeItem: (String, Int, String) -> Boolean = { id, requestedTargetHomePage, staleMessage ->
        val transfer = computeHomeItemPageTransfer(
            layout = currentHomeLayout(),
            id = id,
            targetPage = requestedTargetHomePage,
        )
        if (transfer == null) {
            Toast.makeText(context, staleMessage, Toast.LENGTH_SHORT).show()
            false
        } else if (!transfer.changed) {
            Toast.makeText(
                context,
                tr("すでにホーム${transfer.sourcePage + 1}にあります", "Already on Home ${transfer.sourcePage + 1}"),
                Toast.LENGTH_SHORT,
            ).show()
            true
        } else if (persistHomeLayoutTransaction(
                context = context,
                layout = transfer.layout,
                folders = homeFolders,
            )
        ) {
            // The v4 layout and both compatibility mirrors are visible to Compose only after
            // the single persistence transaction succeeds.
            applyCommittedHomeLayout(transfer.layout)
            Toast.makeText(
                context,
                tr("ホーム${transfer.targetPage + 1}へ移動しました", "Moved to Home ${transfer.targetPage + 1}"),
                Toast.LENGTH_SHORT,
            ).show()
            true
        } else {
            Toast.makeText(context, tr("ホームの移動を保存できませんでした", "Couldn't save the move"), Toast.LENGTH_SHORT).show()
            false
        }
    }
    val moveFavorite: (LaunchableApp, Int) -> Boolean = { app, requestedTargetHomePage ->
        val id = favoriteId(app)
        val staleMessage = tr("このアプリは移動できなくなりました", "This app can no longer be moved")
        val installedAppIds = installedApps.asSequence().map(::favoriteId).toSet()
        if (isHomeItemPageTransferEligible(
                layout = currentHomeLayout(),
                favoriteIds = favoriteIds,
                installedAppIds = installedAppIds,
                id = id,
            )
        ) {
            moveHomeItem(id, requestedTargetHomePage, staleMessage)
        } else {
            Toast.makeText(context, staleMessage, Toast.LENGTH_SHORT).show()
            false
        }
    }
    val removeFavorite: (LaunchableApp) -> Boolean = { app ->
        val id = favoriteId(app)
        val updated = favoriteIds.filterNot { it == id }
        if (updated.size == favoriteIds.size) {
            true
        } else {
            val folderRemoval = removeAppFromHomeFolders(
                layout = currentHomeLayout(),
                folders = homeFolders,
                appId = id,
            )
            val updatedLayout = removeHomeItemFromLayout(folderRemoval.layout, id)
            val updatedFolders = folderRemoval.folders
            val updatedSizeMaps = removeHomeSizeIdFromMaps(
                narrow = HomeSizeMaps(
                    appTileSizes = appTileSizes,
                    widgetSizeOverrides = widgetSizeOverrides,
                ),
                wide = HomeSizeMaps(
                    appTileSizes = wideAppTileSizes,
                    widgetSizeOverrides = wideWidgetSizeOverrides,
                ),
                id = id,
            )
            val updatedTileSizes = updatedSizeMaps.first.appTileSizes
            val updatedWideTileSizes = updatedSizeMaps.second.appTileSizes
            val updatedContentModes = appTileContentModes - id
            val committed = persistHomeLayoutTransaction(
                context = context,
                layout = updatedLayout,
                favoriteIds = updated,
                appTileSizes = updatedTileSizes,
                wideAppTileSizes = updatedWideTileSizes,
                appTileContentModes = updatedContentModes,
                widgetSizes = updatedSizeMaps.first.widgetSizeOverrides,
                wideWidgetSizes = updatedSizeMaps.second.widgetSizeOverrides,
                folders = updatedFolders,
            )
            if (committed) {
                favoriteIds = updated
                applyCommittedHomeLayout(updatedLayout)
                appTileSizes = updatedTileSizes
                wideAppTileSizes = updatedWideTileSizes
                widgetSizeOverrides = updatedSizeMaps.first.widgetSizeOverrides
                wideWidgetSizeOverrides = updatedSizeMaps.second.widgetSizeOverrides
                appTileContentModes = updatedContentModes
                homeFolders = updatedFolders
                Toast.makeText(context, tr("お気に入りから削除しました", "Removed from Home"), Toast.LENGTH_SHORT).show()
                true
            } else {
                Toast.makeText(context, tr("お気に入りからの削除を保存できませんでした", "Couldn't save removing from Home"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }
    val setAppTileSize: (LaunchableApp, AppTileSize) -> Boolean = { app, size ->
        val id = favoriteId(app)
        val updatedSizeMaps = updateHomeAppTileSize(
            narrow = currentNarrowHomeSizes.value,
            wide = currentWideHomeSizes.value,
            id = id,
            size = size,
            presentation = currentActionAppPresentation.value,
            separateWideOrder = currentSeparateWideHomeOrder.value,
        )
        if (updatedSizeMaps.first == currentNarrowHomeSizes.value &&
            updatedSizeMaps.second == currentWideHomeSizes.value
        ) {
            true
        } else if (persistHomeLayoutTransaction(
                context = context,
                layout = currentHomeLayout(),
                appTileSizes = updatedSizeMaps.first.appTileSizes,
                wideAppTileSizes = updatedSizeMaps.second.appTileSizes,
                folders = homeFolders,
            )
        ) {
            appTileSizes = updatedSizeMaps.first.appTileSizes
            wideAppTileSizes = updatedSizeMaps.second.appTileSizes
            Toast.makeText(context, tr("アプリを${size.label}にしました", "App set to ${size.label}"), Toast.LENGTH_SHORT).show()
            true
        } else {
            Toast.makeText(context, tr("アプリサイズを保存できませんでした", "Couldn't save the app size"), Toast.LENGTH_SHORT).show()
            false
        }
    }

    val setAppTileContentMode: (LaunchableApp, AppTileContentMode) -> Boolean = { app, mode ->
        val id = favoriteId(app)
        if (id !in favoriteIds) {
            Toast.makeText(context, tr("表示内容を変更できませんでした", "Couldn't change the content"), Toast.LENGTH_SHORT).show()
            false
        } else {
            val current = appTileContentModeFor(id, appTileContentModes)
            val updated = if (mode == AppTileContentMode.SHORTCUTS) {
                appTileContentModes - id
            } else {
                appTileContentModes + (id to mode)
            }
            if (current == mode && updated == appTileContentModes) {
                Toast.makeText(context, tr("表示内容は${mode.label}です", "Content is ${mode.label}"), Toast.LENGTH_SHORT).show()
                true
            } else if (persistHomeLayoutTransaction(
                    context = context,
                    layout = currentHomeLayout(),
                    appTileContentModes = updated,
                    folders = homeFolders,
                )
            ) {
                appTileContentModes = updated
                Toast.makeText(context, tr("表示内容を${mode.label}にしました", "Content set to ${mode.label}"), Toast.LENGTH_SHORT).show()
                true
            } else {
                Toast.makeText(context, tr("表示内容を保存できませんでした", "Couldn't save the content setting"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    fun changeFolderAppearance(folder: HomeFolder, updated: HomeFolder): Boolean {
        val next = updateFolderAppearance(context, homeFolders, folder, updated)
        if (next == null) {
            Toast.makeText(context, tr("フォルダの表示を保存できませんでした", "Couldn't save folder appearance"), Toast.LENGTH_SHORT).show()
            return false
        }
        homeFolders = next
        return true
    }

    // Keep the result registered while the menu is closed or the activity is recreated.
    var coverTarget by rememberSaveable { mutableStateOf<String?>(null) }
    var coverUri by rememberSaveable { mutableStateOf<android.net.Uri?>(null) }
    val coverPicker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri == null) coverTarget = null
        coverUri = uri
    }
    LaunchedEffect(coverUri, launcherStateLoaded) {
        val uri = coverUri ?: return@LaunchedEffect
        if (!launcherStateLoaded) return@LaunchedEffect
        val target = parseHomeFolders(coverTarget)?.singleOrNull()
        if (target != null) {
            val id = withContext(Dispatchers.IO) { importFolderCover(context, uri) }
            if (id == null) {
                Toast.makeText(context, tr("画像を読み込めませんでした", "Couldn't load the image"), Toast.LENGTH_SHORT).show()
            } else if (!changeFolderAppearance(target, target.copy(coverId = id))) {
                homePageScope.launch(Dispatchers.IO) { folderCoverFile(context, id)?.delete() }
            }
        }
        coverTarget = null
        coverUri = null
    }

    val coverIds = remember(homeFolders) { homeFolders.mapNotNull { it.coverId }.toSet() }
    val previousCovers = remember { mutableStateOf(emptySet<String>()) }
    LaunchedEffect(coverIds) {
        val removed = previousCovers.value - coverIds
        previousCovers.value = coverIds
        if (removed.isNotEmpty()) homePageScope.launch(Dispatchers.IO) {
            deleteUnusedFolderCovers(context, removed)
        }
    }

    val setFolderSize: (HomeFolder, HomeFolderSize) -> Boolean = { folder, size ->
        val current = homeFolders.firstOrNull { it.id == folder.id }
        val updated = resizeHomeFolder(homeFolders, folder.id, size)
        if (current == null || updated == null) {
            Toast.makeText(context, tr("フォルダを変更できませんでした", "Couldn't change the folder"), Toast.LENGTH_SHORT).show()
            false
        } else if (current.size == size) {
            true
        } else if (persistHomeLayoutTransaction(
                context = context,
                layout = currentHomeLayout(),
                folders = updated,
            )
        ) {
            homeFolders = updated
            true
        } else {
            Toast.makeText(context, tr("フォルダサイズを保存できませんでした", "Couldn't save the folder size"), Toast.LENGTH_SHORT).show()
            false
        }
    }

    val renameFolder: (HomeFolder, String) -> Boolean = { folder, name ->
        val updated = renameHomeFolder(homeFolders, folder.id, name)
        if (updated == null) {
            Toast.makeText(context, tr("フォルダ名を変更できませんでした", "Couldn't rename the folder"), Toast.LENGTH_SHORT).show()
            false
        } else if (updated == homeFolders) {
            true
        } else if (persistHomeLayoutTransaction(
                context = context,
                layout = currentHomeLayout(),
                folders = updated,
            )
        ) {
            homeFolders = updated
            true
        } else {
            Toast.makeText(context, tr("フォルダ名を保存できませんでした", "Couldn't save the folder name"), Toast.LENGTH_SHORT).show()
            false
        }
    }

    val dissolveFolder: (HomeFolder) -> Boolean = { folder ->
        val transition = dissolveHomeFolder(
            layout = currentHomeLayout(),
            folders = homeFolders,
            folderId = folder.id,
        )
        if (transition == null) {
            Toast.makeText(context, tr("フォルダを解散できませんでした", "Couldn't ungroup the folder"), Toast.LENGTH_SHORT).show()
            false
        } else {
            val updatedFavorites = favoriteIdsForHomeLayout(
                layout = transition.layout,
                favoriteIds = favoriteIds,
            )
            if (persistHomeLayoutTransaction(
                    context = context,
                    layout = transition.layout,
                    favoriteIds = updatedFavorites,
                    folders = transition.folders,
                )
            ) {
                favoriteIds = updatedFavorites
                homeFolders = transition.folders
                applyCommittedHomeLayout(transition.layout)
                Toast.makeText(context, tr("フォルダを解散しました", "Folder ungrouped"), Toast.LENGTH_SHORT).show()
                true
            } else {
                Toast.makeText(context, tr("フォルダを解散できませんでした", "Couldn't ungroup the folder"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    /** Adds catalog apps through the same transaction that updates folder membership and home ownership. */
    val addAppsToFolder: (HomeFolder, List<LaunchableApp>) -> Boolean = { folder, selectedApps ->
        val currentFolder = homeFolders.firstOrNull { it.id == folder.id }
        if (currentFolder == null) {
            Toast.makeText(context, tr("フォルダを変更できませんでした", "Couldn't change the folder"), Toast.LENGTH_SHORT).show()
            false
        } else {
            val currentMembers = currentFolder.memberIds.toSet()
            val ownedByOtherFolder = homeFolders
                .filterNot { it.id == currentFolder.id }
                .flatMap { it.memberIds }
                .toSet()
            val installedIds = installedApps.mapTo(mutableSetOf(), ::favoriteId)
            val newIds = selectedApps
                .asSequence()
                .map(::favoriteId)
                .filter { it in installedIds && it !in currentMembers && it !in ownedByOtherFolder }
                .distinct()
                .toList()
            if (newIds.isEmpty()) {
                Toast.makeText(context, tr("追加するアプリを選択してください", "Choose apps to add"), Toast.LENGTH_SHORT).show()
                false
            } else {
                val updatedFolders = homeFolders.map { candidate ->
                    if (candidate.id == currentFolder.id) {
                        candidate.copy(memberIds = candidate.memberIds + newIds)
                    } else {
                        candidate
                    }
                }
                // Any selected app that was already a direct home item leaves that visible slot
                // atomically as it becomes a folder member. New favorites stay out of both
                // orders until they are returned to Home from the folder menu.
                val updatedLayout = newIds.fold(currentHomeLayout()) { layout, id ->
                    removeHomeItemFromLayout(layout, id)
                }
                val updatedFavorites = favoriteIdsForHomeLayout(
                    layout = updatedLayout,
                    favoriteIds = favoriteIds + newIds,
                )
                if (persistHomeLayoutTransaction(
                        context = context,
                        layout = updatedLayout,
                        favoriteIds = updatedFavorites,
                        folders = updatedFolders,
                    )
                ) {
                    favoriteIds = updatedFavorites
                    homeFolders = updatedFolders
                    applyCommittedHomeLayout(updatedLayout)
                    true
                } else {
                    Toast.makeText(context, tr("アプリ追加を保存できませんでした", "Couldn't save the added apps"), Toast.LENGTH_SHORT).show()
                    false
                }
            }
        }
    }

    val reorderFolderMembers: (HomeFolder, List<String>) -> Boolean = { folder, memberIds ->
        val updated = reorderHomeFolderMembers(homeFolders, folder.id, memberIds)
        if (updated == null) {
            Toast.makeText(context, tr("アプリの並び順を変更できませんでした", "Couldn't reorder the apps"), Toast.LENGTH_SHORT).show()
            false
        } else if (updated == homeFolders) {
            true
        } else if (persistHomeLayoutTransaction(
                context = context,
                layout = currentHomeLayout(),
                folders = updated,
            )
        ) {
            homeFolders = updated
            true
        } else {
            Toast.makeText(context, tr("アプリの並び順を保存できませんでした", "Couldn't save the app order"), Toast.LENGTH_SHORT).show()
            false
        }
    }

    val returnFolderAppToHome: (HomeFolder, LaunchableApp) -> Boolean = { folder, app ->
        val appId = favoriteId(app)
        val currentFolder = homeFolders.firstOrNull { it.id == folder.id }
        val transition = returnAppFromHomeFolder(
            layout = currentHomeLayout(),
            folders = homeFolders,
            appId = appId,
        )
        if (currentFolder == null || appId !in currentFolder.memberIds ||
            transition == null || appId !in transition.layout.allIds
        ) {
            Toast.makeText(context, tr("アプリをホームへ戻せませんでした", "Couldn't move the app back to Home"), Toast.LENGTH_SHORT).show()
            false
        } else {
            val updatedFavorites = favoriteIdsForHomeLayout(
                layout = transition.layout,
                favoriteIds = favoriteIds,
            )
            if (persistHomeLayoutTransaction(
                    context = context,
                    layout = transition.layout,
                    favoriteIds = updatedFavorites,
                    folders = transition.folders,
                )
            ) {
                favoriteIds = updatedFavorites
                homeFolders = transition.folders
                applyCommittedHomeLayout(transition.layout)
                true
            } else {
                Toast.makeText(context, tr("アプリのホーム復帰を保存できませんでした", "Couldn't save moving the app back to Home"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    val requestPhotoSelection: (Boolean, Int, String) -> Unit = {
        addToHome,
        targetHomePage,
        widgetId,
    ->
        photoSelectionAddsWidget = addToHome
        photoSelectionHomePage = targetHomePage.coerceIn(0, homePages.count - 1)
        photoSelectionWidgetId = widgetId
        showWidgetSelector = false
        preferredWidgetPackage = null
        runCatching {
            photoPickerLauncher.launch(arrayOf("image/*", "video/*"))
        }.onFailure {
            photoSelectionAddsWidget = false
            photoSelectionWidgetId = null
            Toast.makeText(context, tr("画像または動画を選択できませんでした", "Couldn't choose the image or video"), Toast.LENGTH_SHORT).show()
        }
    }

    val addBuiltInWidget: (HomeWidget, Int) -> Unit = { widget, requestedTargetHomePage ->
        val targetHomePage = requestedTargetHomePage.coerceIn(0, homePages.count - 1)
        if (widget == HomeWidget.PHOTO) {
            // The widget is added only from the successful OpenDocument callback. In particular,
            // a picker cancellation cannot leave an empty PHOTO item on the board.
            requestPhotoSelection(
                true,
                targetHomePage,
                newPhotoWidgetHomeId(homePages.allIds),
            )
        } else {
            val currentLayout = currentHomeLayout()
            if (widget.id !in currentLayout.allIds) {
                val layout = addHomeItemToLayout(currentLayout, widget.id, targetHomePage)
                if (persistHomeLayoutTransaction(
                        context = context,
                        layout = layout,
                        widgetSizes = widgetSizeOverrides,
                        wideWidgetSizes = wideWidgetSizeOverrides,
                        folders = homeFolders,
                    )
                ) {
                    applyCommittedHomeLayout(layout)
                    Toast.makeText(context, tr("${widget.label}を追加しました", "Added ${widget.label}"), Toast.LENGTH_SHORT).show()
                } else {
                    Toast.makeText(context, tr("${widget.label}を保存できませんでした", "Couldn't save ${widget.label}"), Toast.LENGTH_SHORT).show()
                }
            }
            showWidgetSelector = false
            preferredWidgetPackage = null
        }
    }
    // Records are committed before the layout: a layout ID without a record renders nothing and
    // is dropped on the next edit, whereas the reverse order could show an unsaved tile.
    val saveWebLink: (WebLinkTile, Boolean, Int) -> Boolean = { link, isNew, requestedTargetHomePage ->
        val previous = readWebLinks(context)
        val updated = if (isNew) {
            previous + link
        } else {
            previous.map { if (it.homeId == link.homeId) link else it }
        }
        if (!saveWebLinks(context, updated)) {
            Toast.makeText(context, tr("Webリンクを保存できませんでした", "Couldn't save the web link"), Toast.LENGTH_SHORT).show()
            false
        } else {
            var committed = true
            if (isNew) {
                val layout = addHomeItemToLayout(
                    currentHomeLayout(),
                    link.homeId,
                    requestedTargetHomePage.coerceIn(0, homePages.count - 1),
                )
                if (persistHomeLayoutTransaction(
                        context = context,
                        layout = layout,
                        widgetSizes = widgetSizeOverrides,
                        wideWidgetSizes = wideWidgetSizeOverrides,
                        folders = homeFolders,
                    )
                ) {
                    applyCommittedHomeLayout(layout)
                } else {
                    committed = false
                    saveWebLinks(context, previous)
                }
            }
            if (committed) {
                webLinks = updated
                deleteUnusedWebLinkIcons(context, updated)
                Toast.makeText(
                    context,
                    if (isNew) tr("Webリンクを追加しました", "Added the web link") else tr("Webリンクを保存しました", "Saved the web link"),
                    Toast.LENGTH_SHORT,
                ).show()
            } else {
                Toast.makeText(context, tr("Webリンクを保存できませんでした", "Couldn't save the web link"), Toast.LENGTH_SHORT).show()
            }
            committed
        }
    }
    val removeWebLink: (WebLinkTile) -> Boolean = { link ->
        val updatedSizeMaps = removeHomeSizeIdFromMaps(
            narrow = HomeSizeMaps(widgetSizeOverrides = widgetSizeOverrides),
            wide = HomeSizeMaps(widgetSizeOverrides = wideWidgetSizeOverrides),
            id = link.homeId,
        )
        val updatedLayout = removeHomeItemFromLayout(currentHomeLayout(), link.homeId)
        if (!persistHomeLayoutTransaction(
                context = context,
                layout = updatedLayout,
                widgetSizes = updatedSizeMaps.first.widgetSizeOverrides,
                wideWidgetSizes = updatedSizeMaps.second.widgetSizeOverrides,
                folders = homeFolders,
            )
        ) {
            Toast.makeText(context, tr("Webリンクを削除できませんでした", "Couldn't remove the web link"), Toast.LENGTH_SHORT).show()
            false
        } else {
            applyCommittedHomeLayout(updatedLayout)
            widgetSizeOverrides = updatedSizeMaps.first.widgetSizeOverrides
            wideWidgetSizeOverrides = updatedSizeMaps.second.widgetSizeOverrides
            val remaining = readWebLinks(context).filterNot { it.homeId == link.homeId }
            // A failed record write leaves an orphan record without a home position; it is
            // invisible and is overwritten by the next successful save.
            if (saveWebLinks(context, remaining)) deleteUnusedWebLinkIcons(context, remaining)
            webLinks = remaining
            actionWidget = null
            Toast.makeText(context, tr("Webリンクを削除しました", "Removed the web link"), Toast.LENGTH_SHORT).show()
            true
        }
    }
    val removeBuiltInWidget: (HomeItem.Widget, Int) -> Boolean = { item, _ ->
        val widget = item.widget
        if (widget == HomeWidget.PHOTO) {
            // Remove every stale occurrence, not only the page reported by the current posture.
            // The wide canvas derives that owner from the narrow projection and it can be one
            // frame behind during a fold transition.
            val updatedSizeMaps = removeHomeSizeIdFromMaps(
                narrow = HomeSizeMaps(widgetSizeOverrides = widgetSizeOverrides),
                wide = HomeSizeMaps(widgetSizeOverrides = wideWidgetSizeOverrides),
                id = item.id,
            )
            val updatedSizes = updatedSizeMaps.first.widgetSizeOverrides
            val updatedWideSizes = updatedSizeMaps.second.widgetSizeOverrides
            val updatedLayout = removeHomeItemFromLayout(currentHomeLayout(), item.id)
            val removal = removePhotoWidgetAtomically(
                context = context,
                homePages = updatedLayout.toHomePages(),
                layout = updatedLayout,
                widgetSizes = updatedSizes,
                wideWidgetSizes = updatedWideSizes,
                widgetId = item.id,
                folders = homeFolders,
            )
            if (!removal.committed) {
                // Keep the action dialog and all in-memory state intact when the durable removal
                // fails; in particular, do not release the grant still referenced by the URI key.
                Toast.makeText(context, tr("フォトフレームを削除できませんでした", "Couldn't remove the photo frame"), Toast.LENGTH_SHORT).show()
                false
            } else {
                applyCommittedHomeLayout(updatedLayout)
                widgetSizeOverrides = updatedSizes
                wideWidgetSizeOverrides = updatedWideSizes
                photoUris = photoUris - item.id
                photoVideoMutes = photoVideoMutes - item.id
                removal.removedUri?.let { removedUri ->
                    if (removedUri !in photoUris.values) {
                        releasePhotoUriPermission(context, removedUri)
                    }
                }
                actionWidget = null
                Toast.makeText(context, tr("${widget.label}を削除しました", "Removed ${widget.label}"), Toast.LENGTH_SHORT).show()
                true
            }
        } else {
            val currentLayout = currentHomeLayout()
            val layout = removeHomeItemFromLayout(currentLayout, widget.id)
            if (layout != currentLayout) {
                val updatedSizeMaps = removeHomeSizeIdFromMaps(
                    narrow = HomeSizeMaps(widgetSizeOverrides = widgetSizeOverrides),
                    wide = HomeSizeMaps(widgetSizeOverrides = wideWidgetSizeOverrides),
                    id = widget.id,
                )
                val updatedSizes = updatedSizeMaps.first.widgetSizeOverrides
                val updatedWideSizes = updatedSizeMaps.second.widgetSizeOverrides
                if (persistHomeLayoutTransaction(
                        context = context,
                        layout = layout,
                        widgetSizes = updatedSizes,
                        wideWidgetSizes = updatedWideSizes,
                        folders = homeFolders,
                    )
                ) {
                    applyCommittedHomeLayout(layout)
                    widgetSizeOverrides = updatedSizes
                    wideWidgetSizeOverrides = updatedWideSizes
                    Toast.makeText(context, tr("${widget.label}を削除しました", "Removed ${widget.label}"), Toast.LENGTH_SHORT).show()
                    true
                } else {
                    Toast.makeText(context, tr("${widget.label}を削除できませんでした", "Couldn't remove ${widget.label}"), Toast.LENGTH_SHORT).show()
                    false
                }
            } else {
                // The item was already gone. Treat this as a successful no-op so the stale
                // action sheet can be closed without pretending a save occurred.
                true
            }
        }
    }

    val setPhotoVideoMute: (String, Boolean) -> Unit = { widgetId, muted ->
        val updatedMutes = photoVideoMutes + (widgetId to muted)
        if (savePhotoVideoMutes(context, updatedMutes)) {
            photoVideoMutes = updatedMutes
        } else {
            Toast.makeText(context, tr("ミュート設定を保存できませんでした", "Couldn't save the mute setting"), Toast.LENGTH_SHORT).show()
        }
    }
    val removeExternalWidget: (LauncherWidgetDescriptor) -> Boolean = { descriptor ->
        // The dialog may outlive a provider refresh. Never let a stale dialog delete a recycled
        // framework ID that now belongs to another provider; a stale action is a successful no-op
        // and the next composition will discard the obsolete board entry.
        val currentDescriptor = externalWidgets.firstOrNull {
            it.homeId == descriptor.homeId &&
                it.appWidgetId == descriptor.appWidgetId &&
                it.provider == descriptor.provider
        }
        if (currentDescriptor == null) {
            true
        } else {
            val currentLayout = currentHomeLayout()
            val updatedWidgets = externalWidgets.filterNot { it.appWidgetId == descriptor.appWidgetId }
            val layout = removeHomeItemFromLayout(currentLayout, descriptor.homeId)
            val updatedSizeMaps = removeHomeSizeIdFromMaps(
                narrow = HomeSizeMaps(widgetSizeOverrides = widgetSizeOverrides),
                wide = HomeSizeMaps(widgetSizeOverrides = wideWidgetSizeOverrides),
                id = descriptor.homeId,
            )
            val updatedSizes = updatedSizeMaps.first.widgetSizeOverrides
            val updatedWideSizes = updatedSizeMaps.second.widgetSizeOverrides
            if (updatedWidgets == externalWidgets &&
                layout == currentLayout &&
                updatedSizes == widgetSizeOverrides &&
                updatedWideSizes == wideWidgetSizeOverrides
            ) {
                true
            } else if (persistHomeLayoutTransaction(
                    context = context,
                    layout = layout,
                    widgetSizes = updatedSizes,
                    wideWidgetSizes = updatedWideSizes,
                    descriptors = updatedWidgets,
                    folders = homeFolders,
                )
            ) {
                (context as? MainActivity)?.deleteAppWidgetIdSafely(descriptor.appWidgetId)
                externalWidgets = updatedWidgets
                applyCommittedHomeLayout(layout)
                widgetSizeOverrides = updatedSizes
                wideWidgetSizeOverrides = updatedWideSizes
                actionWidget = null
                val removedLabel = descriptor.label.ifBlank { tr("ウィジェット", "Widget") }
                Toast.makeText(context, tr("${removedLabel}を削除しました", "Removed $removedLabel"), Toast.LENGTH_SHORT).show()
                true
            } else {
                Toast.makeText(context, tr("ウィジェットを削除できませんでした", "Couldn't remove the widget"), Toast.LENGTH_SHORT).show()
                false
            }
        }
    }

    val removePinnedShortcut: (ResolvedPinnedShortcut) -> Boolean = { shortcut ->
        // The action sheet may remain open while a package/profile callback refreshes the query.
        // Match the opaque instance ID and platform identity before removing anything so a stale
        // sheet can never delete a newly accepted duplicate.
        var localCommitFailed = false
        val removalCommit = synchronized(PinnedShortcutCleanupLock) {
            val currentRecords = readPinnedShortcutRecords(context)
            val persistedRecord = currentRecords.firstOrNull {
                it.instanceId == shortcut.record.instanceId &&
                    it.packageName == shortcut.record.packageName &&
                    it.shortcutId == shortcut.record.shortcutId &&
                    it.userSerial == shortcut.record.userSerial
            }
            if (persistedRecord == null) {
                null
            } else {
                val preferences = context.getSharedPreferences(
                    FavoritePreferencesName,
                    Context.MODE_PRIVATE,
                )
                // SharedPreferences.commit() can update its in-memory map before reporting a
                // disk failure. Snapshot every key touched by this removal so the failed attempt
                // cannot leave a half-written queue/record state for a lifecycle retry.
                val removalPreferenceSnapshot = listOf(
                    HomeLayoutKey,
                    HomePagesKey,
                    HomeOrderKey,
                    PinnedShortcutRecordsKey,
                    PendingPinnedShortcutUnpinsKey,
                ).map { key ->
                    key to (preferences.contains(key) to preferences.getString(key, null))
                }
                val removalRecord = persistedRecord
                val updatedRecords = currentRecords.filterNot {
                    it.instanceId == removalRecord.instanceId
                }
                val updatedPending = pendingPinnedShortcutUnpinsAfterRemoval(
                    currentRecords = currentRecords,
                    currentPending = readPendingPinnedShortcutUnpins(context),
                    removedRecord = removalRecord,
                )
                val updatedLayout = removeHomeItemFromLayout(
                    currentHomeLayout(),
                    removalRecord.homeId,
                )
                val localCommit = runCatching {
                    persistHomeLayoutTransaction(
                        context = context,
                        layout = updatedLayout,
                        pinnedShortcuts = updatedRecords,
                        pendingPinnedShortcutUnpins = updatedPending,
                        folders = homeFolders,
                    )
                }.getOrDefault(false)
                if (localCommit) {
                    PinnedShortcutLocalRemovalCommit(
                        record = removalRecord,
                        updatedRecords = updatedRecords,
                        pendingUnpins = updatedPending,
                        updatedLayout = updatedLayout,
                    )
                } else {
                    val rollbackEditor = preferences.edit()
                    removalPreferenceSnapshot.forEach { (key, snapshot) ->
                        val (wasPresent, rawValue) = snapshot
                        if (wasPresent) {
                            rollbackEditor.putString(key, rawValue)
                        } else {
                            rollbackEditor.remove(key)
                        }
                    }
                    // commit() restores the in-memory map before returning even when its disk
                    // write reports false. If it throws, apply() still restores that snapshot.
                    runCatching { rollbackEditor.commit() }
                        .onFailure { rollbackEditor.apply() }
                    localCommitFailed = true
                    null
                }
            }
        }
        if (removalCommit == null && localCommitFailed) {
            Toast.makeText(context, tr("ショートカットを削除できませんでした", "Couldn't remove the shortcut"), Toast.LENGTH_SHORT).show()
            false
        } else if (removalCommit == null) {
            actionPinnedShortcut = null
            true
        } else {
            pinnedShortcuts = pinnedShortcuts.filterNot {
                it.record.instanceId == removalCommit.record.instanceId
            }
            applyCommittedHomeLayout(removalCommit.updatedLayout)
            actionPinnedShortcut = null
            pendingPinnedShortcutCleanupRevision++
            Toast.makeText(context, tr("ショートカットをホームから削除しました", "Removed the shortcut from Home"), Toast.LENGTH_SHORT).show()
            true
        }
    }

    val previewHomeOrder: (Int, List<String>) -> Unit = { ownerPage, updated ->
        val normalized = updated.distinct()
        // Returning to the persisted order must clear an earlier preview instead of leaving the
        // stale transient list visible until drop.
        homePreviewPage = ownerPage
        homePreviewOrder = normalized.takeUnless { it == homePages[ownerPage] }
    }
    val commitHomeOrder: (Int, List<String>) -> Unit = { ownerPage, updated ->
        homePreviewPage = null
        homePreviewOrder = null
        val normalized = updated.distinct()
        val currentLayout = currentHomeLayout()
        val updatedLayout = homeLayoutAfterNarrowReorder(
            layout = currentLayout,
            page = ownerPage,
            order = normalized,
            separateWideOrder = currentSeparateWideHomeOrder.value,
        )
        val updatedHomePages = updatedLayout.toHomePages()
        if (updatedLayout != currentLayout) {
            // App favorites retain the same relative order as the committed home board.
            // Folder members are intentionally absent from the visible order but remain
            // favorites so a later reload can resolve them back into their folder.
            val orderedFavoriteIds = favoriteIdsForHomeLayout(
                layout = updatedLayout,
                favoriteIds = favoriteIds,
            )
            if (persistHomeLayoutTransaction(
                    context = context,
                    layout = updatedLayout,
                    favoriteIds = orderedFavoriteIds,
                    folders = homeFolders,
                )
            ) {
                applyCommittedHomeLayout(updatedLayout)
                favoriteIds = orderedFavoriteIds
            }
        }
    }
    val cancelHomeOrderPreview: (Int) -> Unit = { ownerPage ->
        if (homePreviewPage == ownerPage) {
            homePreviewPage = null
            homePreviewOrder = null
        }
    }

    BackHandler(enabled = showSettingsScreen) {
        showSettingsScreen = false
    }

    BackHandler(enabled = !showSettingsScreen) {
        val currentPresentation = launcherHomePresentationFor(
            currentPosture,
        )
        if (currentPresentation != LauncherHomePresentation.START_CANVAS &&
            page == LauncherPage.DRAWER &&
            drawerSearchFieldVisible(navigationVisible = true, searchOpen = drawerSearchOpen, query = query)
        ) {
            closeDrawerSearch()
        } else if (currentPresentation == LauncherHomePresentation.START_CANVAS &&
            page == LauncherPage.DRAWER
        ) {
            page = LauncherPage.HOME
            wideCanvasAnchor = LauncherDestination.HOME
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        } else if (page != LauncherPage.HOME) {
            navigateToDestination(
                destination = launcherHomeDestination(selectedHomePage),
                withHaptic = false,
                explicitHomeTap = false,
            )
            contextMode = ContextMode.GLANCE
        }
    }

    LaunchedEffect(
        folderExpansionSession?.folder?.id,
        homeFolders,
        page,
        currentPosture,
        lifecycleRefreshToken,
    ) {
        val session = folderExpansionSession ?: return@LaunchedEffect
        when {
            homeFolders.none { it.id == session.folder.id } -> {
                // The model is authoritative. If a folder is dissolved or removed while the
                // transient frame is alive, drop it immediately so the source cannot resurrect
                // a stale presentation.
                folderExpansionSession = null
            }
            session.lifecycleRefreshToken != lifecycleRefreshToken -> {
                // A resume refresh can replace the installed-app snapshot and home geometry.
                // The captured source rectangle is no longer authoritative after that boundary.
                folderExpansionSession = null
            }
            page != LauncherPage.HOME || session.posture != currentPosture -> {
                // Destination and posture changes invalidate root coordinates. Restore the source
                // immediately instead of animating toward a stale rectangle from the old layout.
                folderExpansionSession = null
            }
        }
    }

    LauncherSystemBarIcons(
        settingsVisible = showSettingsScreen && !onboardingVisible,
        wallpaperVisible = !onboardingVisible && folderExpansionSession == null,
    )
    LauncherGlassHost(modifier = Modifier.fillMaxSize()) {
        val glassEnabled = LocalLauncherGlass.current.enabled
        Box(
            modifier = Modifier
                .fillMaxSize()
                .launcherGlassBaseBackground(FiiLDABlack)
                .then(if (showSettingsScreen) Modifier.clearAndSetSemantics {} else Modifier),
        ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .then(
                    if (page == LauncherPage.HOME && !showSettingsScreen && folderExpansionSession == null) {
                        Modifier.homeBackgroundMenu(currentPosture) { openHomePageMenu() }
                    } else Modifier,
                )
                .padding(horizontal = LauncherHorizontalMargin),
        ) {
            BoxWithPosture(
                modifier = Modifier
                    .weight(1f)
                    // The top inset belongs to each surface's scrollable content. Keeping it out of
                    // this shared viewport lets HOME and DRAWER move behind the status bar without
                    // changing the viewport height when the active surface changes.
                    .windowInsetsPadding(
                        WindowInsets.safeDrawing.only(WindowInsetsSides.Horizontal),
                    ),
                content = { posture ->
                val homePresentation = launcherHomePresentationFor(posture)
                // Keep the tabs mounted behind the IME so its own animation reveals them,
                // instead of adding them only after the final keyboard frame.
                val navigationVisible = homePresentation != LauncherHomePresentation.START_CANVAS
                val navigationSafeBottom = WindowInsets.systemBars
                    .union(WindowInsets.displayCutout)
                    .only(WindowInsetsSides.Bottom)
                    .asPaddingValues()
                    .calculateBottomPadding()
                val navigationOcclusion = if (navigationVisible) {
                    if (navigationBarHeightPx > 0) {
                        with(LocalDensity.current) { navigationBarHeightPx.toDp() }
                    } else {
                        val barScale = contextBarScale(LocalConfiguration.current.screenWidthDp)
                        contextBarEstimatedHeight(barScale) + navigationSafeBottom
                    }
                } else {
                    0.dp
                }
                // A posture or destination change can produce one composition before the
                // cleanup effect runs. Do not hide the source or render an overlay from the old
                // root coordinate space during that frame.
                val activeFolderExpansionSession = folderExpansionSession?.takeIf {
                    it.posture == posture &&
                        it.lifecycleRefreshToken == lifecycleRefreshToken &&
                        page == LauncherPage.HOME
                }
                val postureChanged = previousPosture != null && previousPosture != posture
                val displayedHomePages = if (!postureChanged &&
                    homePreviewPage != null &&
                    homePreviewOrder != null
                ) {
                    homePages.withPage(homePreviewPage!!, homePreviewOrder!!)
                } else {
                    homePages
                }
                // A posture switch invalidates board geometry and any transient order. The
                // postureChanged branch above hides that transient frame immediately; this
                // side effect then clears the source state and shared drag lease before the next
                // stable composition.
                SideEffect {
                    if (previousPosture != posture) {
                        if (previousPosture != null) {
                            val fromPresentation = launcherHomePresentationFor(previousPosture!!)
                            val transition = mapLauncherPostureTransition(
                                from = fromPresentation,
                                to = homePresentation,
                                page = page,
                                wideAnchor = wideCanvasAnchor,
                                selectedHomePage = selectedHomePage,
                                wideHomeOwnerPage = wideHomeOwnerPage,
                                homePageCount = homePages.count,
                            )
                            val wasWide = fromPresentation == LauncherHomePresentation.START_CANVAS
                            if (!wasWide && homePresentation == LauncherHomePresentation.START_CANVAS) {
                                wideHomeOwnerPage = selectedHomePage.coerceIn(0, homePages.count - 1)
                            }
                            page = transition.page
                            selectedHomePage = transition.selectedHomePage
                            wideCanvasAnchor = transition.wideAnchor
                            // A drag preview is never a posture-level navigation state. Restore
                            // the last committed snapshot before the new surface is allowed to
                            // measure, so a transition cannot commit a stale order on drop.
                            wideHomeOrder = persistedWideHomeOrder
                            homePreviewPage = null
                            homePreviewOrder = null
                            homePreviewWideOrder = null
                            homeDragCoordinator.reset()
                        }
                        previousPosture = posture
                    }
                }
                var folderOverlayOrigin by remember { mutableStateOf(IntOffset.Zero) }
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .onGloballyPositioned { coordinates ->
                            val position = coordinates.positionInRoot()
                            val next = IntOffset(position.x.roundToInt(), position.y.roundToInt())
                            if (next != folderOverlayOrigin) folderOverlayOrigin = next
                        },
                ) {
                Box(modifier = Modifier.fillMaxSize()) {
                    androidx.compose.foundation.layout.BoxWithConstraints(
                        modifier = Modifier
                            .fillMaxSize()
                            // Content extends below the floating bar in every theme, with padding
                            // inside each scroll container, so it shows beside the capsule.
                            .clipToBoundsWithSideMargin()
                            .launcherGlassBaseBackground(FiiLDABlack),
                    ) {
                    val viewportWidthPx = with(LocalDensity.current) {
                        maxWidth.toPx().roundToInt()
                    }
                    val homeVisualTarget = launcherSurfaceLayerVisualTarget(
                        visiblePage = page,
                        layer = LauncherPage.HOME,
                        posture = posture,
                        viewportWidthPx = viewportWidthPx,
                        transparentBackground = glassEnabled,
                    )
                    val drawerVisualTarget = launcherSurfaceLayerVisualTarget(
                        visiblePage = page,
                        layer = LauncherPage.DRAWER,
                        posture = posture,
                        viewportWidthPx = viewportWidthPx,
                        transparentBackground = glassEnabled,
                    )
                    // Reset only animation values when posture or glass visibility rules change.
                    // Home and Drawer stay composed, while a hidden layer immediately adopts
                    // transparent-theme opacity instead of leaking its previous opaque state.
                    val animatedSurfaceStates = key(posture, glassEnabled) {
                        val surfaceTransitionSpec = spring<Float>(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        )
                        val animatedHomeAlpha = animateFloatAsState(
                            targetValue = homeVisualTarget.alpha,
                            animationSpec = surfaceTransitionSpec,
                            label = "home surface alpha",
                        )
                        val animatedHomeScale = animateFloatAsState(
                            targetValue = homeVisualTarget.scale,
                            animationSpec = surfaceTransitionSpec,
                            label = "home surface scale",
                        )
                        val animatedHomeBlurRadiusDp = animateFloatAsState(
                            targetValue = homeVisualTarget.blurRadiusDp,
                            animationSpec = surfaceTransitionSpec,
                            label = "home surface blur",
                        )
                        val animatedDrawerAlpha = animateFloatAsState(
                            targetValue = drawerVisualTarget.alpha,
                            animationSpec = surfaceTransitionSpec,
                            label = "drawer surface alpha",
                        )
                        val animatedDrawerScale = animateFloatAsState(
                            targetValue = drawerVisualTarget.scale,
                            animationSpec = surfaceTransitionSpec,
                            label = "drawer surface scale",
                        )
                        val animatedDrawerBlurRadiusDp = animateFloatAsState(
                            targetValue = drawerVisualTarget.blurRadiusDp,
                            animationSpec = surfaceTransitionSpec,
                            label = "drawer surface blur",
                        )
                        LauncherSurfaceAnimationStates(
                            homeAlpha = animatedHomeAlpha,
                            homeScale = animatedHomeScale,
                            homeBlurRadiusDp = animatedHomeBlurRadiusDp,
                            drawerAlpha = animatedDrawerAlpha,
                            drawerScale = animatedDrawerScale,
                            drawerBlurRadiusDp = animatedDrawerBlurRadiusDp,
                        )
                    }
                    // A posture change is a layout boundary. Snap wide content to the centered
                    // origin and snap narrow visuals back to their legacy settled form so an
                    // interrupted wide reveal cannot leak into the other posture.
                    val narrowFadeOnly = glassEnabled || posture == Posture.INNER_LANDSCAPE
                    val wide = posture == Posture.INNER_LANDSCAPE
                    val homeAlpha: () -> Float = { if (narrowFadeOnly) animatedSurfaceStates.homeAlpha.value else 1f }
                    val homeScale: () -> Float = { if (wide) animatedSurfaceStates.homeScale.value else 1f }
                    val homeBlurRadiusDp: () -> Float = { if (wide) animatedSurfaceStates.homeBlurRadiusDp.value else 0f }
                    val drawerAlpha: () -> Float = { if (narrowFadeOnly) animatedSurfaceStates.drawerAlpha.value else 1f }
                    val drawerScale: () -> Float = { if (wide) animatedSurfaceStates.drawerScale.value else 1f }
                    val drawerBlurRadiusDp: () -> Float = { if (wide) animatedSurfaceStates.drawerBlurRadiusDp.value else 0f }
                    val animatedHomeOffset = animateIntOffsetAsState(
                        targetValue = IntOffset(
                            x = homeVisualTarget.offsetPx,
                            y = 0,
                        ),
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        label = "home surface transition",
                    )
                    val animatedDrawerOffset = animateIntOffsetAsState(
                        targetValue = IntOffset(
                            x = drawerVisualTarget.offsetPx,
                            y = 0,
                        ),
                        animationSpec = spring(
                            dampingRatio = Spring.DampingRatioNoBouncy,
                            stiffness = Spring.StiffnessMediumLow,
                        ),
                        label = "drawer surface transition",
                    )
                    val reduceMotion = rememberReduceMotion()
                    val maxSurfaceBlurPx = with(LocalDensity.current) { MaxSurfaceMotionBlur.toPx() }
                    // The narrow Home/Drawer switch is a sideways slide; blur each surface by how
                    // far it is from its settled place. The wide posture keeps its own reveal blur.
                    val slideBlur: (() -> Int) -> Modifier = { offsetX ->
                        // As on Home pages, glass skips the surface blur: it would re-render
                        // every glass tile into an extra offscreen layer each frame.
                        if (reduceMotion || glassEnabled || posture == Posture.INNER_LANDSCAPE || viewportWidthPx <= 0) {
                            Modifier
                        } else {
                            Modifier.motionBlur {
                                maxSurfaceBlurPx * surfaceMotionBlurFraction(offsetX() / viewportWidthPx.toFloat())
                            }
                        }
                    }
                    val homeOffset: () -> IntOffset = { if (wide) IntOffset.Zero else animatedHomeOffset.value }
                    val drawerOffset: () -> IntOffset = { if (wide) IntOffset.Zero else animatedDrawerOffset.value }
                    // While its tiles leave, the wide app list stays fully shown above Home, without
                    // its backing so Home fades in behind it. Its glass scene copy still fades.
                    val wideDrawerHeld = wide && wideDrawerExiting && page == LauncherPage.HOME
                    // Home starts blurred under the leaving list and sharpens as its tiles pop in.
                    val homeVisualBlurRadiusDp: () -> Float = {
                        val reveal = if (wide && !reduceMotion) homeRevealBlurDp(wideHomeReveal.elapsed.value) else 0f
                        maxOf(homeBlurRadiusDp(), reveal)
                    }
                    val drawerVisualAlpha: () -> Float = { if (wideDrawerHeld) 1f else drawerAlpha() }
                    val drawerVisualScale: () -> Float = { if (wideDrawerHeld) 1f else drawerScale() }
                    val drawerVisualBlurRadiusDp: () -> Float = { if (wideDrawerHeld) 0f else drawerBlurRadiusDp() }
                    // The scene reads each layer's alpha while drawing and skips a transparent
                    // one, so a fade never recomposes the tiles. Membership changes only when the
                    // narrow slide moves a layer fully off screen.
                    val homeSceneVisible by remember(animatedSurfaceStates, viewportWidthPx, wide) {
                        derivedStateOf { kotlin.math.abs(homeOffset().x) < viewportWidthPx }
                    }
                    val drawerSceneVisible by remember(animatedSurfaceStates, viewportWidthPx, wide) {
                        derivedStateOf { kotlin.math.abs(drawerOffset().x) < viewportWidthPx }
                    }
                    val homeSceneAlpha = remember(animatedSurfaceStates) { homeAlpha }
                    val drawerSceneAlpha = remember(animatedSurfaceStates) { drawerAlpha }
                    val homeGeometry = remember(animatedSurfaceStates, posture, page) {
                        GlassGeometrySignal {
                            listOf("home", homeAlpha(), homeScale(), homeOffset(), homeVisualBlurRadiusDp())
                        }
                    }
                    val drawerGeometry = remember(animatedSurfaceStates, posture, page) {
                        GlassGeometrySignal {
                            listOf("drawer", drawerAlpha(), drawerScale(), drawerOffset(), drawerBlurRadiusDp())
                        }
                    }

                    // Both surfaces remain composed exactly once, with the current layer above.
                    // Opaque themes retain their backings; glass fades the inactive content and
                    // its scene contribution together so it cannot show through tile gaps.
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            // Only the visible layer reaches into the side margin; the hidden one
                            // sits slightly offset behind it and must not peek out there.
                            .clipToBoundsWithSideMargin(expand = page == LauncherPage.HOME)
                            .zIndex(launcherSurfaceLayerZIndex(page, LauncherPage.HOME))
                            .then(
                                if (posture == Posture.INNER_LANDSCAPE) {
                                    Modifier
                                } else {
                                    Modifier.launcherGlassBaseBackground(FiiLDABlack)
                                },
                            )
                            .then(
                                if (page == LauncherPage.HOME && activeFolderExpansionSession == null) {
                                    Modifier
                                } else {
                                    Modifier.clearAndSetSemantics {}
                                },
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .launcherSurfaceVisual(
                                    enabled = glassEnabled || posture == Posture.INNER_LANDSCAPE,
                                    alpha = homeAlpha,
                                    scale = homeScale,
                                    blurRadiusDp = homeVisualBlurRadiusDp,
                                )
                                .then(slideBlur { homeOffset().x })
                                .then(
                                    if (posture == Posture.INNER_LANDSCAPE) {
                                        Modifier.launcherGlassBaseBackground(FiiLDABlack)
                                    } else {
                                        Modifier
                                    },
                                )
                                .offset { homeOffset() },
                        ) {
                            Column(modifier = Modifier.fillMaxSize()) {
                                if (posture == Posture.INNER_LANDSCAPE) {
                                    WideSwitcherSpace()
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .fillMaxWidth()
                                        // StartCanvas has no footer in the wide posture. Preserve its
                                        // existing safe viewport while the sibling drawer can use the
                                        // full height and place its own trailing scroll padding.
                                        .then(
                                            if (posture == Posture.INNER_LANDSCAPE) {
                                                Modifier.windowInsetsPadding(
                                                    WindowInsets.systemBars
                                                        .union(WindowInsets.displayCutout)
                                                        .only(WindowInsetsSides.Bottom),
                                                )
                                            } else {
                                                Modifier
                                            },
                                        ),
                                ) {
                                    LauncherGlassSceneScope(
                                        enabled = navigationVisible && !showSettingsScreen &&
                                            activeFolderExpansionSession == null &&
                                            homeSceneVisible,
                                        alpha = homeSceneAlpha,
                                        zIndex = launcherSurfaceLayerZIndex(page, LauncherPage.HOME),
                                        geometryVersion = homeGeometry,
                                    ) {
                                    CompositionLocalProvider(
                                        LocalWebLinkTiles provides webLinks,
                                        LocalWideHomeReveal provides wideHomeReveal,
                                    ) {
                                    HomeSurface(
                                    posture = posture,
                                    isVisible = page == LauncherPage.HOME,
                                    navigationBottomPadding = navigationOcclusion,
                                    glassSceneEnabled = activeFolderExpansionSession == null,
                                    glassSceneZIndex = 0f,
                                    glassSceneGeometryVersion = homeGeometry,
                                    now = now,
                                    installedApps = installedApps,
                                    homePages = displayedHomePages,
                                    separateWideHomeOrder = separateWideHomeOrder,
                                    wideAppTileSizes = wideAppTileSizes,
                                    wideWidgetSizeOverrides = wideWidgetSizeOverrides,
                                    wideHomeOrder = if (!separateWideHomeOrder) {
                                        homePreviewWideOrder ?: currentHomeLayout().narrowOrder
                                    } else {
                                        wideHomeOrder
                                    },
                                    wideCanvasLastHomePosition = wideCanvasLastHomePosition,
                                    lifecycleRefreshToken = lifecycleRefreshToken,
                                    pagerState = homePagerState,
                                    selectedPackage = selectedPackage,
                                    appTileSizes = appTileSizes,
                                    appTileContentModes = appTileContentModes,
                                    appShortcuts = appShortcuts,
                                    notificationState = notificationState,
                                    widgetSizeOverrides = widgetSizeOverrides,
                                    pinnedShortcuts = pinnedShortcuts,
                                    homeFolders = homeFolders,
                                    // The renewed presentation is a bottom sheet, so keep its
                                    // source tile rendered beneath the scrim. The home layer is
                                    // still semantics-shielded while the overlay is active above.
                                    expandedFolderId = null,
                                    onFolderOpen = { folder, bounds ->
                                        folderExpansionSession = FolderExpansionSession(
                                            folder = folder,
                                            sourceBounds = bounds,
                                            overlayOrigin = folderOverlayOrigin,
                                            posture = posture,
                                            lifecycleRefreshToken = lifecycleRefreshToken,
                                        )
                                    },
                                    onWeather = { contextMode = ContextMode.WEATHER },
                                    onCalendar = { contextMode = ContextMode.CALENDAR },
                                    onMedia = { contextMode = ContextMode.MEDIA },
                                    photoUris = photoUris,
                                    photoVideoMutes = photoVideoMutes,
                                    onPhotoMuteChanged = setPhotoVideoMute,
                                    onPhotoPreview = { widgetId -> photoPreviewWidgetId = widgetId },
                                    onOpenApp = { app ->
                                        selectedPackage = app.packageIdentity()
                                        if (launchApp(context, app) != AppLaunchResult.STARTED) {
                                            onAppLaunchFailure()
                                        }
                                    },
                                    onOpenShortcut = { app, shortcut ->
                                        selectedPackage = app.packageIdentity()
                                        launchShortcut(context, app, shortcut)
                                    },
                                    onOpenPinnedShortcut = { shortcut ->
                                        selectedPackage = shortcut.record.packageName
                                        if (!launchPinnedShortcut(context, shortcut)) {
                                            Toast.makeText(
                                                context,
                                                tr("ショートカットを開けませんでした", "Couldn't open the shortcut"),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                            onAppLaunchFailure()
                                        }
                                    },
                                    onLongPressApp = { app, ownerPage, presentation ->
                                        actionApp = app
                                        actionAppHomePage = ownerPage
                                        actionAppPresentation = presentation
                                    },
                                    onLongPressWidget = { item, ownerPage, presentation ->
                                        actionWidget = item
                                        actionWidgetHomePage = ownerPage
                                        actionWidgetPresentation = presentation
                                    },
                                    onLongPressPinnedShortcut = { shortcut, _, _ ->
                                        actionPinnedShortcut = shortcut
                                    },
                                    onLongPressFolder = { folder -> actionFolderId = folder.id },
                                    appWidgetHost = appWidgetHost,
                                    appWidgetManager = appWidgetManager,
                                    externalWidgets = externalWidgets,
                                    homeDragCoordinator = homeDragCoordinator,
                                    onPreviewOrder = previewHomeOrder,
                                    onCommitOrder = commitHomeOrder,
                                    onCancelOrder = cancelHomeOrderPreview,
                                    onFolderDrop = { draggedId, targetId ->
                                        val transition = homeFolderDropTransition(
                                            layout = currentHomeLayout(),
                                            folders = homeFolders,
                                            draggedAppId = draggedId,
                                            targetId = targetId,
                                        )
                                        if (transition == null) {
                                            false
                                        } else if (!persistHomeLayoutTransaction(
                                                context = context,
                                                layout = transition.layout,
                                                favoriteIds = favoriteIds,
                                                folders = transition.folders,
                                            )
                                        ) {
                                            Toast.makeText(
                                                context,
                                                tr("フォルダを保存できませんでした", "Couldn't save the folder"),
                                                Toast.LENGTH_SHORT,
                                            ).show()
                                            false
                                        } else {
                                            homeFolders = transition.folders
                                            // Folder creation/removal changes item ownership, so
                                            // discard every presentation's transient reorder
                                            // projection before publishing the new committed layout.
                                            // A failed persistence path above intentionally retains
                                            // the preview for the normal cancel/rollback flow.
                                            homePreviewPage = null
                                            homePreviewOrder = null
                                            homePreviewWideOrder = null
                                            applyCommittedHomeLayout(transition.layout)
                                            true
                                        }
                                    },
                                    onPreviewWideOrder = { updated ->
                                        if (currentSeparateWideHomeOrder.value) {
                                            wideHomeOrder = updated.distinct()
                                        } else {
                                            homePreviewWideOrder = updated.distinct()
                                        }
                                    },
                                    onCommitWideOrder = { updated ->
                                        val currentLayout = currentHomeLayout()
                                        // Shared mode treats a reorder from either presentation as an
                                        // explicit synchronization event. Toggling the setting alone
                                        // never reaches this path, so a preserved independent order
                                        // remains available when the setting is re-enabled.
                                        val normalized = homeLayoutAfterWideReorder(
                                            layout = currentLayout,
                                            order = updated,
                                            separateWideOrder = currentSeparateWideHomeOrder.value,
                                        )
                                        homePreviewWideOrder = null
                                        val orderedFavoriteIds = favoriteIdsForHomeLayout(
                                            layout = normalized,
                                            favoriteIds = favoriteIds,
                                        )
                                        if (persistHomeLayoutTransaction(
                                                context = context,
                                                layout = normalized,
                                                favoriteIds = orderedFavoriteIds,
                                                folders = homeFolders,
                                            )
                                        ) {
                                            applyCommittedHomeLayout(normalized)
                                            favoriteIds = orderedFavoriteIds
                                        } else {
                                            wideHomeOrder = currentLayout.order
                                            // The v4 editor is transactional; restore the exact
                                            // pre-commit projection as well as the order if the commit
                                            // fails, instead of deriving ownership from the preview.
                                            homePages = currentLayout.toHomePages()
                                        }
                                    },
                                    onCancelWideOrder = {
                                        homePreviewWideOrder = null
                                        wideHomeOrder = persistedWideHomeOrder
                                    },
                                    onCanvasHomePositionChanged = { position ->
                                        wideCanvasLastHomePosition = position
                                    },
                                    onSwipePastLastPage = {
                                        navigateToDestination(
                                            destination = LauncherDestination.DRAWER,
                                            withHaptic = true,
                                            presentation = homePresentation,
                                        )
                                    },
                                    )
                                    }
                                    }
                                }
                            }
                        }
                        if (page != LauncherPage.HOME) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .hiddenSurfaceInteractionShield(),
                            )
                        }
                    }
                    Box(
                        modifier = Modifier
                            .fillMaxSize()
                            .clipToBoundsWithSideMargin(expand = page == LauncherPage.DRAWER || wideDrawerHeld)
                            .zIndex(if (wideDrawerHeld) 2f else launcherSurfaceLayerZIndex(page, LauncherPage.DRAWER))
                            .then(
                                if (posture == Posture.INNER_LANDSCAPE) {
                                    Modifier
                                } else {
                                    Modifier.launcherGlassBaseBackground(FiiLDABlack)
                                },
                            )
                            .then(
                                if (page == LauncherPage.DRAWER && activeFolderExpansionSession == null) {
                                    Modifier
                                } else {
                                    Modifier.clearAndSetSemantics {}
                                },
                            ),
                    ) {
                        Box(
                            modifier = Modifier
                                .fillMaxSize()
                                .launcherSurfaceVisual(
                                    enabled = glassEnabled || posture == Posture.INNER_LANDSCAPE,
                                    alpha = drawerVisualAlpha,
                                    scale = drawerVisualScale,
                                    blurRadiusDp = drawerVisualBlurRadiusDp,
                                )
                                .then(slideBlur { drawerOffset().x })
                                .then(
                                    if (posture == Posture.INNER_LANDSCAPE && !wideDrawerHeld) {
                                        Modifier.launcherGlassBaseBackground(FiiLDABlack)
                                    } else {
                                        Modifier
                                    },
                                )
                                .offset { drawerOffset() },
                        ) {
                            LauncherGlassSceneScope(
                                enabled = !showSettingsScreen &&
                                    activeFolderExpansionSession == null &&
                                    drawerSceneVisible,
                                alpha = drawerSceneAlpha,
                                zIndex = if (wideDrawerHeld) 2f else launcherSurfaceLayerZIndex(page, LauncherPage.DRAWER),
                                geometryVersion = drawerGeometry,
                            ) {
                            AppDrawer(
                                posture = posture,
                                query = query,
                                apps = filteredApps,
                                // Reserve the tab height throughout IME motion so search never
                                // drops below its resting position.
                                navigationBottomPadding = navigationOcclusion,
                                searchController = drawerSearchController,
                                allowSearchTargetPickerWhenInactive = showSettingsScreen,
                                selectedPackage = selectedPackage,
                                resetRequest = drawerResetRequest,
                                searchFieldVisible = drawerSearchFieldVisible(
                                    navigationVisible = navigationVisible,
                                    searchOpen = drawerSearchOpen,
                                    query = query,
                                ),
                                searchFocusRequest = drawerSearchFocusRequest,
                                onQueryChange = { query = it },
                                onLongPressApp = {
                                    actionApp = it
                                    actionAppHomePage = null
                                    actionAppPresentation = HomeSizePresentation.NARROW
                                },
                                onOpenApp = { app ->
                                    selectedPackage = app.packageIdentity()
                                    if (launchApp(context, app) != AppLaunchResult.STARTED) {
                                        onAppLaunchFailure()
                                    }
                                },
                                wideRevealKey = wideDrawerRevealKey,
                                wideExitKey = wideDrawerExitKey,
                                onWideExitFinished = { wideDrawerExiting = false },
                                onSwipeToHome = if (homePresentation == LauncherHomePresentation.PAGER) {
                                    {
                                        navigateToDestination(
                                            destination = launcherHomeDestination(selectedHomePage),
                                            withHaptic = true,
                                            presentation = homePresentation,
                                        )
                                    }
                                } else {
                                    null
                                },
                            )
                            }
                        }
                        if (page != LauncherPage.DRAWER) {
                            Box(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .hiddenSurfaceInteractionShield(),
                            )
                        }
                    }
                    }
                    if (posture == Posture.INNER_LANDSCAPE) {
                        WideSwitcher(
                            page = page,
                            onToggleWideSurface = {
                                navigateToDestination(
                                    destination = wideHeaderTargetDestination(page),
                                    withHaptic = true,
                                    presentation = LauncherHomePresentation.START_CANVAS,
                                )
                            },
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .then(
                                    if (activeFolderExpansionSession == null) {
                                        Modifier
                                    } else {
                                        Modifier.clearAndSetSemantics {}
                                    },
                                ),
                        )
                    }
                    if (navigationVisible) {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .align(Alignment.BottomCenter)
                                .onSizeChanged { measured ->
                                    if (navigationBarHeightPx != measured.height) {
                                        navigationBarHeightPx = measured.height
                                    }
                                }
                                .windowInsetsPadding(
                                    WindowInsets.systemBars
                                        .union(WindowInsets.displayCutout)
                                        .only(WindowInsetsSides.Bottom + WindowInsetsSides.Horizontal),
                                )
                                .then(
                                    if (activeFolderExpansionSession == null) {
                                        Modifier
                                    } else {
                                        Modifier.clearAndSetSemantics {}
                                    },
                                ),
                        ) {
                            ContextBar(
                                destination = launcherDestinationFor(
                                    page = page,
                                    selectedHomePage = selectedHomePage,
                                    presentation = homePresentation,
                                ),
                                presentation = homePresentation,
                                selectedHomePage = selectedHomePage,
                                homePageCount = homePages.count,
                                searchActive = page == LauncherPage.DRAWER && drawerSearchFieldVisible(
                                    navigationVisible = true,
                                    searchOpen = drawerSearchOpen,
                                    query = query,
                                ),
                                glassSceneEnabled = activeFolderExpansionSession == null,
                                glassGeometryVersion = "navigation-$posture-$page-$homePresentation-$navigationBarHeightPx",
                                onSelect = { destination ->
                                    navigateToDestination(
                                        destination = destination,
                                        withHaptic = true,
                                        presentation = homePresentation,
                                        explicitHomeTap = true,
                                    )
                                },
                                onHomeLongPress = { openHomePageMenu() },
                                onSearch = { toggleDrawerSearch(homePresentation) },
                            )
                        }
                    }
                }
                }
            },
            )
            Spacer(modifier = Modifier.height(6.dp))
        }
        folderExpansionSession
            ?.takeIf {
                it.posture == currentPosture &&
                    it.lifecycleRefreshToken == lifecycleRefreshToken &&
                    page == LauncherPage.HOME
            }
            ?.let { session ->
                val currentFolder = homeFolders.firstOrNull { it.id == session.folder.id }
                if (currentFolder != null) {
                    val appById = installedApps.associateBy(::favoriteId)
                    FolderExpansionOverlay(
                        modifier = Modifier.fillMaxSize(),
                        session = session.copy(folder = currentFolder),
                        apps = currentFolder.memberIds.mapNotNull(appById::get),
                        onOpenApp = { app ->
                            folderExpansionSession = session.copy(isOpen = false)
                            selectedPackage = app.packageIdentity()
                            if (launchApp(context, app) != AppLaunchResult.STARTED) {
                                onAppLaunchFailure()
                            }
                        },
                        onLongPressApp = { app ->
                            actionApp = app
                            actionAppHomePage = currentHomeLayout().pageOf(currentFolder.id)
                            actionAppPresentation = if (currentPosture == Posture.INNER_LANDSCAPE) {
                                HomeSizePresentation.WIDE
                            } else HomeSizePresentation.NARROW
                        },
                        onDismiss = {
                            if (session.isOpen) {
                                folderExpansionSession = session.copy(isOpen = false)
                            }
                        },
                        onFinishedClosing = {
                            val current = folderExpansionSession
                            if (current != null &&
                                current.folder.id == session.folder.id &&
                                !current.isOpen
                            ) {
                                folderExpansionSession = null
                            }
                        },
                    )
                }
            }
        }
    }

    val pageActions = HomePageActions(
        pages = homePages,
        mainPage = mainHomePage,
        saving = homePageChangePending,
        add = { done -> changeHomePages(onFinished = done) },
        remove = { page, done -> changeHomePages(removedPage = page, onFinished = done) },
        move = { move, done -> changeHomePages(move = move) { if (it != null) done() } },
        setMain = { page ->
            setMainHomePage(context, page)
            mainHomePage = page
        },
    )
    backgroundMenuPage?.let { targetPage ->
        HomePageActionDialog(
            page = targetPage.coerceIn(0, homePages.count - 1),
            pageActions = pageActions,
            onHomePageSelected = { page ->
                if (backgroundMenuPage != null) {
                    backgroundMenuPage = page
                    selectedHomePage = page
                    wideHomeOwnerPage = page
                }
            },
            onDismiss = { backgroundMenuPage = null },
            onOpenSettings = {
                backgroundMenuPage = null
                showSettingsScreen = true
            },
            onAddWidget = {
                backgroundMenuPage = null
                openWidgetPicker(targetPage)
            },
            onAddHomePage = {
                changeHomePages { added ->
                    if (added != null) {
                        if (currentPosture == Posture.INNER_LANDSCAPE) wideHomeOwnerPage = added
                        backgroundMenuPage = null
                    }
                }
            },
        )
    }

    actionApp?.let { app ->
        val actionAppId = favoriteId(app)
        val currentActionAppHomePage = currentHomeLayout()
            .takeIf {
                actionAppId in favoriteIds &&
                    actionAppId in it.allIds &&
                    installedApps.any { installed -> favoriteId(installed) == actionAppId }
            }
            ?.pageOf(actionAppId)
        val actionAppSizes = currentHomeSizeMaps(currentActionAppPresentation.value)
        AppActionDialog(
            app = app,
            isFavorite = favoriteIds.contains(actionAppId),
            tileSize = actionAppSizes.appTileSizes[actionAppId] ?: AppTileSize.SMALL,
            contentMode = appTileContentModeFor(actionAppId, appTileContentModes),
            notificationCount = projectFavoriteNotifications(
                notifications = notificationState.snapshots,
                favoritePackages = setOf(app.notificationPackageKey()),
            )[app.notificationPackageKey()].orEmpty().size,
            notificationAccessGranted = notificationListenerAccessGranted(context),
            canUninstall = canUninstallApp(context, app),
            initialTargetHomePage = actionAppHomePage ?: selectedHomePage,
            currentHomePage = currentActionAppHomePage,
            pageActions = pageActions,
            onDismiss = { actionApp = null },
            onOpenAppInfo = {
                if (openAppDetails(context, app) == AppLaunchResult.STARTED) actionApp = null
            },
            onOpenSettings = {
                actionApp = null
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                showSettingsScreen = true
            },
            onAddFavorite = { targetHomePage ->
                addFavorite(app, targetHomePage)
            },
            onMoveFavorite = { targetHomePage ->
                moveFavorite(app, targetHomePage)
            },
            onRemoveFavorite = {
                removeFavorite(app)
            },
            onUninstall = {
                uninstallApp(context, app) == AppLaunchResult.STARTED
            },
            onSetTileSize = { size ->
                setAppTileSize(app, size)
            },
            onSetContentMode = { mode ->
                setAppTileContentMode(app, mode)
            },
            onOpenNotificationSettings = {
                runCatching {
                    context.startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                }.onFailure {
                    Toast.makeText(context, tr("通知へのアクセス設定を開けませんでした", "Couldn't open notification access settings"), Toast.LENGTH_SHORT).show()
                }
            },
            onAddWidget = { targetHomePage ->
                openWidgetPicker(targetHomePage, app.packageName)
                true
            },
        )
    }

    homeFolders.firstOrNull { it.id == actionFolderId }?.let { folder ->
        val dismiss = { actionFolderId = null }
        ActionMenuSheet(onDismiss = dismiss) {
            FolderActionMenu(
                folder = folder,
                posture = currentPosture,
                installedApps = installedApps,
                folders = homeFolders,
                onDismiss = dismiss,
                loadingCover = coverTarget != null,
                onShowLabel = { changeFolderAppearance(folder, folder.copy(showLabel = it)) },
                onPickCover = {
                    coverTarget = serializeHomeFolders(listOf(folder))
                    try {
                        coverPicker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
                    } catch (_: RuntimeException) {
                        coverTarget = null
                        Toast.makeText(context, tr("画像の選択画面を開けませんでした", "Couldn't open the photo picker"), Toast.LENGTH_SHORT).show()
                    }
                },
                onRemoveCover = { changeFolderAppearance(folder, folder.copy(coverId = null)) },
                onSetSize = { size -> setFolderSize(folder, size) },
                onRename = { name -> renameFolder(folder, name) },
                onAddApps = { apps -> addAppsToFolder(folder, apps) },
                onReorder = { order -> reorderFolderMembers(folder, order) },
                onRemoveApp = { app ->
                    val removed = returnFolderAppToHome(folder, app)
                    if (removed && folder.memberIds.size == 1) dismiss()
                    removed
                },
                onDissolve = { dissolveFolder(folder) },
            )
        }
    }

    actionWidget?.let { item ->
        val actionWidgetSizes = currentHomeSizeMaps(currentActionWidgetPresentation.value)
        val currentSize = when (item) {
            is HomeItem.Widget -> actionWidgetSizes.widgetSizeOverrides[item.id]
                ?.takeUnless { it.isAuto }
                ?: WidgetSizeChoice.ROW_2_COLUMN_2
            is HomeItem.ExternalWidget -> actionWidgetSizes.widgetSizeOverrides[item.id]
                ?: WidgetSizeChoice.AUTO
            is HomeItem.WebLink -> actionWidgetSizes.widgetSizeOverrides[item.id]
                ?.takeUnless { it.isAuto }
                ?: WidgetSizeChoice.ROW_1_COLUMN_1
            is HomeItem.App -> null
            is HomeItem.PinnedShortcut -> null
            is HomeItem.Folder -> null
        }
        val currentActionWidgetLayoutPage = currentHomeLayout()
            .takeIf { item.id in it.allIds }
            ?.pageOf(item.id)
        if (currentSize != null) {
            WidgetActionDialog(
                label = when (item) {
                    is HomeItem.Widget -> item.widget.label
                    is HomeItem.ExternalWidget -> item.descriptor.label.ifBlank { tr("ウィジェット", "Widget") }
                    is HomeItem.App -> tr("ウィジェット", "Widget")
                    is HomeItem.PinnedShortcut -> tr("ショートカット", "Shortcut")
                    is HomeItem.Folder -> tr("フォルダ", "Folder")
                    is HomeItem.WebLink -> item.link.label.ifBlank { defaultWebLinkLabel(item.link.url) }
                },
                subtitle = if (item is HomeItem.WebLink) tr("Webリンク", "Web link") else tr("ウィジェット", "Widget"),
                headerIcon = if (item is HomeItem.WebLink) Icons.Outlined.Link else Icons.Outlined.Widgets,
                currentSize = currentSize,
                includeAuto = item is HomeItem.ExternalWidget,
                onEdit = if (item is HomeItem.Widget && item.widget == HomeWidget.PHOTO) {
                    {
                        actionWidget = null
                        requestPhotoSelection(false, actionWidgetHomePage, item.id)
                    }
                } else if (item is HomeItem.WebLink) {
                    {
                        actionWidget = null
                        webLinkEditor = WebLinkEditorRequest(item.link, actionWidgetHomePage)
                    }
                } else {
                    null
                },
                availableSizes = when (item) {
                    is HomeItem.Widget -> if (item.widget == HomeWidget.PHOTO) {
                        PhotoWidgetSizeChoices
                    } else {
                        FixedWidgetSizeChoices
                    }
                    is HomeItem.WebLink -> PhotoWidgetSizeChoices
                    else -> FixedWidgetSizeChoices
                },
                currentHomePage = currentActionWidgetLayoutPage,
                pageActions = pageActions,
                onMove = { targetHomePage ->
                    moveHomeItem(
                        item.id,
                        targetHomePage,
                        tr("このウィジェットは移動できなくなりました", "This widget can no longer be moved"),
                    )
                },
                onDismiss = { actionWidget = null },
                onOpenSettings = {
                    actionWidget = null
                    focusManager.clearFocus(force = true)
                    keyboardController?.hide()
                    showSettingsScreen = true
                },
                onSetSize = { choice ->
                    val ownerPage = currentActionWidgetHomePage.value
                    val itemStillPresent = item.id in homePages[ownerPage] && when (item) {
                        is HomeItem.Widget -> true
                        is HomeItem.ExternalWidget -> externalWidgets.any {
                            it.homeId == item.id && it.provider == item.descriptor.provider
                        } && runCatching {
                            appWidgetManager.getAppWidgetInfo(item.descriptor.appWidgetId)
                                ?.provider
                                ?.flattenToString() == item.descriptor.provider
                        }.getOrDefault(false)
                        is HomeItem.WebLink -> webLinks.any { it.homeId == item.id }
                        is HomeItem.App -> false
                        is HomeItem.PinnedShortcut -> false
                        is HomeItem.Folder -> false
                    }
                    if (!itemStillPresent) {
                        Toast.makeText(
                            context,
                            tr("このウィジェットは利用できないため、サイズを変更できません", "This widget is unavailable, so its size can't be changed"),
                            Toast.LENGTH_SHORT,
                        ).show()
                        false
                    } else {
                        val updatedSizeMaps = updateHomeWidgetSize(
                            narrow = currentNarrowHomeSizes.value,
                            wide = currentWideHomeSizes.value,
                            id = item.id,
                            choice = choice,
                            builtIn = item is HomeItem.Widget,
                            presentation = currentActionWidgetPresentation.value,
                            separateWideOrder = currentSeparateWideHomeOrder.value,
                        )
                        if (updatedSizeMaps.first != currentNarrowHomeSizes.value ||
                            updatedSizeMaps.second != currentWideHomeSizes.value
                        ) {
                            if (persistHomeLayoutTransaction(
                                    context = context,
                                    layout = currentHomeLayout(),
                                    widgetSizes = updatedSizeMaps.first.widgetSizeOverrides,
                                    wideWidgetSizes = updatedSizeMaps.second.widgetSizeOverrides,
                                    folders = homeFolders,
                                )
                            ) {
                                widgetSizeOverrides = updatedSizeMaps.first.widgetSizeOverrides
                                wideWidgetSizeOverrides = updatedSizeMaps.second.widgetSizeOverrides
                                true
                            } else {
                                Toast.makeText(
                                    context,
                                    tr("ウィジェットサイズを保存できませんでした", "Couldn't save the widget size"),
                                    Toast.LENGTH_SHORT,
                                ).show()
                                false
                            }
                        } else {
                            true
                        }
                    }
                },
                onRemove = when (item) {
                    is HomeItem.Widget -> { { removeBuiltInWidget(item, actionWidgetHomePage) } }
                    is HomeItem.ExternalWidget -> { { removeExternalWidget(item.descriptor) } }
                    is HomeItem.App -> { { true } }
                    is HomeItem.PinnedShortcut -> { { removePinnedShortcut(item.shortcut) } }
                    is HomeItem.Folder -> { { true } }
                    is HomeItem.WebLink -> { { removeWebLink(item.link) } }
                },
            )
        }
    }

    actionPinnedShortcut?.let { shortcut ->
        PinnedShortcutActionDialog(
            shortcut = shortcut,
            onDismiss = { actionPinnedShortcut = null },
            onOpen = {
                if (launchPinnedShortcut(context, shortcut)) {
                    actionPinnedShortcut = null
                } else {
                    Toast.makeText(
                        context,
                        tr("ショートカットを開けませんでした", "Couldn't open the shortcut"),
                        Toast.LENGTH_SHORT,
                    ).show()
                    onAppLaunchFailure()
                }
            },
            onOpenSettings = {
                actionPinnedShortcut = null
                focusManager.clearFocus(force = true)
                keyboardController?.hide()
                showSettingsScreen = true
            },
            onRemove = { removePinnedShortcut(shortcut) },
        )
    }

    webLinkEditor?.let { request ->
        WebLinkEditorDialog(
            request = request,
            onDismiss = {
                webLinkEditor = null
                // An image picked for an abandoned edit is no longer referenced.
                deleteUnusedWebLinkIcons(context, readWebLinks(context))
            },
            onSave = { link, isNew -> saveWebLink(link, isNew, request.targetHomePage) },
        )
    }

    if (showSettingsScreen) {
        SettingsScreen(
            previewApps = installedApps,
            posture = currentPosture,
            searchController = drawerSearchController,
            autoAddInstalledApps = autoAddInstalledAppsSince > 0L,
            onAutoAddInstalledAppsChange = { enabled ->
                if (!autoAddSettingPending && enabled != (autoAddInstalledAppsSince > 0L)) {
                    autoAddSettingPending = true
                    val enabledSince = if (enabled) System.currentTimeMillis().coerceAtLeast(1L) else 0L
                    homePageScope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            runCatching { saveAutoAddInstalledAppsSince(context, enabledSince) }.getOrDefault(false)
                        }
                        autoAddSettingPending = false
                        if (saved) {
                            autoAddInstalledAppsSince = enabledSince
                        } else {
                            Toast.makeText(context, tr("自動追加の設定を保存できませんでした", "Couldn't save the automatic addition setting"), Toast.LENGTH_SHORT).show()
                        }
                    }
                }
            },
            onBackupRestored = {
                mainHomePage = readMainHomePage(context)
                webLinks = readWebLinks(context)
                autoAddInstalledAppsSince = readAutoAddInstalledAppsSince(context)
                launcherStateLoaded = false
                backupReloadToken++
            },
            onBack = { showSettingsScreen = false },
        )
    }

    if (showWidgetSelector) {
        val providerGroups = remember(showWidgetSelector, lifecycleRefreshToken) {
            widgetPickerGroups(context, appWidgetManager)
        }
        WidgetSelectorDialog(
            availableBuiltIns = HomeWidget.values().filter {
                it == HomeWidget.PHOTO || it.id !in homePages.allIds
            },
            providerGroups = providerGroups,
            preferredPackage = preferredWidgetPackage,
            selectedHomePage = widgetPickerHomePage,
            pageActions = pageActions,
            onHomePageSelected = { targetHomePage ->
                widgetPickerHomePage = targetHomePage.coerceIn(0, homePages.count - 1)
            },
            onBuiltIn = { widget, targetHomePage ->
                // Pass the selector value at the actual item click. This keeps a page change from
                // being lost when a built-in opens the asynchronous photo picker.
                addBuiltInWidget(widget, targetHomePage)
            },
            onWebLink = { targetHomePage ->
                showWidgetSelector = false
                preferredWidgetPackage = null
                webLinkEditor = WebLinkEditorRequest(
                    existing = null,
                    targetHomePage = targetHomePage.coerceIn(0, homePages.count - 1),
                )
            },
            onExternal = { provider, targetHomePage ->
                showWidgetSelector = false
                preferredWidgetPackage = null
                onPickExternalWidget(
                    provider,
                    targetHomePage.coerceIn(0, homePages.count - 1),
                )
            },
            onDismiss = {
                showWidgetSelector = false
                preferredWidgetPackage = null
            },
        )
    }

    photoPreviewWidgetId?.let { widgetId ->
        PhotoPreviewDialog(
            uriString = photoUris[widgetId],
            isMuted = photoVideoMutes[widgetId] ?: true,
            onDismiss = { photoPreviewWidgetId = null },
        )
    }
}

@Composable
private fun BoxWithPosture(
    modifier: Modifier,
    content: @Composable (Posture) -> Unit,
) {
    // LocalConfiguration follows window resize/configuration changes and reports the activity
    // window bounds. BoxWithConstraints below is intentionally retained for layout, but must not
    // classify posture from its reduced content height (header, bars, and insets are already gone).
    val configuration = LocalConfiguration.current
    val posture = launcherPostureForWindow(
        widthDp = configuration.screenWidthDp,
        heightDp = configuration.screenHeightDp,
    )
    androidx.compose.foundation.layout.BoxWithConstraints(
        modifier = modifier
            .fillMaxWidth()
            .clipToBoundsWithSideMargin(),
    ) {
        content(posture)
    }
}

private fun launcherHomePresentationFor(posture: Posture): LauncherHomePresentation =
    if (posture == Posture.INNER_LANDSCAPE) {
        LauncherHomePresentation.START_CANVAS
    } else {
        LauncherHomePresentation.PAGER
    }

/** Plain (non-snapshot) flag: reading it must not restart the settled-page effect. */
private class HomePagerTargetGuard {
    var active = false

    /** The page most recently reported by the pager itself, consumed by the target effect. */
    var fromPager: Int? = null
}

