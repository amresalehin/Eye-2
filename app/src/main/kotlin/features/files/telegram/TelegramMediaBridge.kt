package com.amresalehin.emre.files.telegram

import android.content.Context
import android.net.Uri
import android.util.Log
import com.amresalehin.emre.core.catalog.MediaItem
import com.amresalehin.emre.core.catalog.StorageSource
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import kotlin.coroutines.resume

/**
 * Unified storage bridge connecting Emre Telegram Drive to the rest of the app:
 * - Phase 1: Maps TelegramDriveEntity rows into standard [MediaItem]s backed by [TelegramContentProvider].
 * - Phase 2: Supplies thumbnail-first URIs (`?thumb=1`) for AI, OCR, People/Faces, and Semantic indexing,
 *   plus cached local documents for Whole-Storage RAG.
 * - Phase 3: Materializes cloud files on demand for Photo/Video Editors & Metadata tools and syncs
 *   edited outputs back to the originating Telegram chat/folder via [TelegramDriveRepository.uploadFile].
 */
object TelegramMediaBridge {

    private const val TAG = "TelegramMediaBridge"
    private const val AUTHORITY_SUFFIX = ".telegram"
    private const val PATH_MEDIA = "media"
    private const val QUERY_THUMB = "thumb"

    // Dedicated negative ID namespace XOR mask so Telegram IDs never collide with positive MediaStore IDs
    // or HiddenMediaScanner's FNV-1a negative IDs.
    private const val TELEGRAM_ID_NAMESPACE_MASK = 0x5447_4C4D_0000_0000L

    private val backgroundScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    fun authority(context: Context): String = "${context.packageName}$AUTHORITY_SUFFIX"

    fun isShowInGalleryEnabled(context: Context): Boolean = runCatching {
        TelegramDriveGraph.get(context).secureStore.getBoolean(
            TelegramSecureStore.KEY_SHOW_IN_GALLERY,
            defaultValue = true
        )
    }.getOrDefault(true)

    fun setShowInGalleryEnabled(context: Context, enabled: Boolean) {
        runCatching {
            TelegramDriveGraph.get(context).secureStore.saveBoolean(
                TelegramSecureStore.KEY_SHOW_IN_GALLERY,
                enabled
            )
        }
    }

    fun isAiIndexingEnabled(context: Context): Boolean = runCatching {
        TelegramDriveGraph.get(context).secureStore.getBoolean(
            TelegramSecureStore.KEY_AI_INDEX_ENABLED,
            defaultValue = true
        )
    }.getOrDefault(true)

    fun setAiIndexingEnabled(context: Context, enabled: Boolean) {
        runCatching {
            TelegramDriveGraph.get(context).secureStore.saveBoolean(
                TelegramSecureStore.KEY_AI_INDEX_ENABLED,
                enabled
            )
        }
    }

    fun isWritebackEnabled(context: Context): Boolean = runCatching {
        TelegramDriveGraph.get(context).secureStore.getBoolean(
            TelegramSecureStore.KEY_WRITEBACK_TO_TELEGRAM,
            defaultValue = true
        )
    }.getOrDefault(true)

    fun setWritebackEnabled(context: Context, enabled: Boolean) {
        runCatching {
            TelegramDriveGraph.get(context).secureStore.saveBoolean(
                TelegramSecureStore.KEY_WRITEBACK_TO_TELEGRAM,
                enabled
            )
        }
    }

    fun buildContentUri(
        context: Context,
        chatId: Long,
        messageId: Long,
        thumbOnly: Boolean = false
    ): String {
        val base = "content://${authority(context)}/$PATH_MEDIA/$chatId/$messageId"
        return if (thumbOnly) "$base?$QUERY_THUMB=1" else base
    }

    fun isTelegramUri(uriString: String?): Boolean {
        if (uriString.isNullOrBlank()) return false
        return uriString.startsWith("content://", ignoreCase = true) &&
            uriString.contains("$AUTHORITY_SUFFIX/$PATH_MEDIA/")
    }

    /**
     * Parses `(chatId, messageId)` from a [TelegramContentProvider] URI.
     */
    fun parseContentUri(uriString: String?): Pair<Long, Long>? {
        if (!isTelegramUri(uriString)) return null
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return null
        val segments = uri.pathSegments
        if (segments.size < 3 || segments[0] != PATH_MEDIA) return null
        val chatId = segments[1].toLongOrNull() ?: return null
        val messageId = segments[2].toLongOrNull() ?: return null
        return chatId to messageId
    }

    fun isThumbOnlyUri(uri: Uri): Boolean =
        uri.getQueryParameter(QUERY_THUMB) == "1" ||
            uri.getQueryParameter(QUERY_THUMB).equals("true", ignoreCase = true)

    fun toThumbnailUri(uriString: String): String {
        if (!isTelegramUri(uriString)) return uriString
        val uri = runCatching { Uri.parse(uriString) }.getOrNull() ?: return uriString
        if (isThumbOnlyUri(uri)) return uriString
        return uri.buildUpon().appendQueryParameter(QUERY_THUMB, "1").build().toString()
    }

    fun stableTelegramMediaId(chatId: Long, messageId: Long): Long {
        var h = -3750763034362895579L // FNV-1a offset basis
        val key = "tg:$chatId:$messageId"
        for (i in key.indices) {
            h = h xor key[i].code.toLong()
            h *= 1099511628211L
        }
        val mixed = (h xor TELEGRAM_ID_NAMESPACE_MASK) or Long.MIN_VALUE
        return if (mixed == 0L) -1L else mixed
    }

    /**
     * Loads Telegram Drive photos and videos as standard [MediaItem]s.
     *
     * When [forAiIndexing] is true, returns `?thumb=1` URIs so CLIP/SigLIP, OCR, and People/Faces
     * index lightweight thumbnails without downloading full-resolution cloud videos or RAWs.
     */
    fun loadTelegramMediaItems(
        context: Context,
        forAiIndexing: Boolean = false
    ): List<MediaItem> {
        val enabled = if (forAiIndexing) isAiIndexingEnabled(context) else isShowInGalleryEnabled(context)
        if (!enabled) return emptyList()

        return runCatching {
            val db = TelegramDriveGraph.get(context).database
            val entities = db.getAllMediaEntitiesSync()
            if (entities.isEmpty()) return emptyList()
            val (chatNames, virtualNames) = db.getFolderNameMapSync()
            val auth = authority(context)

            entities.map { entity ->
                val isVideo = entity.mimeType.startsWith("video/", ignoreCase = true)
                val folderName = when {
                    entity.virtualParentId != "0" && virtualNames.containsKey(entity.virtualParentId) ->
                        virtualNames[entity.virtualParentId].orEmpty()
                    chatNames.containsKey(entity.parentChatId) ->
                        chatNames[entity.parentChatId].orEmpty()
                    else -> "Saved Messages"
                }.replace("/", "_").ifBlank { "Saved Messages" }

                val localComplete = !entity.localPath.isNullOrBlank() && run {
                    val f = File(entity.localPath)
                    f.exists() && f.length() > 0L && (entity.size <= 0L || f.length() >= (entity.size * 0.90).toLong())
                }

                val baseUri = "content://$auth/$PATH_MEDIA/${entity.parentChatId}/${entity.id}"
                val effectiveUri = if (forAiIndexing) "$baseUri?$QUERY_THUMB=1" else baseUri
                val createdMs = entity.createdAt.takeIf { it > 0L } ?: System.currentTimeMillis()
                val createdSec = createdMs / 1000L

                MediaItem(
                    id = stableTelegramMediaId(entity.parentChatId, entity.id),
                    uri = effectiveUri,
                    name = entity.name,
                    mimeType = entity.mimeType,
                    dateAddedSeconds = createdSec,
                    dateTakenMillis = createdMs,
                    sizeBytes = entity.size,
                    width = 0,
                    height = 0,
                    relativePath = "Telegram/$folderName/",
                    isVideo = isVideo,
                    durationMillis = 0L,
                    isTrashed = false,
                    orientationDegrees = 0,
                    dateModifiedSeconds = createdSec,
                    mediaStoreDateTakenMillis = createdMs,
                    source = StorageSource.TELEGRAM,
                    telegramChatId = entity.parentChatId,
                    telegramMessageId = entity.id,
                    isCloudOnly = !localComplete
                )
            }
        }.onFailure {
            Log.w(TAG, "Failed to load Telegram media items: ${it.message}")
        }.getOrDefault(emptyList())
    }

    /**
     * Returns locally cached Telegram document files eligible for Whole-Storage RAG indexing.
     * Cloud-only uncached documents are intentionally skipped during background RAG scans to avoid
     * unexpected mobile data usage or Telegram FLOOD_WAIT throttling.
     */
    fun loadCachedTelegramDocumentsForRag(context: Context): List<File> {
        if (!isAiIndexingEnabled(context)) return emptyList()
        return runCatching {
            val db = TelegramDriveGraph.get(context).database
            db.getAllDocumentEntitiesSync().mapNotNull { entity ->
                val path = entity.localPath ?: return@mapNotNull null
                val f = File(path)
                if (f.isFile && f.canRead() && f.length() > 0L) f else null
            }
        }.getOrDefault(emptyList())
    }

    /**
     * Upgrades a Telegram `content://` video/audio [MediaItem] to an instant local HTTP stream URL
     * (`http://127.0.0.1:...`) via [TelegramDriveRepository.prepareStreamUrl] (or returns the local
     * `file://` URI if already fully cached).
     */
    suspend fun preparePlaybackUri(context: Context, item: MediaItem): String = withContext(Dispatchers.IO) {
        val parsed = parseContentUri(item.uri)
            ?: if (item.source == StorageSource.TELEGRAM && item.telegramChatId != 0L && item.telegramMessageId != 0L) {
                item.telegramChatId to item.telegramMessageId
            } else {
                return@withContext item.uri
            }
        val (chatId, messageId) = parsed
        val graph = TelegramDriveGraph.get(context)
        val entity = graph.database.getItemById(messageId, chatId) ?: return@withContext item.uri
        val domainFile = entity.toDomain() as? TelegramDriveItem.File ?: return@withContext item.uri

        // Fast path: already completely cached locally
        val local = domainFile.localPath?.let(::File)
        if (local != null && local.exists() && local.length() > 0L &&
            (domainFile.size <= 0L || local.length() >= (domainFile.size * 0.90).toLong())
        ) {
            return@withContext Uri.fromFile(local).toString()
        }

        // Stream directly via TelegramStreamServer (continuous priority-32 TDLib stream)
        withTimeoutOrNull(12_000L) {
            suspendCancellableCoroutine<String?> { cont ->
                graph.driveRepository.prepareStreamUrl(
                    file = domainFile,
                    onError = { if (cont.isActive) cont.resume(null) },
                    onReady = { streamUrl -> if (cont.isActive) cont.resume(streamUrl) }
                )
            }
        } ?: item.uri
    }

    /**
     * Ensures a Telegram file is materialized on local storage and returns its [File].
     * Blocking variant suitable for synchronous engines (e.g., [MetadataWriteEngine]).
     */
    fun materializeToLocalFileBlocking(
        context: Context,
        uriString: String,
        timeoutSeconds: Long = 90L
    ): File? {
        val (chatId, messageId) = parseContentUri(uriString) ?: return null
        val graph = TelegramDriveGraph.get(context)
        val entity = graph.database.getItemById(messageId, chatId) ?: return null
        val domainFile = entity.toDomain() as? TelegramDriveItem.File ?: return null

        val existing = domainFile.localPath?.let(::File)
        if (existing != null && existing.exists() && existing.length() > 0L &&
            (domainFile.size <= 0L || existing.length() >= (domainFile.size * 0.90).toLong())
        ) {
            return existing
        }

        val latch = CountDownLatch(1)
        val resultRef = AtomicReference<File?>(null)
        graph.driveRepository.downloadFile(
            file = domainFile,
            onError = { latch.countDown() },
            onReady = { file ->
                resultRef.set(file)
                latch.countDown()
            }
        )
        latch.await(timeoutSeconds, TimeUnit.SECONDS)
        return resultRef.get()?.takeIf { it.exists() && it.length() > 0L }
    }

    /**
     * Queues an edited local [File] to be uploaded back to the originating Telegram chat/folder
     * when [sourceUriString] is a Telegram URI and write-back is enabled.
     */
    fun syncEditedFileBackToTelegramAsync(
        context: Context,
        sourceUriString: String?,
        editedFile: File,
        displayNameOverride: String? = null
    ) {
        if (!isWritebackEnabled(context)) return
        val (chatId, messageId) = parseContentUri(sourceUriString) ?: return
        if (!editedFile.exists() || editedFile.length() <= 0L) return

        backgroundScope.launch {
            runCatching {
                val graph = TelegramDriveGraph.get(context)
                val origin = graph.database.getItemById(messageId, chatId)
                val targetVirtualFolder = origin?.virtualParentId?.takeIf { it != "0" && it.isNotBlank() }
                val uploadName = displayNameOverride?.takeIf { it.isNotBlank() } ?: editedFile.name
                graph.driveRepository.uploadFile(
                    filePath = editedFile.absolutePath,
                    originalFileName = uploadName,
                    chatId = chatId,
                    virtualFolderId = targetVirtualFolder,
                    deleteSourceAfter = false,
                    onError = { err -> Log.w(TAG, "Telegram write-back failed for $uploadName: $err") }
                )
            }.onFailure {
                Log.w(TAG, "Telegram write-back exception: ${it.message}")
            }
        }
    }

    /**
     * Copies a newly saved MediaStore [Uri] to a staging file and queues upload back to the
     * originating Telegram chat/folder when [sourceUriString] is a Telegram URI.
     */
    fun syncEditedUriBackToTelegramAsync(
        context: Context,
        sourceUriString: String?,
        editedContentUri: Uri,
        fileName: String
    ) {
        if (!isWritebackEnabled(context)) return
        val (chatId, messageId) = parseContentUri(sourceUriString) ?: return

        backgroundScope.launch {
            runCatching {
                val stagingDir = File(context.cacheDir, "telegram_writeback").apply { mkdirs() }
                val safeName = fileName.replace(Regex("[^A-Za-z0-9._-]"), "_").ifBlank {
                    "edited_${System.currentTimeMillis()}"
                }
                val staged = File(stagingDir, "${System.currentTimeMillis()}_$safeName")
                context.contentResolver.openInputStream(editedContentUri)?.use { input ->
                    staged.outputStream().use { output -> input.copyTo(output) }
                } ?: return@launch

                if (!staged.exists() || staged.length() <= 0L) {
                    runCatching { staged.delete() }
                    return@launch
                }

                val graph = TelegramDriveGraph.get(context)
                val origin = graph.database.getItemById(messageId, chatId)
                val targetVirtualFolder = origin?.virtualParentId?.takeIf { it != "0" && it.isNotBlank() }
                graph.driveRepository.uploadFile(
                    filePath = staged.absolutePath,
                    originalFileName = fileName,
                    chatId = chatId,
                    virtualFolderId = targetVirtualFolder,
                    deleteSourceAfter = true,
                    onError = { err ->
                        Log.w(TAG, "Telegram write-back upload failed for $fileName: $err")
                        runCatching { staged.delete() }
                    }
                )
            }.onFailure {
                Log.w(TAG, "Telegram URI write-back exception: ${it.message}")
            }
        }
    }
}
