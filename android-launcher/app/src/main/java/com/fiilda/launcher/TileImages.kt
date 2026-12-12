package com.fiilda.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.net.Uri
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.UUID

internal fun decodeTileImage(context: Context, uri: Uri, maxEdge: Int): Bitmap {
    val source = ImageDecoder.createSource(context.contentResolver, uri)
    return ImageDecoder.decodeBitmap(source) { decoder, info, _ ->
        decoder.allocator = ImageDecoder.ALLOCATOR_SOFTWARE
        val longest = maxOf(info.size.width, info.size.height)
        if (longest > maxEdge) {
            val scale = maxEdge.toFloat() / longest
            decoder.setTargetSize(
                (info.size.width * scale).toInt().coerceAtLeast(1),
                (info.size.height * scale).toInt().coerceAtLeast(1),
            )
        }
    }
}

private const val FolderCoverMaxEdge = 512
internal const val MissingFolderCover = "missing"
private val coverIdPattern = Regex("[0-9a-f]{32}")

internal fun folderCoverFile(context: Context, id: String): File? =
    if (coverIdPattern.matches(id)) File(context.filesDir, "folder_covers/$id.webp") else null

internal fun deleteUnusedFolderCovers(context: Context, candidates: Set<String>) {
    val folders = parseHomeFolders(readHomeFoldersRaw(context)) ?: return
    val used = folders.mapNotNull { it.coverId }.toSet()
    for (id in candidates - used) folderCoverFile(context, id)?.delete()
}

@Suppress("DEPRECATION") // WEBP with quality below 100 also supports API 29.
internal fun saveFolderCover(context: Context, bitmap: Bitmap): String? {
    val id = UUID.randomUUID().toString().replace("-", "")
    val file = requireNotNull(folderCoverFile(context, id))
    return runCatching {
        file.parentFile?.mkdirs()
        file.outputStream().use { check(bitmap.compress(Bitmap.CompressFormat.WEBP, 88, it)) }
        id
    }.onFailure { file.delete() }.getOrNull()
}

internal fun importFolderCover(context: Context, uri: Uri): String? = runCatching {
    saveFolderCover(context, decodeTileImage(context, uri, FolderCoverMaxEdge))
}.getOrNull()

internal fun restoreFolderCover(context: Context, bytes: ByteArray): String? {
    // A backup is untrusted. Bound the decoded size and never accept a path from it.
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    if (bounds.outWidth !in 1..FolderCoverMaxEdge || bounds.outHeight !in 1..FolderCoverMaxEdge) return null
    val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return null
    return saveFolderCover(context, bitmap)
}

@Composable
internal fun FolderCover(coverId: String, modifier: Modifier) {
    val context = LocalContext.current
    key(coverId) {
        val image by produceState<ImageBitmap?>(null) {
            value = withContext(Dispatchers.IO) {
                val file = folderCoverFile(context, coverId) ?: return@withContext null
                runCatching { BitmapFactory.decodeFile(file.path)?.asImageBitmap() }.getOrNull()
            }
        }
        val current = image
        if (current == null) {
            Box(modifier, contentAlignment = Alignment.Center) {
                Icon(Icons.Outlined.Folder, null, Modifier.fillMaxSize(0.5f), tint = FiiLDAMuted)
            }
        } else {
            Image(current, contentDescription = null, modifier = modifier, contentScale = ContentScale.Crop)
        }
    }
}
