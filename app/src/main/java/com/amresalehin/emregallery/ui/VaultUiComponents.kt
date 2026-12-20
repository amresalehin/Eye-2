package com.amresalehin.emregallery.ui

import android.content.Intent
import android.os.Environment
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
import com.amresalehin.emregallery.pkm.VaultGroundedQaEngine
import com.amresalehin.emregallery.pkm.VaultNoteMetadata
import com.amresalehin.emregallery.pkm.VaultQaAnswer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun isInAppEditableTextFile(file: File): Boolean {
    val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
    return ext in setOf("md", "markdown", "txt", "org")
}

@Composable
fun DailyNoteQuickCaptureDialog(
    onDismiss: () -> Unit,
    onSaved: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var noteText by remember { mutableStateOf("") }
    var tagsText by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Edit,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface
            )
        },
        title = {
            Text(
                text = "Daily Note",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = noteText,
                    onValueChange = { noteText = it },
                    placeholder = { Text("Capture a thought, [[link]], or #tag…") },
                    minLines = 3,
                    maxLines = 6,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    placeholder = { Text("Tags (optional, comma-separated)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = noteText.trim()
                    if (trimmed.isEmpty() || isSaving) return@Button
                    isSaving = true
                    val parsedTags = tagsText.split(',', ' ')
                        .map { it.trim().removePrefix("#") }
                        .filter { it.isNotEmpty() }
                    scope.launch {
                        val savedFile = withContext(Dispatchers.IO) {
                            KnowledgeVaultManager.appendToDailyNote(
                                context = context.applicationContext,
                                entryText = trimmed,
                                tags = parsedTags
                            )
                        }
                        isSaving = false
                        Toast.makeText(
                            context,
                            "Appended to ${savedFile.name}",
                            Toast.LENGTH_SHORT
                        ).show()
                        onSaved(savedFile)
                        onDismiss()
                    }
                },
                enabled = noteText.isNotBlank() && !isSaving,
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
fun NewVaultNoteDialog(
    targetDir: File? = null,
    onDismiss: () -> Unit,
    onCreated: (File) -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var titleText by remember { mutableStateOf("") }
    var bodyText by remember { mutableStateOf("") }
    var tagsText by remember { mutableStateOf("") }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Outlined.FolderCopy,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface
            )
        },
        title = {
            Text(
                text = "New Vault Note",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = titleText,
                    onValueChange = { titleText = it },
                    placeholder = { Text("Note title") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = bodyText,
                    onValueChange = { bodyText = it },
                    placeholder = { Text("Write in Markdown, [[wikilinks]], or #tags…") },
                    minLines = 4,
                    maxLines = 8,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                OutlinedTextField(
                    value = tagsText,
                    onValueChange = { tagsText = it },
                    placeholder = { Text("Tags (optional, comma-separated)") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val cleanTitle = titleText.trim()
                    if (cleanTitle.isEmpty() || isSaving) return@Button
                    isSaving = true
                    val parsedTags = tagsText.split(',', ' ')
                        .map { it.trim().removePrefix("#") }
                        .filter { it.isNotEmpty() }
                    scope.launch {
                        val savedFile = withContext(Dispatchers.IO) {
                            val appCtx = context.applicationContext
                            if (targetDir != null && targetDir.exists() && targetDir.isDirectory) {
                                KnowledgeVaultManager.saveMarkdownNote(
                                    context = appCtx,
                                    title = cleanTitle,
                                    body = bodyText.trim(),
                                    tags = parsedTags,
                                    subFolder = "",
                                    vaultRootOverride = targetDir
                                )
                            } else {
                                KnowledgeVaultManager.saveMarkdownNote(
                                    context = appCtx,
                                    title = cleanTitle,
                                    body = bodyText.trim(),
                                    tags = parsedTags
                                )
                            }
                        }
                        isSaving = false
                        Toast.makeText(context, "Created ${savedFile.name}", Toast.LENGTH_SHORT).show()
                        onCreated(savedFile)
                        onDismiss()
                    }
                },
                enabled = titleText.isNotBlank() && !isSaving,
                shape = CircleShape,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.inverseSurface,
                    contentColor = MaterialTheme.colorScheme.inverseOnSurface
                )
            ) {
                Text(if (isSaving) "Saving…" else "Create")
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
fun VaultFolderPickerDialog(
    currentPath: String,
    onDismiss: () -> Unit,
    onUpdated: () -> Unit
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val sharedDocumentsVault = remember {
        File(
            Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOCUMENTS),
            "EmreVault"
        ).absolutePath
    }
    var pathInput by remember(currentPath) { mutableStateOf(currentPath) }
    var isSaving by remember { mutableStateOf(false) }

    AlertDialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        shape = RoundedCornerShape(24.dp),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        icon = {
            Icon(
                imageVector = Icons.Outlined.Folder,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onSurface
            )
        },
        title = {
            Text(
                text = "Vault Folder",
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.onSurface
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = pathInput,
                    onValueChange = { pathInput = it },
                    label = { Text("Folder path") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                    modifier = Modifier.fillMaxWidth()
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = { pathInput = sharedDocumentsVault },
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "Documents",
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    OutlinedButton(
                        onClick = {
                            val defaultDir = File(
                                context.getExternalFilesDir(null) ?: context.filesDir,
                                "EmreVault"
                            )
                            pathInput = defaultDir.absolutePath
                        },
                        shape = CircleShape,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        ),
                        modifier = Modifier.weight(1f)
                    ) {
                        Text(
                            text = "App Default",
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    val trimmed = pathInput.trim()
                    if (trimmed.isEmpty() || isSaving) return@Button
                    isSaving = true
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
                        isSaving = false
                        if (success) {
                            Toast.makeText(context, "Vault folder updated", Toast.LENGTH_SHORT).show()
                            onUpdated()
                        } else {
                            Toast.makeText(context, "Could not access folder", Toast.LENGTH_SHORT).show()
                        }
                    }
                },
                enabled = pathInput.isNotBlank() && !isSaving,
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FileSidecarEditorDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var isSaving by remember { mutableStateOf(false) }
    var existingMeta by remember { mutableStateOf<FileSidecarMeta?>(null) }
    var tags by remember { mutableStateOf<List<String>>(emptyList()) }
    var newTagInput by remember { mutableStateOf("") }
    var descriptionText by remember { mutableStateOf("") }

    LaunchedEffect(file.absolutePath) {
        isLoading = true
        val loaded = withContext(Dispatchers.IO) {
            val sidecar = TagSpacesSidecarCodec.readFileSidecar(file)
            val filenameTags = TagSpacesSidecarCodec.extractFilenameTags(file.name)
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
                    text = "Tags & Note",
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
                            val base = existingMeta ?: FileSidecarMeta()
                            val updated = base.copy(
                                tags = finalTags.map { SidecarTag(title = it) },
                                description = descriptionText.trim(),
                                lastUpdated = System.currentTimeMillis()
                            )
                            val ok = TagSpacesSidecarCodec.writeFileSidecar(file, updated)
                            if (ok) {
                                val uri = KnowledgeUri.forFile(file.absolutePath)
                                val combined = buildString {
                                    append(descriptionText.trim())
                                    if (finalTags.isNotEmpty()) {
                                        append("\n")
                                        append(finalTags.joinToString(" ") { "#$it" })
                                    }
                                }
                                KnowledgeLinkStore.getInstance(context.applicationContext)
                                    .syncLinksFromText(uri, combined)
                                KnowledgeLinkEvents.notifyChanged()
                            }
                            ok
                        }
                        isSaving = false
                        Toast.makeText(
                            context,
                            if (saved) "Saved sidecar metadata" else "Could not write sidecar",
                            Toast.LENGTH_SHORT
                        ).show()
                        if (saved) {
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun InAppMarkdownNoteDialog(
    file: File,
    onDismiss: () -> Unit,
    onSaved: () -> Unit = {}
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var isLoading by remember { mutableStateOf(true) }
    var isEditing by remember { mutableStateOf(false) }
    var isSaving by remember { mutableStateOf(false) }
    var isMarkdown by remember { mutableStateOf(true) }
    var noteTitle by remember { mutableStateOf(file.nameWithoutExtension) }
    var noteBody by remember { mutableStateOf("") }
    var noteTagsText by remember { mutableStateOf("") }
    var parsedMeta by remember { mutableStateOf<VaultNoteMetadata?>(null) }

    LaunchedEffect(file.absolutePath) {
        isLoading = true
        val ext = TagSpacesSidecarCodec.extractFileExtension(file.name)
        val md = ext == "md" || ext == "markdown"
        isMarkdown = md
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val raw = file.readText(Charsets.UTF_8)
                if (md) {
                    val parsed = KnowledgeVaultManager.parseMarkdownWithFrontmatter(
                        rawMarkdown = raw,
                        fallbackTitle = file.nameWithoutExtension
                    )
                    Triple(parsed.metadata, parsed.body, parsed.metadata.tags.joinToString(", "))
                } else {
                    Triple(
                        VaultNoteMetadata(title = file.nameWithoutExtension),
                        raw,
                        ""
                    )
                }
            }.getOrNull()
        }
        if (loaded != null) {
            parsedMeta = loaded.first
            noteTitle = loaded.first.title
            noteBody = loaded.second
            noteTagsText = loaded.third
        }
        isLoading = false
    }

    Dialog(
        onDismissRequest = { if (!isSaving) onDismiss() },
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.4f)
            ),
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .heightIn(min = 260.dp, max = 640.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(20.dp)
                    )
                    Text(
                        text = noteTitle.ifBlank { file.nameWithoutExtension },
                        style = MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f)
                    )
                    Surface(
                        shape = CircleShape,
                        color = if (isEditing) {
                            MaterialTheme.colorScheme.inverseSurface
                        } else {
                            MaterialTheme.colorScheme.surfaceContainerHighest
                        },
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable(enabled = !isLoading && !isSaving) {
                                isEditing = !isEditing
                            }
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = null,
                                tint = if (isEditing) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                },
                                modifier = Modifier.size(14.dp)
                            )
                            Spacer(Modifier.width(4.dp))
                            Text(
                                text = if (isEditing) "Preview" else "Edit",
                                style = MaterialTheme.typography.labelMedium,
                                color = if (isEditing) {
                                    MaterialTheme.colorScheme.inverseOnSurface
                                } else {
                                    MaterialTheme.colorScheme.onSurface
                                }
                            )
                        }
                    }
                    IconButton(
                        onClick = { if (!isSaving) onDismiss() },
                        modifier = Modifier.size(32.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(18.dp)
                        )
                    }
                }

                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f))

                if (isLoading) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(160.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(24.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                } else if (isEditing) {
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        if (isMarkdown) {
                            OutlinedTextField(
                                value = noteTitle,
                                onValueChange = { noteTitle = it },
                                label = { Text("Title") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                            OutlinedTextField(
                                value = noteTagsText,
                                onValueChange = { noteTagsText = it },
                                label = { Text("Tags (comma-separated)") },
                                singleLine = true,
                                shape = RoundedCornerShape(14.dp),
                                modifier = Modifier.fillMaxWidth()
                            )
                        }
                        OutlinedTextField(
                            value = noteBody,
                            onValueChange = { noteBody = it },
                            label = { Text(if (isMarkdown) "Markdown" else "Text") },
                            minLines = 8,
                            maxLines = 18,
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier.fillMaxWidth()
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(onClick = { isEditing = false }, enabled = !isSaving) {
                            Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                        Spacer(Modifier.width(8.dp))
                        Button(
                            onClick = {
                                if (isSaving) return@Button
                                isSaving = true
                                scope.launch {
                                    val saved = withContext(Dispatchers.IO) {
                                        runCatching {
                                            val cleanTags = noteTagsText.split(',', ' ')
                                                .map { it.trim().removePrefix("#") }
                                                .mapNotNull { TagSpacesSidecarCodec.sanitizeTagTitle(it) }
                                                .distinct()
                                            val updatedMeta = (parsedMeta ?: VaultNoteMetadata(title = noteTitle)).copy(
                                                title = noteTitle.trim().ifBlank { file.nameWithoutExtension },
                                                tags = cleanTags
                                            )
                                            val outText = if (isMarkdown) {
                                                KnowledgeVaultManager.renderMarkdownWithFrontmatter(
                                                    meta = updatedMeta,
                                                    body = noteBody.trim()
                                                )
                                            } else {
                                                noteBody
                                            }
                                            file.writeText(outText, Charsets.UTF_8)
                                            parsedMeta = updatedMeta
                                            val uri = if (isMarkdown) {
                                                KnowledgeUri.forNote(file.absolutePath)
                                            } else {
                                                KnowledgeUri.forFile(file.absolutePath)
                                            }
                                            KnowledgeLinkStore.getInstance(context.applicationContext)
                                                .syncLinksFromText(uri, outText)
                                            KnowledgeLinkEvents.notifyChanged()
                                            true
                                        }.getOrDefault(false)
                                    }
                                    isSaving = false
                                    if (saved) {
                                        isEditing = false
                                        Toast.makeText(context, "Saved ${file.name}", Toast.LENGTH_SHORT).show()
                                        onSaved()
                                    } else {
                                        Toast.makeText(context, "Could not save file", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            enabled = !isSaving,
                            shape = CircleShape,
                            colors = ButtonDefaults.buttonColors(
                                containerColor = MaterialTheme.colorScheme.inverseSurface,
                                contentColor = MaterialTheme.colorScheme.inverseOnSurface
                            )
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.Check,
                                contentDescription = null,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(Modifier.width(6.dp))
                            Text(if (isSaving) "Saving…" else "Save")
                        }
                    }
                } else {
                    val displayTags = remember(noteTagsText) {
                        noteTagsText.split(',', ' ')
                            .map { it.trim().removePrefix("#") }
                            .filter { it.isNotEmpty() }
                            .distinct()
                    }
                    Column(
                        modifier = Modifier
                            .weight(1f, fill = false)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        if (displayTags.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp)
                            ) {
                                displayTags.forEach { tag ->
                                    Surface(
                                        shape = CircleShape,
                                        color = MaterialTheme.colorScheme.surfaceContainerHighest,
                                        border = BorderStroke(
                                            1.dp,
                                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                        )
                                    ) {
                                        Text(
                                            text = "#$tag",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                                        )
                                    }
                                }
                            }
                        }

                        parsedMeta?.sourceUrl?.takeIf { it.isNotBlank() }?.let { url ->
                            Text(
                                text = url,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        val lines = remember(noteBody) { noteBody.lines() }
                        if (noteBody.isBlank()) {
                            Text(
                                text = "Empty note. Tap Edit to start writing.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        } else {
                            lines.forEach { rawLine ->
                                val line = rawLine.trimEnd()
                                when {
                                    line.startsWith("### ") -> Text(
                                        text = line.removePrefix("### ").trim(),
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    line.startsWith("## ") -> Text(
                                        text = line.removePrefix("## ").trim(),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    line.startsWith("# ") -> Text(
                                        text = line.removePrefix("# ").trim(),
                                        style = MaterialTheme.typography.titleLarge,
                                        fontWeight = FontWeight.Bold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                    line.startsWith("- ") || line.startsWith("* ") -> Text(
                                        text = "• ${line.drop(2).trim()}",
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        modifier = Modifier.padding(start = 6.dp)
                                    )
                                    line.isBlank() -> Spacer(Modifier.height(4.dp))
                                    else -> Text(
                                        text = line,
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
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
    var qaAnswer by remember(query) { mutableStateOf<VaultQaAnswer?>(null) }
    var isAskingQa by remember(query) { mutableStateOf(false) }

    if (hits.isEmpty()) return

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
                    text = "${hits.size}",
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
                            isAskingQa = true
                            scope.launch {
                                val result = withContext(Dispatchers.IO) {
                                    VaultGroundedQaEngine.answer(
                                        context = context.applicationContext,
                                        query = query,
                                        vaultHits = hits
                                    )
                                }
                                qaAnswer = result
                                isAskingQa = false
                            }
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

        qaAnswer?.let { answer ->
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
                    verticalArrangement = Arrangement.spacedBy(8.dp)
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
                                text = answer.engineLabel,
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                        IconButton(
                            onClick = { qaAnswer = null },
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

                    Text(
                        text = answer.answerText,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )

                    if (answer.citations.isNotEmpty()) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            answer.citations.forEach { citation ->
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
            }
        }

        val visibleHits = if (isVaultOnlyMode) hits else hits.take(4)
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
