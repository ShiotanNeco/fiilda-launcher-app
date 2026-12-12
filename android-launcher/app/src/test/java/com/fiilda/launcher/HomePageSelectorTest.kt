package com.fiilda.launcher

import android.os.Looper
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.core.view.allViews
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], qualifiers = "ja-rJP-w390dp-h840dp")
class HomePageSelectorTest {
    @Test
    fun targetFollowsTapsNewPagesAndCommittedMoves() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        val controller = Robolectric.buildActivity(ComponentActivity::class.java).setup().visible()
        val layout = mutableStateOf(HomeLayout.empty())
        val selected = mutableStateOf(0)
        val main = mutableStateOf(0)
        val locked = mutableStateOf(false)
        var pendingMove: (() -> Unit)? = null
        try {
            controller.get().setContent {
                MaterialTheme {
                    CompositionLocalProvider(LocalHomeLayoutLocked provides locked.value) {
                        HomePageTargetSelector(
                            label = "追加先",
                            selectedHomePage = selected.value,
                            pageActions = HomePageActions(
                                pages = layout.value.toHomePages(),
                                mainPage = main.value,
                                saving = false,
                                add = { done ->
                                    layout.value = addHomePage(layout.value)
                                    done(layout.value.pageCount - 1)
                                },
                                remove = { _, _ -> error("Unexpected removal") },
                                move = { move, done ->
                                    pendingMove = {
                                        layout.value = requireNotNull(move.applyTo(layout.value))
                                        main.value = move.remap(main.value)
                                        done()
                                    }
                                },
                                setMain = { main.value = it },
                            ),
                            onHomePageSelected = { selected.value = it },
                        )
                    }
                }
            }
            fun settle() {
                androidx.compose.runtime.snapshots.Snapshot.sendApplyNotifications()
                shadowOf(Looper.getMainLooper()).idleFor(Duration.ofSeconds(1))
            }
            settle()
            val root = controller.get().window.decorView.allViews.filterIsInstance<RootForTest>().first()
            fun node(label: String) = root.run {
                measureAndLayoutForTest()
                val nodes = semanticsOwner.getAllSemanticsNodes(mergingEnabled = true)
                nodes.firstOrNull {
                    it.config.getOrNull(SemanticsProperties.ContentDescription)?.contains(label) == true ||
                        it.config.getOrNull(SemanticsProperties.Text)?.any { text -> text.text == label } == true
                } ?: error("Missing $label, found ${nodes.map { it.config.getOrNull(SemanticsProperties.Text) }}")
            }
            fun click(label: String) {
                assertTrue(node(label).config[SemanticsActions.OnClick].action?.invoke() == true)
                settle()
            }

            click("追加先、ホーム2")
            assertEquals(1, selected.value)
            assertNull(pendingMove)
            click("ホーム2をメインにする")
            assertEquals(1, main.value)
            click("ホーム画面を追加")
            assertEquals(2, selected.value)
            val earlier = node("追加先、ホーム3").config[SemanticsActions.CustomActions].single { it.label == "前へ移動" }
            assertTrue(earlier.action())
            assertEquals(2, selected.value)
            requireNotNull(pendingMove).invoke()
            settle()
            assertEquals(1, selected.value)
            assertEquals(2, main.value)
            locked.value = true
            settle()
            assertNull(node("追加先、ホーム2").config.getOrNull(SemanticsActions.CustomActions))
        } finally {
            controller.pause().stop().destroy()
            ShadowChoreographer.reset()
        }
    }
}
