package com.amresalehin.emregallery.ui

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.automirrored.outlined.ArrowForward
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.core.content.FileProvider
import com.amresalehin.emregallery.pkm.FileSidecarMeta
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeLinkStore
import com.amresalehin.emregallery.pkm.KnowledgeUri
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.SidecarTag
import com.amresalehin.emregallery.pkm.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeHit
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.pkm.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.VaultQaAnswer
import com.amresalehin.emregallery.pkm.VaultQaTurn
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun isInAppEditableTextFile(file: File): Boolean {
    val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
    return ext in setOf("md", "markdown", "txt", "org")
}

@Composable
fun VaultFolderPickerDialog(
    currentPath: String,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoot = remember {
        com.amresalehin.emregallery.files.FileExplorerEngine.primaryStorageRootPath()
    }
    val initialPath = remember(currentPath, storageRoot) {
        val currentDir = File(currentPath)
        if (currentPath.isNotBlank() &&
            currentDir.exists() &&
            currentDir.isDirectory &&
            currentDir.canRead() &&
            currentDir.absolutePath.startsWith(storageRoot)
        ) {
            currentDir.absolutePath
        } else {
            storageRoot
        }
    }

    FolderPickerDialog(
        initialPath = initialPath,
        title = "Vault Folder",
        onSelect = { chosen ->
            val trimmed = chosen.trim()
            if (trimmed.isEmpty()) return@FolderPickerDialog
            scope.launch {
                val success = withContext(Dispatchers.IO) {
                    runCatching {
                        val target = File(trimmed)
                        if (!target.exists()) target.mkdirs()
                        if (!target.exists() || !target.isDirectory) return@runCatching false
                        KnowledgeVaultManager.setCustomVaultRoot(context.applicationContext, target.absolutePath)
                        KnowledgeLinkEvents.notifyChanged()
                        true
                    }.getOrDefault(false)
                }
                if (success) {
                    Toast.makeText(context, "Vault folder updated", Toast.LENGTH_SHORT).show()
                    onUpdated()
                } else {
                    Toast.makeText(context, "Could not access folder", Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = onDismiss
    )
}

@Composable
fun AddIndexedFolderDialog(
    onDismiss: () -> Unit,
    onAdded: (File) -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val storageRoot = remember {
        com.amresalehin.emregallery.files.FileExplorerEngine.primaryStorageRootPath()
    }

    FolderPickerDialog(
        initialPath = storageRoot,
        title = "Add Local Folder",
        onSelect = { chosen ->
            val trimmed = chosen.trim()
            if (trimmed.isEmpty()) return@FolderPickerDialog
            scope.launch {
                val addedDir = withContext(Dispatchers.IO) {
                    val dir = File(trimmed)
                    if (KnowledgeVaultManager.addIndexedFolder(context.applicationContext, dir.absolutePath)) {
                        dir
                    } else {
                        null
                    }
                }
                if (addedDir != null) {
                    Toast.makeText(context, "Added ${addedDir.name}", Toast.LENGTH_SHORT).show()
                    onAdded(addedDir)
                } else {
                    Toast.makeText(context, "Folder not found or inaccessible", Toast.LENGTH_SHORT).show()
                }
            }
        },
        onDismiss = onDismiss
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileSidecarEditorDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {},
    onSavedPaths: ((List<String>) -> Unit)? = null
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var existingMeta by remember { mutableStateOf<FileSidecarMeta?>(null) }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }
    var newTagInput by remember { mutableStateOf("") }
    var descriptionText by remember { mutableStateOf("") }
    val isDir = remember(file.absolutePath) { file.isDirectory }
    var embedInFilename by remember(file.absolutePath) {
        mutableStateOf(!file.isDirectory && TagSpacesSidecarCodec.extractFilenameTags(file.name).isNotEmpty())
    }
    var hadFilenameTags by remember(file.absolutePath) {
        mutableStateOf(!file.isDirectory && TagSpacesSidecarCodec.extractFilenameTags(file.name).isNotEmpty())
    }

    LaunchedEffect(file.absolutePath) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            val sidecar = TagSpacesSidecarCodec.readFileSidecar(file)
            val filenameTags = if (file.isDirectory) emptyList() else TagSpacesSidecarCodec.extractFilenameTags(file.name)
            val mergedTags = buildList {
                sidecar?.tags?.forEach { add(it.title) }
                addAll(filenameTags)
            }.mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }.distinct()
            Triple(sidecar, mergedTags, sidecar?.description.orEmpty())
        }
        existingMeta = loaded.first
        tags = loaded.second
        descriptionText = loaded.third
        isLoading = false
    }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column {
                Text(
                    text = if (isDir) "Folder Tags & Note" else "Tags & Note",
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = file.name,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        },
        text = {
            if (isLoading) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 20.dp),
                    contentAlignment = Alignment.Center
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
            } else {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (tags.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            tags.forEach { tag ->
                                Surface(
                                    shape = CircleShape,
                                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                    ),
                                    modifier = Modifier
                                        .clip(CircleShape)
                                        .clickable { tags = tags.filterNot { it == tag } }
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelMedium,
                                            color = MaterialTheme.colorScheme.onSurface
                                        )
                                        Spacer(Modifier.width(4.dp))
                                        Icon(
                                            imageVector = Icons.Outlined.Close,
                                            contentDescription = "Remove tag",
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(12.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        OutlinedTextField(
                            value = newTagInput,
                            onValueChange = { newTagInput = it },
                            placeholder = { Text("Add tag") },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = {
                                val cleaned = TagSpacesSidecarCodec.sanitizeTagTitle(
                                    newTagInput.trim().removePrefix("#")
                                )
                                if (!cleaned.isNullOrBlank() && cleaned !in tags) {
                                    tags = tags + cleaned
                                }
                                newTagInput = ""
                            }
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Add,
                                contentDescription = "Add tag",
                                tint = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }

                    if (!isDir) {
                        val previewName = remember(file.name, tags, embedInFilename) {
                            if (embedInFilename) {
                                TagSpacesSidecarCodec.generateTaggedFileName(file.name, tags)
                            } else {
                                TagSpacesSidecarCodec.stripFilenameTags(file.name)
                            }
                        }
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "Embed tags in filename",
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = previewName,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Switch(
                                checked = embedInFilename,
                                onCheckedChange = { embedInFilename = it },
                                colors = SwitchDefaults.colors(
                                    checkedThumbColor = MaterialTheme.colorScheme.inverseOnSurface,
                                    checkedTrackColor = MaterialTheme.colorScheme.inverseSurface,
                                    uncheckedThumbColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                    uncheckedTrackColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                                    uncheckedBorderColor = MaterialTheme.colorScheme.outlineVariant
                                )
                            )
                        }
                    }

                    OutlinedTextField(
                        value = descriptionText,
                        onValueChange = { descriptionText = it },
                        placeholder = { Text("Markdown description, [[wikilinks]], or notes…") },
                        minLines = 3,
                        maxLines = 6,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (isSaving || isLoading) return@Button
                    val pendingTag = TagSpacesSidecarCodec.sanitizeTagTitle(
                        newTagInput.trim().removePrefix("#")
                    )
                    val finalTags = if (!pendingTag.isNullOrBlank() && pendingTag !in tags) {
                        tags + pendingTag
                    } else {
                        tags
                    }
                    isSaving = true
                    scope.launch {
                        val saved = withContext(Dispatchers.IO) {
                            var targetFile = file
                            if (!isDir && (embedInFilename || hadFilenameTags)) {
                                val desiredName = if (embedInFilename) {
                                    TagSpacesSidecarCodec.generateTaggedFileName(file.name, finalTags)
                                } else {
                                    TagSpacesSidecarCodec.stripFilenameTags(file.name)
                                }
                                if (desiredName.isNotBlank() && desiredName != file.name) {
                                    val candidate = File(file.parentFile, desiredName)
                                    if (!candidate.exists() && file.renameTo(candidate)) {
                                        TagSpacesSidecarCodec.syncSidecarOnRename(file, candidate)
                                        targetFile = candidate
                                    }
                                }
                            }
                            val base = existingMeta ?: FileSidecarMeta()
                            val updated = base.copy(
                                tags = finalTags.map { SidecarTag(title = it) },
                                description = descriptionText.trim(),
                                lastUpdated = System.currentTimeMillis()
                            )
                            val ok = TagSpacesSidecarCodec.writeFileSidecar(targetFile, updated)
                            if (ok) {
                                val appCtx = context.applicationContext
                                val ext = TagSpacesSidecarCodec.extractFileExtension(targetFile.name)
                                val isVaultNote = !targetFile.isDirectory &&
                                    (ext == "md" || ext == "markdown") &&
                                    UnifiedKnowledgeIndexer.isPathInsideRoot(
                                        targetFile.absolutePath,
                                        KnowledgeVaultManager.resolveVaultRoot(appCtx).absolutePath
                                    )
                                val uri = if (isVaultNote) {
                                    KnowledgeUri.forNote(targetFile.absolutePath)
                                } else {
                                    KnowledgeUri.forFile(targetFile.absolutePath)
                                }
                                val combined = buildString {
                                    append(descriptionText.trim())
                                    if (finalTags.isNotEmpty()) {
                                        append("\n")
                                        append(finalTags.joinToString(" ") { "#$it" })
                                    }
                                }
                                KnowledgeLinkStore.getInstance(appCtx)
                                    .syncLinksFromText(uri, combined)
                                KnowledgeLinkEvents.notifyChanged()
                                if (!targetFile.isDirectory) {
                                    runCatching { UnifiedKnowledgeIndexer.indexSingleFile(appCtx, targetFile) }
                                }
                            }
                            ok to listOf(file.absolutePath, targetFile.absolutePath).distinct()
                        }
                        val ok = saved.first
                        val affectedPaths = saved.second
                        isSaving = false
                        Toast.makeText(
                            context,
                            if (ok) "Saved sidecar metadata" else "Could not write sidecar",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (ok) {
                            onSavedPaths?.invoke(affectedPaths)
                            onSaved()
                            onDismiss()
                        }
                    }
                },
                enabled = !isLoading && !isSaving,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text(if (isSaving) "Saving…" else "Save")
            }
        },
        dismissButton = {
            TextButton(onClick = { if (!isSaving) onDismiss() }) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    )
}

@Composable
fun InAppMarkdownNoteDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val entry = remember(file.absolutePath) {
        com.amresalehin.emregallery.files.FileExplorerEngine.toFileEntry(file)
    }
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false
        )
    ) {
        FileViewerScreen(
            request = FileViewerRequest(
                entry = entry,
                mode = FileViewerMode.TEXT
            ),
            onBack = onDismiss,
            onShowMessage = { msg ->
                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
            },
            onFilesChanged = { onSaved() }
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun VaultSearchHitsSection(
    hits: List<UnifiedKnowledgeHit>,
    isVaultOnlyMode: Boolean,
    query: String = "",
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var activeNoteFile by remember { mutableStateOf<File?>(null) }
    // Optional scope token: "tag:<name>" or "folder:<name>", null means All hits
    var selectedScope by remember(query) { mutableStateOf<String?>(null) }
    var qaTurns by remember(query, selectedScope) { mutableStateOf<List<VaultQaTurn>>(emptyList()) }
    var followUpInput by remember(query, selectedScope) { mutableStateOf("") }
    var isAskingQa by remember(query, selectedScope) { mutableStateOf(false) }

    if (hits.isEmpty()) return

    val scopeOptions = remember(hits) {
        val folders = hits.mapNotNull { hit ->
            KnowledgeUri.extractLocalPath(hit.uri)?.let { File(it).parentFile?.name }?.takeIf { it.isNotBlank() }
        }.distinct()
        val tags = hits.flatMap { it.tags }.map { it.trim() }.filter { it.isNotEmpty() }.distinct()
        buildList {
            if (folders.size >= 2) {
                folders.take(4).forEach { add("folder:$it" to it) }
            }
            tags.take(5).forEach { add("tag:$it" to "#$it") }
        }
    }

    val scopedHits = remember(hits, selectedScope) {
        val active = selectedScope ?: return@remember hits
        when {
            active.startsWith("tag:") -> {
                val t = active.removePrefix("tag:")
                hits.filter { hit -> hit.tags.any { it.equals(t, ignoreCase = true) } }
            }
            active.startsWith("folder:") -> {
                val f = active.removePrefix("folder:")
                hits.filter { hit ->
                    KnowledgeUri.extractLocalPath(hit.uri)?.let { File(it).parentFile?.name }
                        .equals(f, ignoreCase = true)
                }
            }
            else -> hits
        }.ifEmpty { hits }
    }

    fun submitVaultQuestion(questionText: String, appendToThread: Boolean) {
        val cleanQ = questionText.trim()
        if (cleanQ.isEmpty() || isAskingQa) return
        val history = if (appendToThread) {
            qaTurns.map { it.question to it.answer.answerText }
        } else {
            emptyList()
        }
        isAskingQa = true
        scope.launch {
            val result = withContext(Dispatchers.IO) {
                VaultGroundedQaEngine.answer(
                    context = context.applicationContext,
                    query = cleanQ,
                    vaultHits = scopedHits,
                    conversationHistory = history
                )
            }
            val newTurn = VaultQaTurn(question = cleanQ, answer = result)
            qaTurns = if (appendToThread) qaTurns + newTurn else listOf(newTurn)
            if (appendToThread) followUpInput = ""
            isAskingQa = false
        }
    }

    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = if (isVaultOnlyMode) "Vault & Notes" else "From Vault",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.Bold,
                    color = MaterialTheme.colorScheme.onSurface
                )
                Text(
                    text = "${scopedHits.size}",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }

            if (query.isNotBlank()) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.inverseSurface,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable(enabled = !isAskingQa) {
                            submitVaultQuestion(query, appendToThread = false)
                        }
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp)
                    ) {
                        if (isAskingQa) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(12.dp),
                                strokeWidth = 1.5.dp,
                                color = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.inverseOnSurface,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                        Spacer(Modifier.width(5.dp))
                        Text(
                            text = if (isAskingQa) "Thinking…" else "Ask Vault",
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                    }
                }
            }
        }

        if (scopeOptions.isNotEmpty()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                val allSelected = selectedScope == null
                Surface(
                    shape = CircleShape,
                    color = if (allSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { selectedScope = null }
                ) {
                    Text(
                        text = "All",
                        style = MaterialTheme.typography.labelSmall,
                        color = if (allSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                    )
                }
                scopeOptions.forEach { (token, label) ->
                    val isSelected = selectedScope == token
                    Surface(
                        shape = CircleShape,
                        color = if (isSelected) MaterialTheme.colorScheme.inverseSurface else MaterialTheme.colorScheme.surfaceContainerHigh,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable { selectedScope = if (isSelected) null else token }
                    ) {
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = if (isSelected) MaterialTheme.colorScheme.inverseOnSurface else MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp)
                        )
                    }
                }
            }
        }

        if (qaTurns.isNotEmpty()) {
            val latestEngine = qaTurns.last().answer.engineLabel
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHighest,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.AutoAwesome,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(15.dp)
                            )
                            Text(
                                text = latestEngine,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = {
                                qaTurns = emptyList()
                                followUpInput = ""
                            },
                            modifier = Modifier.size(24.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Close,
                                contentDescription = "Dismiss answer",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(14.dp)
                            )
                        }
                    }

                    qaTurns.forEachIndexed { turnIdx, turn ->
                        if (turnIdx > 0) {
                            HorizontalDivider(
                                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                            )
                            Text(
                                text = turn.question,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Text(
                            text = turn.answer.answerText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        if (turn.answer.citations.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                turn.answer.citations.forEach { citation ->
                                    val file = citation.localPath?.let { File(it) }?.takeIf { it.exists() }
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
                                        ),
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .clickable(enabled = file != null) {
                                                if (file != null && isInAppEditableTextFile(file)) {
                                                    activeNoteFile = file
                                                }
                                            }
                                    ) {
                                        Text(
                                            text = "[${citation.index}] ${citation.title}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurface,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        OutlinedTextField(
                            value = followUpInput,
                            onValueChange = { followUpInput = it },
                            placeholder = { Text("Ask a follow-up…", style = MaterialTheme.typography.bodySmall) },
                            singleLine = true,
                            shape = RoundedCornerShape(14.dp),
                            textStyle = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f)
                        )
                        IconButton(
                            onClick = { submitVaultQuestion(followUpInput, appendToThread = true) },
                            enabled = !isAskingQa && followUpInput.isNotBlank()
                        ) {
                            if (isAskingQa) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 1.5.dp,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                            } else {
                                Icon(
                                    imageVector = Icons.AutoMirrored.Outlined.ArrowForward,
                                    contentDescription = "Send follow-up",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                    }
                }
            }
        }

        val visibleHits = if (isVaultOnlyMode) scopedHits else scopedHits.take(4)
        visibleHits.forEach { hit ->
            val localPath = KnowledgeUri.extractLocalPath(hit.uri)
            Surface(
                shape = RoundedCornerShape(16.dp),
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                border = BorderStroke(
                    1.dp,
                    MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                ),
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .clickable(enabled = !localPath.isNullOrBlank()) {
                        val file = localPath?.let { File(it) } ?: return@clickable
                        if (file.exists()) {
                            if (isInAppEditableTextFile(file)) {
                                activeNoteFile = file
                            } else {
                                runCatching {
                                    val contentUri = FileProvider.getUriForFile(
                                        context,
                                        "${context.packageName}.fileprovider",
                                        file
                                    )
                                    val intent = Intent(Intent.ACTION_VIEW).apply {
                                        setDataAndType(contentUri, "*/*")
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(intent)
                                }.onFailure {
                                    Toast.makeText(
                                        context,
                                        "Vault file: ${file.name}",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                            }
                        }
                    }
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Folder,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                        Text(
                            text = hit.title,
                            style = MaterialTheme.typography.bodyMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    if (hit.snippet.isNotBlank()) {
                        Text(
                            text = hit.snippet,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    if (hit.tags.isNotEmpty()) {
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = hit.tags.take(4).joinToString("  ") { "#$it" },
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }

    activeNoteFile?.let { file ->
        InAppMarkdownNoteDialog(
            file = file,
            onDismiss = { activeNoteFile = null }
        )
    }
}
