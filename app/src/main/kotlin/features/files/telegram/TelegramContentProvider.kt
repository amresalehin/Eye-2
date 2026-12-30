package com.amresalehin.emre.files.telegram

import android.content.ContentProvider
import android.content.ContentValues
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.util.Log
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.FileNotFoundException
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

/**
 * Exposes Telegram Drive items as standard Android `content://` URIs:
 * `content://<packageName>.telegram/media/<chatId>/<messageId>[?thumb=1]`
 *
 * This lets Coil, ImageDecoder, FaceImageDecoder, ML Kit OCR, CLIP/SigLIP, ExoPlayer,
 * Photo/Video Editors, Metadata tools, and Android's Share Sheet read Telegram cloud items
 * transparently just like local MediaStore storage.
 */
class TelegramContentProvider : ContentProvider() {

    override fun onCreate(): Boolean = true

    override fun getType(uri: Uri): String? {
        val ctx = context ?: return null
        val (chatId, messageId) = parseUri(uri) ?: return null
        val entity = runCatching {
            TelegramDriveGraph.get(ctx).database.getItemById(messageId, chatId)
        }.getOrNull() ?: return null
        return if (TelegramMediaBridge.isThumbOnlyUri(uri)) {
            "image/jpeg"
        } else {
            entity.mimeType.ifBlank { "application/octet-stream" }
        }
    }

    override fun query(
        uri: Uri,
        projection: Array<out String>?,
        selection: String?,
        selectionArgs: Array<out String>?,
        sortOrder: String?
    ): Cursor? {
        val ctx = context ?: return null
        val (chatId, messageId) = parseUri(uri) ?: return null
        val entity = runCatching {
            TelegramDriveGraph.get(ctx).database.getItemById(messageId, chatId)
        }.getOrNull() ?: return null

        val cols = projection?.takeIf { it.isNotEmpty() } ?: DEFAULT_COLUMNS
        val cursor = MatrixCursor(cols, 1)
        val row = Array<Any?>(cols.size) { idx ->
            when (cols[idx]) {
                OpenableColumns.DISPLAY_NAME -> entity.name
                OpenableColumns.SIZE -> entity.size
                MediaStore.MediaColumns.MIME_TYPE -> entity.mimeType
                MediaStore.MediaColumns.DATE_ADDED,
                MediaStore.MediaColumns.DATE_MODIFIED -> entity.createdAt / 1000L
                MediaStore.MediaColumns.DATA -> entity.localPath
                else -> null
            }
        }
        cursor.addRow(row)
        return cursor
    }

    override fun openFile(uri: Uri, mode: String): ParcelFileDescriptor {
        if (mode.contains('w', ignoreCase = true)) {
            throw FileNotFoundException("TelegramContentProvider is read-only; edits sync via TelegramMediaBridge")
        }
        val ctx = context ?: throw FileNotFoundException("Provider context unavailable")
        val (chatId, messageId) = parseUri(uri)
            ?: throw FileNotFoundException("Invalid Telegram media URI: $uri")
        val thumbOnly = TelegramMediaBridge.isThumbOnlyUri(uri)

        val graph = TelegramDriveGraph.get(ctx)
        val entity = graph.database.getItemById(messageId, chatId)
            ?: throw FileNotFoundException("Telegram item not found: $chatId/$messageId")

        if (thumbOnly) {
            val thumbFile = resolveThumbnailFile(graph, entity)
            if (thumbFile != null && thumbFile.exists() && thumbFile.length() > 0L) {
                return ParcelFileDescriptor.open(thumbFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            // Fall back to full local file if already downloaded on disk
            val localFile = entity.localPath?.let(::File)?.takeIf { it.exists() && it.length() > 0L }
            if (localFile != null) {
                return ParcelFileDescriptor.open(localFile, ParcelFileDescriptor.MODE_READ_ONLY)
            }
            throw FileNotFoundException("Thumbnail unavailable for Telegram item $chatId/$messageId")
        }

        // Full file requested: zero-copy fast path if already completely cached on disk
        val local = entity.localPath?.let(::File)
        if (local != null && local.exists() && local.length() > 0L &&
            (entity.size <= 0L || local.length() >= (entity.size * 0.90).toLong())
        ) {
            return ParcelFileDescriptor.open(local, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        // Otherwise materialize via TelegramDriveRepository (priority-32 synchronous TDLib download)
        val materialized = TelegramMediaBridge.materializeToLocalFileBlocking(
            context = ctx,
            uriString = uri.toString(),
            timeoutSeconds = 60L
        )
        if (materialized != null && materialized.exists() && materialized.length() > 0L) {
            return ParcelFileDescriptor.open(materialized, ParcelFileDescriptor.MODE_READ_ONLY)
        }

        // Last resort for still images: return thumbnail if offline / download timed out
        if (entity.mimeType.startsWith("image/", ignoreCase = true)) {
            val fallbackThumb = resolveThumbnailFile(graph, entity)
            if (fallbackThumb != null && fallbackThumb.exists() && fallbackThumb.length() > 0L) {
                return ParcelFileDescriptor.open(fallbackThumb, ParcelFileDescriptor.MODE_READ_ONLY)
            }
        }

        throw FileNotFoundException("Unable to load Telegram item $chatId/$messageId")
    }

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null
    override fun delete(uri: Uri, selection: String?, selectionArgs: Array<out String>?): Int = 0
    override fun update(uri: Uri, values: ContentValues?, selection: String?, selectionArgs: Array<out String>?): Int = 0

    private fun parseUri(uri: Uri): Pair<Long, Long>? {
        val segments = uri.pathSegments
        if (segments.size < 3 || segments[0] != "media") return null
        val chatId = segments[1].toLongOrNull() ?: return null
        val messageId = segments[2].toLongOrNull() ?: return null
        return chatId to messageId
    }

    private fun resolveThumbnailFile(
        graph: TelegramDriveGraph,
        entity: TelegramDriveEntity
    ): File? {
        // 1. Check live in-memory thumbnail map or DB thumbnailPath
        val thumbId = entity.thumbnailFileId
        if (thumbId != null && thumbId > 0) {
            val livePath = graph.driveRepository.liveThumbnailPaths.value[thumbId]
            if (!livePath.isNullOrBlank()) {
                val f = File(livePath)
                if (f.exists() && f.length() > 0L) return f
            }
        }
        entity.thumbnailPath?.let { path ->
            val f = File(path)
            if (f.exists() && f.length() > 0L) return f
        }

        // 2. If it's a small image with no separate thumbnailFileId, download the image itself if <= 2 MiB
        val targetFileId = when {
            thumbId != null && thumbId > 0 -> thumbId
            entity.mimeType.startsWith("image/", ignoreCase = true) &&
                entity.telegramFileId > 0 &&
                entity.size in 1L..(2L * 1024L * 1024L) -> entity.telegramFileId
            else -> return null
        }

        // 3. Synchronously fetch the lightweight thumbnail via TDLib (capped at 8s)
        val latch = CountDownLatch(1)
        val fileRef = AtomicReference<File?>(null)
        runCatching {
            graph.gateway.send(TdApi.DownloadFile(targetFileId, 28, 0L, 0L, true)) { obj ->
                if (obj is TdApi.File && obj.local.path.isNotBlank()) {
                    val f = File(obj.local.path)
                    if (f.exists() && f.length() > 0L) {
                        fileRef.set(f)
                    }
                }
                latch.countDown()
            }
        }.onFailure {
            Log.w(TAG, "Thumbnail download request failed: ${it.message}")
            latch.countDown()
        }
        latch.await(8L, TimeUnit.SECONDS)
        return fileRef.get()
    }

    companion object {
        private const val TAG = "TelegramContentProvider"
        private val DEFAULT_COLUMNS = arrayOf(
            OpenableColumns.DISPLAY_NAME,
            OpenableColumns.SIZE,
            MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.DATE_ADDED,
            MediaStore.MediaColumns.DATE_MODIFIED
        )
    }
}
