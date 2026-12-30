package com.floflorean.snag.engine

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import com.floflorean.snag.data.DownloadHistoryItem
import com.floflorean.snag.data.MediaType
import java.io.File

data class SavedMediaResult(
    val uriString: String,
    val fileName: String,
    val sizeBytes: Long,
    val locationLabel: String
)

/**
 * Scoped MediaStore storage helper (zero broad storage permissions on Android 10+).
 */
object MediaStorage {

    fun stagingDir(context: Context): File =
        File(context.cacheDir, "staging").apply { mkdirs() }

    private fun legacyOutputsDir(context: Context): File =
        File(context.filesDir, "outputs").apply { mkdirs() }

    fun saveToDevice(
        context: Context,
        sourceFile: File,
        displayName: String,
        mimeType: String,
        mediaType: MediaType,
        saveToGallery: Boolean
    ): SavedMediaResult? {
        if (!sourceFile.exists() || sourceFile.length() <= 0L) return null
        val sizeBytes = sourceFile.length()

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val resolver = context.contentResolver
            val collection: Uri
            val relativePath: String
            val locationLabel: String

            if (saveToGallery) {
                if (mimeType.startsWith("image/", ignoreCase = true)) {
                    collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI
                    relativePath = "${Environment.DIRECTORY_PICTURES}/Snag"
                    locationLabel = "Pictures / Snag"
                } else {
                    collection = MediaStore.Video.Media.EXTERNAL_CONTENT_URI
                    relativePath = "${Environment.DIRECTORY_MOVIES}/Snag"
                    locationLabel = "Movies / Snag"
                }
            } else {
                collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
                relativePath = "${Environment.DIRECTORY_DOWNLOADS}/Snag"
                locationLabel = "Downloads / Snag"
            }

            var insertedUri: Uri? = null
            return runCatching {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, displayName)
                    put(MediaStore.MediaColumns.MIME_TYPE, mimeType)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                    put(MediaStore.MediaColumns.IS_PENDING, 1)
                }
                val uri = resolver.insert(collection, values) ?: return null
                insertedUri = uri
                val out = resolver.openOutputStream(uri) ?: run {
                    runCatching { resolver.delete(uri, null, null) }
                    return null
                }
                out.use { stream ->
                    sourceFile.inputStream().use { input -> input.copyTo(stream) }
                }
                val ready = ContentValues().apply {
                    put(MediaStore.MediaColumns.IS_PENDING, 0)
                }
                resolver.update(uri, ready, null, null)
                SavedMediaResult(
                    uriString = uri.toString(),
                    fileName = displayName,
                    sizeBytes = sizeBytes,
                    locationLabel = locationLabel
                )
            }.getOrElse {
                insertedUri?.let { uri -> runCatching { resolver.delete(uri, null, null) } }
                null
            }
        }

        // Fallback for Android 8–9 (API 26–28)
        return runCatching {
            val dir = legacyOutputsDir(context)
            val dest = uniqueFile(dir, displayName)
            sourceFile.copyTo(dest, overwrite = true)
            val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", dest)
            SavedMediaResult(
                uriString = uri.toString(),
                fileName = dest.name,
                sizeBytes = dest.length(),
                locationLabel = "Snag storage"
            )
        }.getOrNull()
    }

    private fun uniqueFile(dir: File, desiredName: String): File {
        val dot = desiredName.lastIndexOf('.')
        val stem = if (dot > 0) desiredName.substring(0, dot) else desiredName
        val ext = if (dot > 0) desiredName.substring(dot) else ""
        var candidate = File(dir, desiredName)
        var counter = 2
        while (candidate.exists()) {
            candidate = File(dir, "${stem}_$counter$ext")
            counter++
        }
        return candidate
    }

    fun openMedia(context: Context, item: DownloadHistoryItem): Boolean {
        val uri = runCatching { Uri.parse(item.savedUri) }.getOrNull() ?: return false
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, item.mimeType)
            clipData = ClipData.newRawUri(item.fileName, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return runCatching {
            context.startActivity(
                Intent.createChooser(intent, item.fileName).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
            true
        }.getOrDefault(false)
    }

    fun shareMedia(context: Context, items: List<DownloadHistoryItem>): Boolean {
        if (items.isEmpty()) return false
        val intent = if (items.size == 1) {
            val item = items.first()
            val uri = runCatching { Uri.parse(item.savedUri) }.getOrNull() ?: return false
            Intent(Intent.ACTION_SEND).apply {
                type = item.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                clipData = ClipData.newRawUri(item.fileName, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        } else {
            val uris = ArrayList<Uri>(items.mapNotNull { runCatching { Uri.parse(it.savedUri) }.getOrNull() })
            if (uris.isEmpty()) return false
            val commonMime = if (items.map { it.mimeType.substringBefore('/') }.distinct().size == 1) {
                "${items.first().mimeType.substringBefore('/')}/*"
            } else {
                "*/*"
            }
            val clip = ClipData.newRawUri(items.first().fileName, uris.first())
            for (i in 1 until uris.size) {
                clip.addItem(ClipData.Item(uris[i]))
            }
            Intent(Intent.ACTION_SEND_MULTIPLE).apply {
                type = commonMime
                putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
                clipData = clip
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
        }

        val chooser = Intent.createChooser(intent, "Share media").apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        return runCatching {
            context.startActivity(chooser)
            true
        }.getOrDefault(false)
    }
}
