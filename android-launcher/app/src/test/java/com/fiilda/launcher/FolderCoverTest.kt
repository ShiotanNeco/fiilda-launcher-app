package com.fiilda.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class FolderCoverTest {
    private lateinit var context: Context
    private val folder = HomeFolder("folder:1", "Work", listOf("app.one/.Main", "app.two/.Main"))
    private val other = HomeFolder("folder:2", "Play", listOf("app.three/.Main"))
    private val folders = listOf(folder, other)

    @Before
    fun seedFolders() {
        context = RuntimeEnvironment.getApplication()
        assertTrue(persistHomeLayoutTransaction(
            context,
            HomeLayout(order = folders.map { it.id }, narrowOrder = folders.map { it.id }),
            favoriteIds = folders.flatMap { it.memberIds },
            folders = folders,
        ))
    }

    @Test
    fun coverIsPrivateScaledAndRestoredUnderANewId() {
        val source = File(context.cacheDir, "source.png")
        val original = Bitmap.createBitmap(1024, 640, Bitmap.Config.ARGB_8888)
        original.eraseColor(android.graphics.Color.BLUE)
        source.outputStream().use { assertTrue(original.compress(Bitmap.CompressFormat.PNG, 100, it)) }
        val id = requireNotNull(importFolderCover(context, Uri.fromFile(source)))
        assertTrue(source.delete())
        val file = requireNotNull(folderCoverFile(context, id))
        val bitmap = requireNotNull(BitmapFactory.decodeFile(file.path))
        assertEquals(512, bitmap.width)
        assertEquals(320, bitmap.height)
        val covered = folder.copy(coverId = id, showLabel = true)
        setMainHomePage(context, 1)
        val labels = mapOf(folder.memberIds.first() to false)
        assertTrue(editAppLabelOverrides(context, labels).commit())
        val updated = requireNotNull(updateFolderAppearance(context, folders, folder, covered))
        assertEquals(listOf(covered, other), readHomeFolders(context))
        deleteUnusedFolderCovers(context, setOf(id))
        assertTrue(file.exists())

        val json = serializeLauncherBackup(createLauncherBackup(context))
        assertFalse(json.contains(id))
        val parsed = parseLauncherBackup(json) as LauncherBackupParseResult.Success
        setMainHomePage(context, 0)
        assertTrue(editAppLabelOverrides(context, emptyMap()).commit())
        assertEquals(folders, updateFolderAppearance(context, updated, covered, folder))
        deleteUnusedFolderCovers(context, setOf(id))
        assertFalse(file.exists())
        assertTrue(restoreLauncherBackup(context, parsed.payload))
        assertEquals(1, readMainHomePage(context))
        assertEquals(labels, readAppLabelOverrides(context))
        val restored = readHomeFolders(context)
        val newId = requireNotNull(restored.first().coverId)
        assertNotEquals(id, newId)
        assertEquals(listOf(covered.copy(coverId = newId), other), restored)
        val restoredImage = requireNotNull(BitmapFactory.decodeFile(requireNotNull(folderCoverFile(context, newId)).path))
        assertEquals(512, restoredImage.width)
        assertTrue(android.graphics.Color.blue(restoredImage.getPixel(0, 0)) > 240)
    }

    @Test
    fun unreadableCoverNeverFallsBackToMembersOrAcceptsAFilePath() {
        assertNull(folderCoverFile(context, "../other"))
        val covered = folder.copy(coverId = "f".repeat(32))
        requireNotNull(updateFolderAppearance(context, folders, folder, covered))
        val json = serializeLauncherBackup(createLauncherBackup(context))
        val parsed = parseLauncherBackup(json) as LauncherBackupParseResult.Success
        assertTrue(restoreLauncherBackup(context, parsed.payload))
        val restored = readHomeFolders(context)
        assertFalse(restored.first().showsPreview)
        assertTrue(restored.last().showsPreview)
        assertNull(importFolderCover(context, Uri.fromFile(File(context.cacheDir, "missing"))))
        assertEquals(restored, readHomeFolders(context))
    }

    @Test
    fun loadingACoverDoesNotUndoNameVisibilityChangedInTheMeantime() {
        val named = folder.copy(showLabel = true)
        val current = requireNotNull(updateFolderAppearance(context, folders, folder, named))
        val id = "b".repeat(32)
        assertEquals(listOf(named.copy(coverId = id), other),
            updateFolderAppearance(context, current, folder, folder.copy(coverId = id)))
    }

    @Test
    fun stalePickerCannotOverwriteAnotherFolderOrAChangedMembership() {
        val changed = folder.copy(memberIds = listOf("replacement/.Main"))
        val current = listOf(changed, other)
        assertTrue(persistHomeLayoutTransaction(context, HomeLayout.empty(), folders = current))
        val covered = folder.copy(coverId = "b".repeat(32))
        assertNull(updateFolderAppearance(context, folders, folder, covered))
        assertNull(updateFolderAppearance(context, current, folder, covered))
        assertEquals(current, readHomeFolders(context))
    }
}
