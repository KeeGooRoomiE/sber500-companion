package ru.keegoo.companion.ui.stories

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Environment
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext
import ru.keegoo.companion.data.api.model.StoryCardDto
import java.io.File
import java.io.IOException
import java.util.UUID
import java.util.concurrent.TimeUnit

internal enum class StoryExportAction { Save, Share }

class StoryShareProvider : FileProvider()

internal suspend fun exportStoryCards(
    context: Context,
    cards: List<IndexedValue<StoryCardDto>>,
    action: StoryExportAction,
    capture: suspend (StoryCardDto) -> Bitmap,
): Intent? {
    val dir = withContext(Dispatchers.IO) {
        val root = File(context.cacheDir, "story-share")
        val oldest = System.currentTimeMillis() - TimeUnit.DAYS.toMillis(1)
        root.listFiles()?.filter { it.lastModified() < oldest }?.forEach { it.deleteRecursively() }
        File(root, UUID.randomUUID().toString()).also {
            if (!it.mkdirs()) throw IOException("Could not create export directory")
        }
    }
    var keepForShare = false
    try {
        val files = cards.map { (index, card) ->
            val bitmap = capture(card)
            val name = "companion-2026-${(index + 1).toString().padStart(2, '0')}.png"
            try {
                withContext(Dispatchers.IO) {
                    File(dir, name).also { file ->
                        file.outputStream().use { out ->
                            if (!bitmap.compress(Bitmap.CompressFormat.PNG, 100, out)) throw IOException("PNG write failed")
                        }
                    }
                }
            } finally {
                bitmap.recycle()
            }
        }
        return withContext(Dispatchers.IO) {
            when (action) {
                StoryExportAction.Save -> {
                    saveStoryToGallery(context, files)
                    null
                }
                StoryExportAction.Share -> shareStoryImages(context, files).also { keepForShare = true }
            }
        }
    } finally {
        if (!keepForShare) withContext(NonCancellable + Dispatchers.IO) { dir.deleteRecursively() }
    }
}

private fun saveStoryToGallery(context: Context, files: List<File>) {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
        saveLegacyStoryToGallery(context, files)
        return
    }
    val resolver = context.contentResolver
    val collection = MediaStore.Images.Media.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)
    val created = mutableListOf<Uri>()
    try {
        for (file in files) {
            val entry = ContentValues().apply {
                put(MediaStore.Images.Media.DISPLAY_NAME, file.name)
                put(MediaStore.Images.Media.MIME_TYPE, "image/png")
                put(MediaStore.Images.Media.RELATIVE_PATH, "${Environment.DIRECTORY_PICTURES}/Companion")
                put(MediaStore.Images.Media.IS_PENDING, 1)
            }
            val uri = resolver.insert(collection, entry) ?: throw IOException("Could not create gallery entry")
            created += uri
            val stream = resolver.openOutputStream(uri) ?: throw IOException("Could not open gallery entry")
            stream.use { out -> file.inputStream().use { it.copyTo(out) } }
        }
        val visible = ContentValues().apply { put(MediaStore.Images.Media.IS_PENDING, 0) }
        for (uri in created) {
            if (resolver.update(uri, visible, null, null) != 1) throw IOException("Could not publish gallery entry")
        }
    } catch (e: Exception) {
        created.forEach { uri -> runCatching { resolver.delete(uri, null, null) } }
        throw e
    }
}

@Suppress("DEPRECATION")
private fun saveLegacyStoryToGallery(context: Context, files: List<File>) {
    val pictures = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_PICTURES)
    val companion = File(pictures, "Companion")
    if (!companion.isDirectory && !companion.mkdirs()) throw IOException("Could not create gallery directory")
    val batch = System.currentTimeMillis()
    val created = mutableListOf<File>()
    try {
        for (file in files) {
            val destination = File(companion, "$batch-${file.name}")
            if (!destination.createNewFile()) throw IOException("Gallery entry already exists")
            created += destination
            destination.outputStream().use { out -> file.inputStream().use { it.copyTo(out) } }
        }
        MediaScannerConnection.scanFile(context, created.map { it.absolutePath }.toTypedArray(), null, null)
    } catch (e: Exception) {
        created.forEach { it.delete() }
        throw e
    }
}

private fun shareStoryImages(context: Context, files: List<File>): Intent {
    val uris = ArrayList(files.map { FileProvider.getUriForFile(context, "${context.packageName}.storyshare", it) })
    val action = if (uris.size == 1) Intent.ACTION_SEND else Intent.ACTION_SEND_MULTIPLE
    val intent = Intent(action).apply {
        type = "image/png"
        clipData = ClipData.newUri(context.contentResolver, "Итоги года Companion", uris.first()).apply {
            uris.drop(1).forEach { addItem(ClipData.Item(it)) }
        }
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        if (uris.size == 1) putExtra(Intent.EXTRA_STREAM, uris.first())
        else putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
    }
    return Intent.createChooser(intent, null)
}
