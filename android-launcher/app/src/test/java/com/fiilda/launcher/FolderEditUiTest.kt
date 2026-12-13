package com.fiilda.launcher

import android.graphics.Color
import android.graphics.Insets
import android.graphics.drawable.ColorDrawable
import android.os.Looper
import android.view.View
import android.view.WindowInsets
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.size
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntRect
import androidx.compose.ui.unit.dp
import androidx.core.view.allViews
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowDialog

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "ja-rJP-w390dp-h840dp")
class FolderEditUiTest {
    private val app = LaunchableApp("example", "Main", "Example", ColorDrawable(Color.BLUE), Color.BLUE, Color.WHITE)

    @Test
    @Config(sdk = [33], qualifiers = "ja-rJP-w360dp-h780dp")
    fun changingTheCoverPreservesTheLabelChoice() {
        val folder = mutableStateOf(HomeFolder("folder:1", "仕事", listOf(favoriteId(app))))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            controller.get().setContent {
                MaterialTheme {
                    Column {
                        FolderAppearanceControls(
                            folder = folder.value,
                            loadingCover = false,
                            onShowLabel = { folder.value = folder.value.copy(showLabel = it) },
                            onPickCover = { folder.value = folder.value.copy(coverId = MissingFolderCover) },
                            onRemoveCover = { folder.value = folder.value.copy(coverId = null) },
                        )
                    }
                }
            }
            advanceFrames()
            val menu = controller.get().window.decorView
            menu.clickText("表示")
            assertTrue(folder.value.showLabel)
            menu.clickText("画像を選ぶ")
            assertFalse(folder.value.showsPreview)
            assertNotNull(menu.findText("画像を変更"))
            menu.clickText("画像を外して中身を表示")
            assertTrue(folder.value.showsPreview)
            assertTrue(folder.value.showLabel)
            menu.clickText("非表示")
            assertFalse(folder.value.showLabel)
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    @Config(sdk = [35], qualifiers = "ja-rJP-w820dp-h700dp-land")
    fun coveredLargeFolderHidesDirectLaunchAndCanShowItsOwnName() {
        val folder = mutableStateOf(HomeFolder("folder:1", "仕事", listOf(favoriteId(app)), HomeFolderSize.LARGE))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    Box(Modifier.size(160.dp)) {
                        FolderTile(folder.value, listOf(app), directLaunchEnabled = true, onOpenApp = {}, onOpenFolder = {})
                    }
                }
            }
            val root = activity.window.decorView
            advanceFrames()
            assertNull(root.findText("仕事"))
            assertNotNull(root.findDescription("アプリ、Example"))
            folder.value = folder.value.copy(coverId = MissingFolderCover, showLabel = true)
            advanceFrames()
            assertNotNull(root.findText("仕事"))
            assertNull(root.findDescription("アプリ、Example"))
            assertNull(root.findDescription("仕事を開く"))
            folder.value = folder.value.copy(coverId = null)
            advanceFrames()
            assertNotNull(root.findDescription("アプリ、Example"))
            assertNotNull(root.findText("仕事"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun openedFolderShowsOnlyAppsAndKeepsTheirTapAndLongPressActions() {
        val session = FolderExpansionSession(
            folder = HomeFolder("folder:1", "仕事", listOf(favoriteId(app))),
            sourceBounds = IntRect(0, 0, 80, 80),
            overlayOrigin = IntOffset.Zero,
            posture = Posture.COVER,
            lifecycleRefreshToken = 0,
        )
        var openedApp: LaunchableApp? = null
        var selectedApp: LaunchableApp? = null
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalAppLabelOverrides provides mapOf(favoriteId(app) to false)) {
                        FolderExpansionOverlay(
                            session = session,
                            apps = listOf(app),
                            onOpenApp = { openedApp = it },
                            onLongPressApp = { selectedApp = it },
                            onDismiss = {},
                            onFinishedClosing = {},
                        )
                    }
                }
            }
            advanceFrames()
            val sheet = activity.window.decorView
            assertNotNull(sheet.findText("仕事"))
            assertNull(sheet.findText("編集"))
            assertNull(sheet.findText("アプリを追加"))
            assertNull(sheet.findText("アプリを整理"))
            assertNull(sheet.findText("フォルダを解散"))
            assertNull(sheet.findText("Example"))
            val member = requireNotNull(sheet.findDescription("アプリ、Example"))
            assertTrue(member.config[SemanticsActions.OnClick].action?.invoke() == true)
            assertEquals(app, openedApp)
            assertTrue(member.config[SemanticsActions.OnLongClick].action?.invoke() == true)
            assertEquals(app, selectedApp)
            assertFolderRespectsSideInsets(sheet.allViews.first { it is RootForTest })
        } finally {
            controller.pause().stop().destroy()
        }
    }

    @Test
    fun longPressMenuManagesMembersConfirmsUngroupAndRespectsLayoutLock() {
        val available = app.copy(packageName = "notes", label = "Notes")
        val taken = app.copy(packageName = "mail", label = "Mail")
        val other = HomeFolder("folder:2", "連絡", listOf(favoriteId(taken)))
        val folder = mutableStateOf(HomeFolder("folder:1", "仕事", listOf(favoriteId(app))))
        val locked = mutableStateOf(false)
        var ungroupCount = 0
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        try {
            val activity = controller.get()
            activity.setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalHomeLayoutLocked provides locked.value) {
                        FolderActionMenu(
                            folder = folder.value,
                            posture = Posture.COVER,
                            installedApps = listOf(app, available, taken),
                            folders = listOf(folder.value, other),
                            onDismiss = {},
                            loadingCover = false,
                            onShowLabel = {},
                            onPickCover = {},
                            onRemoveCover = {},
                            onSetSize = { false },
                            onRename = { false },
                            onAddApps = {
                                folder.value = folder.value.copy(memberIds = folder.value.memberIds + it.map(::favoriteId))
                                true
                            },
                            onReorder = {
                                folder.value = folder.value.copy(memberIds = it)
                                true
                            },
                            onRemoveApp = {
                                folder.value = folder.value.copy(memberIds = folder.value.memberIds - favoriteId(it))
                                true
                            },
                            onDissolve = {
                                ungroupCount++
                                true
                            },
                        )
                    }
                }
            }
            advanceFrames()
            val menu = activity.window.decorView
            menu.clickText("アプリを追加")
            assertNull(menu.findDescription(app.label))
            assertNull(menu.findDescription(taken.label))
            menu.clickDescription(available.label)
            menu.clickText("キャンセル")
            assertEquals(listOf(favoriteId(app)), folder.value.memberIds)
            menu.clickText("アプリを追加")
            menu.clickDescription(available.label)
            menu.clickText("追加")
            assertEquals(listOf(favoriteId(app), favoriteId(available)), folder.value.memberIds)

            menu.clickText("アプリを整理")
            val member = requireNotNull(menu.findDescription("Notes、長押しで並べ替え"))
            val earlier = member.config[SemanticsActions.CustomActions].single { it.label == "前へ移動" }
            assertTrue(earlier.action())
            advanceFrames()
            assertEquals(listOf(favoriteId(available), favoriteId(app)), folder.value.memberIds)
            menu.clickDescription("Notesをホームへ戻す")
            assertEquals(listOf(favoriteId(app)), folder.value.memberIds)
            menu.clickText("完了")

            menu.clickText("フォルダを解散")
            assertEquals(0, ungroupCount)
            dialogView().clickText("キャンセル")
            assertEquals(0, ungroupCount)
            menu.clickText("フォルダを解散")
            dialogView().clickText("解散")
            assertEquals(1, ungroupCount)

            locked.value = true
            advanceFrames()
            assertNotNull(menu.findText("仕事"))
            assertNull(menu.findText("アプリを追加"))
            assertNull(menu.findText("アプリを整理"))
            assertNull(menu.findText("フォルダを解散"))
        } finally {
            controller.pause().stop().destroy()
        }
    }

    private fun assertFolderRespectsSideInsets(root: View) {
        root.dispatchApplyWindowInsets(WindowInsets.Builder().build())
        advanceFrames()
        val titleLeft = requireNotNull(root.findText("仕事")).boundsInRoot.left
        val closeRight = requireNotNull(root.findDescription("閉じる")).boundsInRoot.right
        root.dispatchApplyWindowInsets(
            WindowInsets.Builder()
                .setInsets(WindowInsets.Type.displayCutout(), Insets.of(48, 0, 20, 0))
                .setInsets(WindowInsets.Type.navigationBars(), Insets.of(0, 0, 72, 0))
                .build(),
        )
        advanceFrames()
        assertEquals(titleLeft + 48f, requireNotNull(root.findText("仕事")).boundsInRoot.left, 0.5f)
        assertEquals(closeRight - 72f, requireNotNull(root.findDescription("閉じる")).boundsInRoot.right, 0.5f)
    }

    private fun dialogView(): View {
        val dialog = ShadowDialog.getLatestDialog()
        assertTrue(dialog.isShowing)
        return requireNotNull(dialog.window).decorView
    }

    private fun View.nodes() = allViews.filterIsInstance<RootForTest>().first().run {
        // The grid is subcomposed during layout after changing menu pages.
        measureAndLayoutForTest()
        semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
    }

    private fun View.findText(label: String) = nodes().firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.Text)?.any { it.text == label } == true
    }

    private fun View.findDescription(label: String) = nodes().firstOrNull { node ->
        node.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true
    }

    private fun View.clickText(label: String) {
        val node = checkNotNull(findText(label)) { "Missing button: $label" }
        assertTrue(label, node.config[SemanticsActions.OnClick].action?.invoke() == true)
        advanceFrames()
    }

    private fun View.clickDescription(label: String) {
        val node = checkNotNull(findDescription(label)) { "Missing action: $label" }
        assertTrue(label, node.config[SemanticsActions.OnClick].action?.invoke() == true)
        advanceFrames()
    }

    private fun advanceFrames() {
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
    }
}
