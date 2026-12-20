package com.amresalehin.emregallery.pkm

import android.app.ActivityManager
import android.content.Context
import com.amresalehin.emregallery.ai.CustomAiClient
import com.amresalehin.emregallery.data.preferences.AiPreferencesManager
import com.amresalehin.emregallery.ocr.vlm.AiOcrEnricher
import com.amresalehin.emregallery.ocr.vlm.DeepReadModelManager
import com.amresalehin.emregallery.ocr.vlm.LlamaCppBridge
import com.amresalehin.emregallery.ocr.vlm.LocalVlmVisionAnalyzer
import java.io.File

data class VaultQaCitation(
    val index: Int,
    val title: String,
    val uri: String,
    val localPath: String?
)

data class VaultQaAnswer(
    val answerText: String,
    val citations: List<VaultQaCitation>,
    val engineLabel: String,
    val isExtractiveFallback: Boolean
)

data class VaultQaTurn(
    val question: String,
    val answer: VaultQaAnswer
)

/**
 * Grounded Q&A engine over matched Vault notes and indexed local documents.
 *
 * Uses [ContextCompactor] to fit ranked chunks and recent conversation turns within the
 * user's configured or RAM-scaled token window, runs on-device generation via [LlamaCppBridge]
 * when a local GGUF model is installed, falls back to the user's configured remote/Ollama
 * endpoint via [CustomAiClient.completeText], and finally falls back cleanly to a cited
 * extractive summary when no LLM is available.
 */
object VaultGroundedQaEngine {

    private const val MAX_FILE_READ_CHARS = 1600
    private const val DEFAULT_THREADS = 4

    suspend fun answer(
        context: Context,
        query: String,
        vaultHits: List<UnifiedKnowledgeHit>,
        conversationHistory: List<Pair<String, String>> = emptyList()
    ): VaultQaAnswer {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty() || vaultHits.isEmpty()) {
            return VaultQaAnswer(
                answerText = "No matching Vault notes found for this query.",
                citations = emptyList(),
                engineLabel = "Vault",
                isExtractiveFallback = true
            )
        }

        val appCtx = context.applicationContext
        val tuning = KnowledgeIndexingSettings.load(appCtx)
        val rankedChunks = vaultHits.take(tuning.qaMaxSourceChunks).map { hit ->
            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
            val richBody = readExcerptForQa(localPath, fallback = hit.snippet)
            GroundedContextChunk(
                sourceUri = hit.uri,
                title = hit.title,
                text = richBody,
                score = hit.fusedScore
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
                localPath = KnowledgeUri.extractLocalPath(chunk.sourceUri)
            )
        }

        val sysPrompt = tuning.qaSystemPrompt.trim()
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
                    return VaultQaAnswer(
                        answerText = generated,
                        citations = citations,
                        engineLabel = installedModel.shortName,
                        isExtractiveFallback = false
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
                return VaultQaAnswer(
                    answerText = remoteText,
                    citations = citations,
                    engineLabel = label,
                    isExtractiveFallback = false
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
            "[${idx + 1}] ${chunk.title}: $preview"
        }.joinToString("\n\n")
    }
}
