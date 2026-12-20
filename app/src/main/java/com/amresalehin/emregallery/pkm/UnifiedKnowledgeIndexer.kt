package com.amresalehin.emregallery.pkm

import android.content.Context
import com.amresalehin.emregallery.files.FileContentSearchEngine
import com.amresalehin.emregallery.files.FileEntry
import com.amresalehin.emregallery.semantic.MediaKnowledgeDocumentBuilder
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import java.io.File
import java.util.Locale

data class UnifiedKnowledgeHit(
    val uri: String,
    val kind: KnowledgeKind,
    val title: String,
    val snippet: String,
    val fusedScore: Float,
    val lexicalRank: Int? = null,
    val semanticRank: Int? = null,
    val tags: List<String> = emptyList()
)

data class FileIndexSkipDecision(
    val shouldIndex: Boolean,
    val reason: String
)

/**
 * Incremental filesystem crawler & hybrid search fusion engine,
 * hardened for mobile Android storage and SQLite Int8 vector constraints:
 *
 * - Default noisy-directory exclusion list (`.git`, `.ts`, `node_modules`, `build`, `cache`, etc.)
 *   plus user-configured exclusions from [KnowledgeIndexingSettings]
 * - Fast-path `mtime + size` short-circuit before hashing/re-embedding
 * - Configurable per-file size cap, chunk cap, and file-extension allowlist
 * - Reciprocal Rank Fusion (RRF, `k = 60`) merging lexical FTS hits and semantic Int8 vector hits
 */
object UnifiedKnowledgeIndexer {

    const val MAX_FILE_SIZE_BYTES = 15L * 1024L * 1024L
    const val MAX_CHUNKS_PER_FILE = 32
    const val DEFAULT_RRF_K = 60f

    val DEFAULT_IGNORED_DIRECTORIES: Set<String> = setOf(
        ".git", ".hg", ".svn", ".ts", ".gradle", ".idea", ".cache", ".venv",
        "node_modules", "build", "dist", "out", "target", "__pycache__",
        "thumbnails", ".thumbnails", "cache", "code_cache", "app_webview"
    )

    val INDEXABLE_EXTENSIONS: Set<String> = setOf(
        "md", "markdown", "txt", "pdf", "docx", "xlsx", "pptx",
        "odt", "ods", "odp", "epub", "rtf", "csv", "tsv",
        "json", "yaml", "yml", "xml", "html", "htm", "org"
    )

    fun isIgnoredDirectoryName(
        name: String,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES
    ): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        if (lower.isEmpty()) return false
        return lower in ignoredDirectories || lower.startsWith(".trash")
    }

    /**
     * Exact directory containment check (fixes prefix false-matches like `/docs` matching `/docs_archive`).
     */
    fun isPathInsideRoot(candidatePath: String, rootPath: String): Boolean {
        val normCandidate = candidatePath.replace('\\', '/').trimEnd('/')
        val normRoot = rootPath.replace('\\', '/').trimEnd('/')
        if (normRoot.isEmpty()) return false
        return normCandidate == normRoot || normCandidate.startsWith("$normRoot/")
    }

    fun evaluateFileForIndexing(
        file: File,
        cachedFingerprint: String? = null,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): FileIndexSkipDecision {
        if (!file.exists() || !file.isFile) {
            return FileIndexSkipDecision(false, "missing")
        }
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        if (ext !in allowedExtensions) {
            return FileIndexSkipDecision(false, "unsupported_extension")
        }
        val size = file.length()
        if (size <= 0L) return FileIndexSkipDecision(false, "empty")
        if (size > maxFileSizeBytes) return FileIndexSkipDecision(false, "exceeds_size_cap")

        val fingerprint = fastFingerprint(file)
        if (cachedFingerprint != null && cachedFingerprint == fingerprint) {
            return FileIndexSkipDecision(false, "unchanged_mtime_size")
        }
        return FileIndexSkipDecision(true, "ready")
    }

    fun fastFingerprint(file: File): String = "${file.length()}:${file.lastModified()}"

    /**
     * Walks [rootDir] incrementally (pruning noisy/hidden folders) and indexes text/documents
     * plus `.ts/` sidecar metadata into [MediaKnowledgeStore] using typed `note://` / `file://` URIs.
     */
    suspend fun indexDirectoryIntoKnowledgeStore(
        context: Context,
        rootDir: File,
        isVaultRoot: Boolean = false,
        maxFilesPerPass: Int? = null
    ): Int {
        if (!rootDir.exists() || !rootDir.isDirectory) return 0
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveMaxFiles = maxFilesPerPass ?: tuning.maxFilesPerPass
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val maxChunksPerFile = tuning.maxChunksPerFile

        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val knowledgeStore = MediaKnowledgeStore.getInstance(appCtx)
        val existingHashes = knowledgeStore.getIndexedHashes(profile.knowledgeModelId)

        var indexed = 0
        val stack = ArrayDeque<File>()
        stack.add(rootDir)

        while (stack.isNotEmpty() && indexed < effectiveMaxFiles) {
            val current = stack.removeFirst()
            val children = current.listFiles() ?: continue
            for (child in children) {
                if (indexed >= effectiveMaxFiles) break
                if (child.isDirectory) {
                    if (!isIgnoredDirectoryName(child.name, effectiveIgnored)) {
                        stack.add(child)
                    }
                    continue
                }
                val decision = evaluateFileForIndexing(
                    file = child,
                    allowedExtensions = effectiveExtensions,
                    maxFileSizeBytes = maxFileSizeBytes
                )
                if (!decision.shouldIndex) continue

                val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                val canonicalUri = if (isVaultRoot && (ext == "md" || ext == "markdown")) {
                    KnowledgeUri.forNote(child.absolutePath)
                } else {
                    KnowledgeUri.forFile(child.absolutePath)
                }

                val extractedText = runCatching {
                    val entry = FileEntry(
                        path = child.absolutePath,
                        name = child.name,
                        isDirectory = false,
                        sizeBytes = child.length(),
                        lastModifiedMillis = child.lastModified(),
                        extension = ext,
                        mimeType = "text/plain"
                    )
                    FileContentSearchEngine.extractSearchableText(entry)
                }.getOrNull().orEmpty()

                val sidecar = TagSpacesSidecarCodec.readFileSidecar(child)
                val tags = TagSpacesSidecarCodec.getAllTagsForFile(child)
                if (extractedText.isBlank() && sidecar?.description.isNullOrBlank() && tags.isEmpty()) {
                    continue
                }

                val doc = MediaKnowledgeDocumentBuilder.buildForFile(
                    canonicalUri = canonicalUri,
                    fileName = child.name,
                    folderPath = child.parentFile?.name.orEmpty(),
                    extractedText = extractedText,
                    sidecarDescription = sidecar?.description,
                    tags = tags,
                    lastModifiedMillis = child.lastModified(),
                    chunkWordLimit = profile.chunkWordLimit,
                    chunkWordOverlap = profile.chunkWordOverlap,
                    maxChunks = maxChunksPerFile
                )

                if (existingHashes[canonicalUri] == doc.contentHash) continue

                val vectors = ArrayList<FloatArray>(doc.chunks.size)
                var embedFailed = false
                for (chunk in doc.chunks) {
                    val vec = runCatching {
                        MediaKnowledgeEmbedder.embedText(appCtx, chunk, profile)
                    }.getOrNull()
                    if (vec == null) {
                        embedFailed = true
                        break
                    }
                    vectors.add(vec)
                }
                if (!embedFailed && vectors.size == doc.chunks.size) {
                    knowledgeStore.saveDocumentWithEmbeddings(
                        doc = doc,
                        chunkEmbeddings = vectors,
                        modelId = profile.knowledgeModelId
                    )
                    indexed++
                }
            }
        }
        return indexed
    }

    /**
     * Reciprocal Rank Fusion (RRF) combining ranked lexical hits and ranked semantic hits.
     *
     * Formula: `score(d) = lexicalWeight / (k + rank_lex) + semanticWeight / (k + rank_sem)`
     */
    fun fuseLexicalAndSemantic(
        lexicalRanked: List<UnifiedKnowledgeHit>,
        semanticRanked: List<UnifiedKnowledgeHit>,
        k: Float = DEFAULT_RRF_K,
        lexicalWeight: Float = 1.0f,
        semanticWeight: Float = 1.0f,
        limit: Int = 50
    ): List<UnifiedKnowledgeHit> {
        val byUri = LinkedHashMap<String, UnifiedKnowledgeHit>()

        lexicalRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = lexicalWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, lexicalRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    lexicalRank = minOf(existing.lexicalRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        semanticRanked.forEachIndexed { idx, hit ->
            val rank = idx + 1
            val rrf = semanticWeight / (k + rank)
            val existing = byUri[hit.uri]
            if (existing == null) {
                byUri[hit.uri] = hit.copy(fusedScore = rrf, semanticRank = rank)
            } else {
                byUri[hit.uri] = existing.copy(
                    fusedScore = existing.fusedScore + rrf,
                    semanticRank = minOf(existing.semanticRank ?: rank, rank),
                    snippet = existing.snippet.ifBlank { hit.snippet }
                )
            }
        }

        return byUri.values
            .sortedByDescending { it.fusedScore }
            .take(limit)
    }

    suspend fun indexAllKnowledgeRoots(
        context: Context,
        maxFilesPerRoot: Int? = null
    ): Int {
        val appCtx = context.applicationContext
        val effectiveLimit = maxFilesPerRoot ?: KnowledgeIndexingSettings.load(appCtx).maxFilesPerPass
        var totalIndexed = 0
        for ((rootDir, isVault) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            totalIndexed += indexDirectoryIntoKnowledgeStore(
                context = appCtx,
                rootDir = rootDir,
                isVaultRoot = isVault,
                maxFilesPerPass = effectiveLimit
            )
        }
        return totalIndexed
    }

    fun countVaultNotes(context: Context): Int {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
        return countIndexableFilesInDir(
            root = root,
            ignoredDirectories = tuning.effectiveIgnoredDirectories,
            allowedExtensions = tuning.effectiveExtensions,
            maxFileSizeBytes = tuning.maxFileSizeBytes
        )
    }

    fun countAllKnowledgeFiles(context: Context): Int {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes
        val seenPaths = HashSet<String>()
        var count = 0
        for ((root, _) in KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)) {
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<File>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val dir = stack.removeFirst()
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        if (!isIgnoredDirectoryName(child.name, effectiveIgnored)) stack.add(child)
                    } else {
                        val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                        if (ext in effectiveExtensions &&
                            child.length() in 1L..maxFileSizeBytes &&
                            seenPaths.add(child.absolutePath)
                        ) {
                            count++
                        }
                    }
                }
            }
        }
        return count
    }

    private fun countIndexableFilesInDir(
        root: File,
        ignoredDirectories: Set<String> = DEFAULT_IGNORED_DIRECTORIES,
        allowedExtensions: Set<String> = INDEXABLE_EXTENSIONS,
        maxFileSizeBytes: Long = MAX_FILE_SIZE_BYTES
    ): Int {
        if (!root.exists() || !root.isDirectory) return 0
        var count = 0
        val stack = ArrayDeque<File>()
        stack.add(root)
        while (stack.isNotEmpty()) {
            val dir = stack.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (child.isDirectory) {
                    if (!isIgnoredDirectoryName(child.name, ignoredDirectories)) stack.add(child)
                } else {
                    val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                    if (ext in allowedExtensions && child.length() in 1L..maxFileSizeBytes) count++
                }
            }
        }
        return count
    }

    /**
     * Searches the local Markdown Vault (notes, clips, daily notes) and indexed local folders.
     * When [query] is blank, returns the most recently modified notes/docs.
     */
    fun searchVaultAndIndexedDocs(
        context: Context,
        query: String,
        limit: Int = 25
    ): List<UnifiedKnowledgeHit> {
        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val effectiveIgnored = tuning.effectiveIgnoredDirectories
        val effectiveExtensions = tuning.effectiveExtensions
        val maxFileSizeBytes = tuning.maxFileSizeBytes

        val roots = KnowledgeVaultManager.getAllKnowledgeRoots(appCtx)
        if (roots.isEmpty()) return emptyList()
        val tokens = query.trim().lowercase(Locale.ROOT)
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }

        val seenPaths = HashSet<String>()
        val candidates = ArrayList<Pair<Long, UnifiedKnowledgeHit>>()
        for ((root, isVaultRoot) in roots) {
            if (!root.exists() || !root.isDirectory) continue
            val stack = ArrayDeque<File>()
            stack.add(root)
            while (stack.isNotEmpty()) {
                val dir = stack.removeFirst()
                val children = dir.listFiles() ?: continue
                for (child in children) {
                    if (child.isDirectory) {
                        if (!isIgnoredDirectoryName(child.name, effectiveIgnored)) stack.add(child)
                        continue
                    }
                    val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                    if (ext !in effectiveExtensions || child.length() > maxFileSizeBytes) continue
                    if (!seenPaths.add(child.absolutePath)) continue

                    val rawText = when (ext) {
                        "md", "markdown", "txt", "org", "json", "csv", "log" -> {
                            runCatching { child.readText(Charsets.UTF_8).take(32_768) }.getOrDefault("")
                        }
                        else -> ""
                    }
                    val parsed = if (ext == "md" || ext == "markdown") {
                        KnowledgeVaultManager.parseMarkdownWithFrontmatter(rawText, child.nameWithoutExtension)
                    } else {
                        null
                    }
                    val sidecar = TagSpacesSidecarCodec.readFileSidecar(child)
                    val title = parsed?.metadata?.title ?: child.name
                    val body = parsed?.body ?: rawText
                    val tags = (parsed?.metadata?.tags.orEmpty() + TagSpacesSidecarCodec.getAllTagsForFile(child)).distinct()
                    val searchable = buildString {
                        append(title).append(' ')
                        append(child.name).append(' ')
                        append(tags.joinToString(" ")).append(' ')
                        append(sidecar?.description.orEmpty()).append(' ')
                        append(body)
                    }.lowercase(Locale.ROOT)

                    val score: Float
                    val snippet: String
                    if (tokens.isEmpty()) {
                        score = 1.0f
                        snippet = body.replace(Regex("\\s+"), " ").trim().take(160)
                    } else {
                        val matchedTokens = tokens.count { it in searchable }
                        if (matchedTokens == 0) continue
                        val titleHits = tokens.count { it in title.lowercase(Locale.ROOT) }
                        score = (matchedTokens.toFloat() / tokens.size.toFloat()) + (titleHits * 0.5f)
                        val firstTok = tokens.firstOrNull { it in body.lowercase(Locale.ROOT) }
                        snippet = if (firstTok != null) {
                            val idx = body.lowercase(Locale.ROOT).indexOf(firstTok)
                            val start = (idx - 40).coerceAtLeast(0)
                            val end = (idx + 120).coerceAtMost(body.length)
                            body.substring(start, end).replace(Regex("\\s+"), " ").trim()
                        } else {
                            body.replace(Regex("\\s+"), " ").trim().take(160)
                        }
                    }

                    val kind = if (isVaultRoot && (ext == "md" || ext == "markdown")) KnowledgeKind.NOTE else KnowledgeKind.FILE
                    val uri = if (kind == KnowledgeKind.NOTE) {
                        KnowledgeUri.forNote(child.absolutePath)
                    } else {
                        KnowledgeUri.forFile(child.absolutePath)
                    }
                    candidates.add(
                        child.lastModified() to UnifiedKnowledgeHit(
                            uri = uri,
                            kind = kind,
                            title = title,
                            snippet = snippet,
                            fusedScore = score,
                            tags = tags
                        )
                    )
                }
            }
        }

        return candidates
            .sortedWith(compareByDescending<Pair<Long, UnifiedKnowledgeHit>> { it.second.fusedScore }.thenByDescending { it.first })
            .take(limit)
            .map { it.second }
    }
}
