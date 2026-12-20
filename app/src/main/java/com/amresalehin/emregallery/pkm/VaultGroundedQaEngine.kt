package com.amresalehin.emregallery.pkm

import android.app.ActivityManager
import android.content.Context
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import com.amresalehin.emregallery.semantic.MediaKnowledgeEmbedder
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import java.io.File

data class VaultQaCitation(
    val index: Int,
    val title: String,
    val uri: String,
    val localPath: String?,
    val chunkIndex: Int? = null,
    val sectionLabel: String? = null
)

data class VaultQaAnswer(
    val answerText: String,
    val citations: List<VaultQaCitation>,
    val engineLabel: String,
    val isExtractiveFallback: Boolean,
    val suggestedActions: List<VaultAssistantAction> = emptyList()
)

data class VaultQaTurn(
    val question: String,
    val answer: VaultQaAnswer
)

/**
 * Grounded Q&A engine over matched Vault notes and indexed local documents.
 *
 * Performs passage-level chunk retrieval from [MediaKnowledgeStore] (with page/section
 * citations), honors optional [VaultWorkspace] system prompts and pinned folders/files,
 * uses [ContextCompactor] to fit ranked passages and recent conversation turns within
 * the RAM-scaled token window, runs on-device generation via [LlamaCppBridge] or remote
 * Ollama/cloud via [CustomAiClient.completeText], and parses structured PKM action hints.
 */
object VaultGroundedQaEngine {

    private const val MAX_FILE_READ_CHARS = 1600
    private const val DEFAULT_THREADS = 4
    private const val MAX_CHUNKS_PER_URI = 3
    private val PAGE_MARKER_REGEX = Regex("""\[Page\s+(\d+)]""", RegexOption.IGNORE_CASE)
    private val HEADING_REGEX = Regex("""(?:^|\n)#{1,4}\s+([^\n]{2,48})""")

    private const val ACTION_HINT_SUFFIX =
        "When helpful, you may end with an optional action tag on its own line: " +
            "[ACTION:SAVE_NOTE|Short Title], [ACTION:DAILY_NOTE], or [ACTION:TAG_FILES|tag1,tag2]."

    suspend fun answer(
        context: Context,
        query: String,
        vaultHits: List<UnifiedKnowledgeHit>,
        conversationHistory: List<Pair<String, String>> = emptyList(),
        workspace: VaultWorkspace? = null
    ): VaultQaAnswer {
        val cleanQuery = query.trim()
        val appCtx = context.applicationContext

        val pinnedUris = if (workspace != null) {
            VaultWorkspaceStore.resolveWorkspacePinnedUris(appCtx, workspace)
        } else {
            emptySet()
        }

        if (cleanQuery.isEmpty() || (vaultHits.isEmpty() && pinnedUris.isEmpty())) {
            return VaultQaAnswer(
                answerText = "No matching Vault notes found for this query.",
                citations = emptyList(),
                engineLabel = "Vault",
                isExtractiveFallback = true
            )
        }

        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val rankedChunks = buildPassageChunks(
            appCtx = appCtx,
            query = cleanQuery,
            vaultHits = vaultHits,
            pinnedUris = pinnedUris,
            maxChunks = tuning.qaMaxSourceChunks
        )

        if (rankedChunks.isEmpty()) {
            return VaultQaAnswer(
                answerText = "No readable excerpts found for this query.",
                citations = emptyList(),
                engineLabel = "Vault",
                isExtractiveFallback = true
            )
        }

        val totalRamBytes = runCatching {
            val am = appCtx.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val memInfo = ActivityManager.MemoryInfo()
            am?.getMemoryInfo(memInfo)
            memInfo.totalMem
        }.getOrDefault(0L)

        val resolvedContextWindow = if (tuning.qaContextWindowTokens > 0) {
            tuning.qaContextWindowTokens
        } else {
            ContextCompactor.recommendContextWindowTokens(totalRamBytes)
        }

        val compacted = ContextCompactor.buildGroundedPrompt(
            userQuery = cleanQuery,
            rankedChunks = rankedChunks,
            contextWindowTokens = resolvedContextWindow,
            requestedMaxPredictTokens = tuning.qaMaxResponseTokens,
            conversationHistory = conversationHistory
        )

        val citations = compacted.includedCitations.mapIndexed { idx, chunk ->
            VaultQaCitation(
                index = idx + 1,
                title = chunk.title,
                uri = chunk.sourceUri,
                localPath = KnowledgeUri.extractLocalPath(chunk.sourceUri),
                chunkIndex = chunk.chunkIndex,
                sectionLabel = chunk.sectionLabel
            )
        }

        val baseSysPrompt = workspace?.systemPrompt?.trim()?.takeIf { it.isNotEmpty() }
            ?: tuning.qaSystemPrompt.trim()
        val sysPrompt = buildString {
            if (baseSysPrompt.isNotEmpty()) {
                appendLine(baseSysPrompt)
            }
            append(ACTION_HINT_SUFFIX)
        }.trim()

        val fullPrompt = buildString {
            if (sysPrompt.isNotEmpty()) {
                appendLine(sysPrompt)
                appendLine()
            }
            append(compacted.formattedPrompt)
        }

        // 1. Prefer local on-device GGUF model if installed.
        val installedModel = runCatching { AiOcrEnricher.installedModels(appCtx).firstOrNull() }.getOrNull()
        if (installedModel != null && LlamaCppBridge.isAvailable()) {
            val gguf = DeepReadModelManager.ggufFile(appCtx, installedModel)
            if (DeepReadModelManager.isValidGgufFile(gguf)) {
                val generated = runCatching {
                    LlamaCppBridge.generateText(
                        modelPath = gguf.absolutePath,
                        prompt = fullPrompt,
                        grammar = null,
                        maxTokens = tuning.qaMaxResponseTokens,
                        threads = DEFAULT_THREADS
                    ).trim()
                }.getOrNull()
                if (!generated.isNullOrBlank()) {
                    val (cleanAnswer, actions) = VaultAssistantActions.parseActionsFromAnswer(generated)
                    return VaultQaAnswer(
                        answerText = cleanAnswer.ifBlank { generated },
                        citations = citations,
                        engineLabel = installedModel.shortName,
                        isExtractiveFallback = false,
                        suggestedActions = actions
                    )
                }
            }
        }

        // 2. Fallback to configured cloud / Ollama endpoint from AI Settings.
        val remoteConfig = runCatching { AiPreferencesManager(appCtx).currentConfig() }.getOrNull()
        if (remoteConfig != null &&
            remoteConfig.enabled &&
            remoteConfig.isConfigured &&
            !LocalVlmVisionAnalyzer.isOnDeviceEndpoint(remoteConfig.baseUrl)
        ) {
            val remoteText = CustomAiClient().completeText(
                config = remoteConfig,
                prompt = compacted.formattedPrompt,
                systemPrompt = sysPrompt.ifBlank { null }
            ).getOrNull()?.trim()
            if (!remoteText.isNullOrBlank()) {
                val label = remoteConfig.modelId.trim().ifBlank { "Cloud AI" }
                val (cleanAnswer, actions) = VaultAssistantActions.parseActionsFromAnswer(remoteText)
                return VaultQaAnswer(
                    answerText = cleanAnswer.ifBlank { remoteText },
                    citations = citations,
                    engineLabel = label,
                    isExtractiveFallback = false,
                    suggestedActions = actions
                )
            }
        }

        // 3. Final offline fallback: cited extractive summary.
        val extractive = buildExtractiveSummary(compacted.includedCitations)
        return VaultQaAnswer(
            answerText = extractive,
            citations = citations,
            engineLabel = "Extractive summary",
            isExtractiveFallback = true
        )
    }

    /**
     * Retrieves the highest-scoring individual passages from [MediaKnowledgeStore] for
     * the candidate URIs (including workspace-pinned files), falling back cleanly to
     * file-head excerpts for any unindexed or lexical-only hits.
     */
    private suspend fun buildPassageChunks(
        appCtx: Context,
        query: String,
        vaultHits: List<UnifiedKnowledgeHit>,
        pinnedUris: Set<String>,
        maxChunks: Int
    ): List<GroundedContextChunk> {
        val hitByUri = LinkedHashMap<String, UnifiedKnowledgeHit>(vaultHits.size)
        vaultHits.forEach { hitByUri.putIfAbsent(it.uri, it) }

        val candidateUris = LinkedHashSet<String>()
        candidateUris.addAll(pinnedUris)
        vaultHits.forEach { candidateUris.add(it.uri) }

        val result = ArrayList<GroundedContextChunk>()
        val coveredUris = HashSet<String>()

        // Passage-level semantic chunk retrieval when the text embedder is installed.
        val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
        val queryVec = runCatching {
            MediaKnowledgeEmbedder.embedText(appCtx, query, profile)
        }.getOrNull()

        if (queryVec != null && queryVec.isNotEmpty() && candidateUris.isNotEmpty()) {
            val chunkHits = runCatching {
                MediaKnowledgeStore.getInstance(appCtx).searchSimilarChunks(
                    queryEmbedding = queryVec,
                    candidateUris = candidateUris,
                    minSimilarity = 0.15f,
                    limit = (maxChunks * 2).coerceAtLeast(6),
                    maxChunksPerUri = MAX_CHUNKS_PER_URI,
                    modelId = profile.knowledgeModelId
                )
            }.getOrDefault(emptyList())

            for (chunkHit in chunkHits) {
                if (result.size >= maxChunks) break
                val title = resolveTitleForUri(chunkHit.mediaUri, hitByUri)
                val section = extractSectionLabel(chunkHit.chunkText, chunkHit.chunkIndex)
                val boost = if (chunkHit.mediaUri in pinnedUris) 0.08f else 0f
                result.add(
                    GroundedContextChunk(
                        sourceUri = chunkHit.mediaUri,
                        title = title,
                        text = chunkHit.chunkText,
                        score = chunkHit.similarity + boost,
                        chunkIndex = chunkHit.chunkIndex,
                        sectionLabel = section
                    )
                )
                coveredUris.add(chunkHit.mediaUri)
            }
        }

        // Fill remaining budget from vaultHits or pinned files not yet covered by chunk vectors.
        for (hit in vaultHits) {
            if (result.size >= maxChunks) break
            if (hit.uri in coveredUris) continue
            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
            val richBody = readExcerptForQa(localPath, fallback = hit.snippet)
            if (richBody.isBlank()) continue
            result.add(
                GroundedContextChunk(
                    sourceUri = hit.uri,
                    title = hit.title,
                    text = richBody,
                    score = hit.fusedScore,
                    chunkIndex = 0,
                    sectionLabel = extractSectionLabel(richBody, 0)
                )
            )
            coveredUris.add(hit.uri)
        }

        for (uri in pinnedUris) {
            if (result.size >= maxChunks) break
            if (uri in coveredUris) continue
            val localPath = KnowledgeUri.extractLocalPath(uri)
            val richBody = readExcerptForQa(localPath, fallback = "")
            if (richBody.isBlank()) continue
            result.add(
                GroundedContextChunk(
                    sourceUri = uri,
                    title = resolveTitleForUri(uri, hitByUri),
                    text = richBody,
                    score = 0.50f,
                    chunkIndex = 0,
                    sectionLabel = extractSectionLabel(richBody, 0)
                )
            )
            coveredUris.add(uri)
        }

        return result.sortedByDescending { it.score }.take(maxChunks)
    }

    internal fun extractSectionLabel(chunkText: String, chunkIndex: Int): String? {
        PAGE_MARKER_REGEX.find(chunkText)?.let { match ->
            return "Page ${match.groupValues[1]}"
        }
        HEADING_REGEX.find(chunkText)?.let { match ->
            val heading = match.groupValues[1].trim()
            if (heading.isNotEmpty()) return heading.take(24)
        }
        return if (chunkIndex > 0) "Part ${chunkIndex + 1}" else null
    }

    private fun resolveTitleForUri(
        uri: String,
        hitByUri: Map<String, UnifiedKnowledgeHit>
    ): String {
        hitByUri[uri]?.title?.takeIf { it.isNotBlank() }?.let { return it }
        val localPath = KnowledgeUri.extractLocalPath(uri)
        if (!localPath.isNullOrBlank()) {
            return File(localPath).name.ifBlank { uri }
        }
        return uri
    }

    private fun readExcerptForQa(localPath: String?, fallback: String): String {
        if (localPath.isNullOrBlank()) return fallback
        val file = File(localPath)
        if (!file.exists() || !file.isFile || !file.canRead()) return fallback
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        if (ext !in setOf("md", "markdown", "txt", "json", "csv", "log", "org")) return fallback
        return runCatching {
            val raw = file.readText(Charsets.UTF_8)
            val cleaned = if (ext == "md" || ext == "markdown") {
                KnowledgeVaultManager.parseMarkdownWithFrontmatter(raw, file.nameWithoutExtension).body
            } else {
                raw
            }
            cleaned.trim().take(MAX_FILE_READ_CHARS).ifBlank { fallback }
        }.getOrDefault(fallback)
    }

    private fun buildExtractiveSummary(chunks: List<GroundedContextChunk>): String {
        if (chunks.isEmpty()) return "No grounded excerpts fit within the context window."
        return chunks.mapIndexed { idx, chunk ->
            val preview = chunk.text
                .replace(Regex("\\s+"), " ")
                .trim()
                .take(220)
                .let { if (chunk.text.length > 220) "$it…" else it }
            val sectionSuffix = chunk.sectionLabel
                ?.takeIf { it.isNotBlank() }
                ?.let { " · $it" }
                .orEmpty()
            "[${idx + 1}] ${chunk.title}$sectionSuffix: $preview"
        }.joinToString("\n\n")
    }
}
