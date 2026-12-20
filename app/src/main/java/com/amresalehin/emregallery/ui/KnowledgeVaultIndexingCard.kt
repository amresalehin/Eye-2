package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.Folder
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.TagSpacesSidecarCodec
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import com.amresalehin.emregallery.semantic.MediaKnowledgeStore
import com.amresalehin.emregallery.semantic.SemanticIndexingSettings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.text.NumberFormat

private data class VaultIndexingSnapshot(
    val totalFiles: Int = 0,
    val indexedDocs: Int = 0,
    val vaultPathDisplay: String = "EmreVault",
    val vaultFullPath: String = "",
    val extraFolders: List<File> = emptyList()
)

@Composable
fun KnowledgeVaultIndexingCard(
    cardBackground: Color,
    cardBorder: BorderStroke,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var expanded by rememberSaveable { mutableStateOf(false) }
    var refreshTick by remember { mutableIntStateOf(0) }
    var isIndexing by remember { mutableStateOf(false) }
    var isCleaning by remember { mutableStateOf(false) }
    var showActionMenu by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var showAddFolderDialog by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(VaultIndexingSnapshot()) }

    LaunchedEffect(Unit) {
        KnowledgeLinkEvents.version.collect { refreshTick++ }
    }

    LaunchedEffect(refreshTick) {
        snapshot = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
                val extras = KnowledgeVaultManager.getIndexedFolders(appCtx)
                    .filter { it.absolutePath != root.absolutePath }
                val totalFiles = UnifiedKnowledgeIndexer.countAllKnowledgeFiles(appCtx)
                val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val indexedKeys = MediaKnowledgeStore.getInstance(appCtx)
                    .getIndexedHashes(profile.knowledgeModelId)
                    .keys
                val indexedVault = indexedKeys.count {
                    it.startsWith("note://", ignoreCase = true) ||
                        it.startsWith("file://", ignoreCase = true)
                }
                VaultIndexingSnapshot(
                    totalFiles = totalFiles,
                    indexedDocs = indexedVault,
                    vaultPathDisplay = root.name.ifBlank { "EmreVault" },
                    vaultFullPath = root.absolutePath,
                    extraFolders = extras
                )
            }.getOrDefault(VaultIndexingSnapshot())
        }
    }

    val rawProgress = if (snapshot.totalFiles > 0) {
        (snapshot.indexedDocs.toFloat() / snapshot.totalFiles.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }
    val indexPercent = when {
        snapshot.totalFiles <= 0 -> 0
        snapshot.indexedDocs >= snapshot.totalFiles -> 100
        else -> (rawProgress * 100f).toInt().coerceIn(0, 99)
    }
    val animatedProgress by animateFloatAsState(targetValue = rawProgress, label = "knowledge_index_progress")
    val isCompleted = !isIndexing && snapshot.totalFiles > 0 && snapshot.indexedDocs >= snapshot.totalFiles
    val totalFolderCount = 1 + snapshot.extraFolders.size

    fun triggerIndexing() {
        if (isIndexing) return
        isIndexing = true
        scope.launch {
            val newlyIndexed = withContext(Dispatchers.IO) {
                runCatching {
                    UnifiedKnowledgeIndexer.indexAllKnowledgeRoots(context.applicationContext)
                }.getOrDefault(0)
            }
            isIndexing = false
            refreshTick++
            Toast.makeText(
                context,
                if (newlyIndexed > 0) "Indexed $newlyIndexed knowledge items" else "Knowledge index is up to date",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    fun triggerCleanSidecars() {
        if (isCleaning) return
        isCleaning = true
        scope.launch {
            val removed = withContext(Dispatchers.IO) {
                runCatching {
                    KnowledgeVaultManager.getAllKnowledgeRoots(context.applicationContext)
                        .sumOf { (root, _) ->
                            TagSpacesSidecarCodec.cleanOrphanSidecars(root, dryRun = false)
                        }
                }.getOrDefault(0)
            }
            isCleaning = false
            Toast.makeText(
                context,
                if (removed > 0) "Cleaned $removed orphan sidecars" else "No orphan sidecars found",
                Toast.LENGTH_SHORT
            ).show()
        }
    }

    Card(
        shape = RoundedCornerShape(26.dp),
        colors = CardDefaults.cardColors(containerColor = cardBackground),
        border = cardBorder,
        modifier = modifier
            .fillMaxWidth()
            .testTag("knowledge_vault_card")
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            // Header Row: pixel-identical to OcrIndexingCard, SemanticIndexingCard & FaceRecognitionCard
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { expanded = !expanded }
                    .padding(start = 18.dp, end = 10.dp, top = 18.dp, bottom = 18.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Surface(
                    shape = CircleShape,
                    color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.7f),
                    modifier = Modifier.size(46.dp)
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Icon(
                            imageVector = Icons.Outlined.FolderCopy,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(22.dp)
                        )
                    }
                }

                Spacer(Modifier.width(16.dp))

                Text(
                    text = "Knowledge",
                    style = MaterialTheme.typography.titleMedium.copy(
                        fontSize = 17.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurface
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f)
                )

                // Dynamic Corner Box matching sibling cards
                Surface(
                    onClick = { triggerIndexing() },
                    enabled = !isIndexing,
                    shape = RoundedCornerShape(14.dp),
                    color = if (isIndexing) {
                        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.7f)
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    border = BorderStroke(
                        1.dp,
                        if (isIndexing) {
                            MaterialTheme.colorScheme.primary.copy(alpha = 0.5f)
                        } else {
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
                        }
                    ),
                    modifier = Modifier
                        .height(40.dp)
                        .defaultMinSize(minWidth = 92.dp)
                        .testTag("knowledge_corner_box_action")
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center
                    ) {
                        when {
                            isIndexing -> {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(13.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary
                                )
                                Spacer(Modifier.width(6.dp))
                                Text(
                                    text = "Indexing",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.primary
                                    )
                                )
                            }
                            isCompleted -> {
                                Icon(
                                    imageVector = Icons.Default.Refresh,
                                    contentDescription = "Rerun",
                                    tint = MaterialTheme.colorScheme.primary,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = "Rerun",
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                            else -> {
                                Icon(
                                    imageVector = Icons.Default.PlayArrow,
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.size(15.dp)
                                )
                                Spacer(Modifier.width(5.dp))
                                Text(
                                    text = if (snapshot.indexedDocs > 0 && snapshot.totalFiles > 0) {
                                        "Start ($indexPercent%)"
                                    } else {
                                        "Start"
                                    },
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface
                                    )
                                )
                            }
                        }
                    }
                }

                Spacer(Modifier.width(4.dp))

                // 3-dot overflow menu matching sibling cards
                Box {
                    IconButton(
                        onClick = { showActionMenu = true },
                        modifier = Modifier
                            .size(34.dp)
                            .testTag("knowledge_more_actions_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "More Knowledge options",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(20.dp)
                        )
                    }

                    DropdownMenu(
                        expanded = showActionMenu,
                        onDismissRequest = { showActionMenu = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("Change Vault folder") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Edit, contentDescription = null)
                            },
                            onClick = {
                                showActionMenu = false
                                showFolderPicker = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Add local folder") },
                            leadingIcon = {
                                Icon(Icons.Outlined.Add, contentDescription = null)
                            },
                            onClick = {
                                showActionMenu = false
                                showAddFolderDialog = true
                            }
                        )
                        DropdownMenuItem(
                            text = { Text("Clean orphan sidecars") },
                            leadingIcon = {
                                Icon(Icons.Outlined.DeleteOutline, contentDescription = null)
                            },
                            enabled = !isCleaning,
                            onClick = {
                                showActionMenu = false
                                triggerCleanSidecars()
                            }
                        )
                    }
                }

                IconButton(
                    onClick = { expanded = !expanded },
                    modifier = Modifier.size(34.dp)
                ) {
                    Icon(
                        imageVector = if (expanded) Icons.Default.KeyboardArrowUp else Icons.Default.KeyboardArrowDown,
                        contentDescription = if (expanded) "Collapse" else "Expand",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
            }

            // Minimalist Divider with integrated 2dp Progress Indicator matching sibling cards
            if (expanded || rawProgress > 0f || isIndexing) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 18.dp)
                ) {
                    if (expanded) {
                        HorizontalDivider(
                            color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.25f),
                            thickness = 1.dp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    if (isIndexing) {
                        LinearProgressIndicator(
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    } else if (rawProgress > 0f) {
                        LinearProgressIndicator(
                            progress = { animatedProgress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(2.dp),
                            color = MaterialTheme.colorScheme.primary,
                            trackColor = Color.Transparent
                        )
                    }
                }
            }

            // Expandable Body
            AnimatedVisibility(visible = expanded) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(start = 18.dp, end = 18.dp, top = 14.dp, bottom = 18.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp)
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "${numberFormat.format(snapshot.indexedDocs)} / ${numberFormat.format(snapshot.totalFiles)} files indexed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "$totalFolderCount ${if (totalFolderCount == 1) "folder" else "folders"}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }

                    // Primary Vault Root row
                    Surface(
                        shape = RoundedCornerShape(14.dp),
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        border = BorderStroke(
                            1.dp,
                            MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { showFolderPicker = true }
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Outlined.FolderCopy,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.size(18.dp)
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Vault · ${snapshot.vaultPathDisplay}",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = snapshot.vaultFullPath.ifBlank { "Default storage" },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                            Icon(
                                imageVector = Icons.Outlined.Edit,
                                contentDescription = "Change Vault folder",
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(16.dp)
                            )
                        }
                    }

                    // Additional Watched Local Folders
                    if (snapshot.extraFolders.isNotEmpty()) {
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = "Local Folders",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                            snapshot.extraFolders.forEach { folder ->
                                Surface(
                                    shape = RoundedCornerShape(14.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    border = BorderStroke(
                                        1.dp,
                                        MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.35f)
                                    ),
                                    modifier = Modifier.fillMaxWidth()
                                ) {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Outlined.Folder,
                                            contentDescription = null,
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(18.dp)
                                        )
                                        Column(modifier = Modifier.weight(1f)) {
                                            Text(
                                                text = folder.name.ifBlank { folder.absolutePath },
                                                style = MaterialTheme.typography.bodyMedium,
                                                fontWeight = FontWeight.Medium,
                                                color = MaterialTheme.colorScheme.onSurface,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                            Text(
                                                text = folder.absolutePath,
                                                style = MaterialTheme.typography.bodySmall,
                                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis
                                            )
                                        }
                                        IconButton(
                                            onClick = {
                                                scope.launch {
                                                    withContext(Dispatchers.IO) {
                                                        KnowledgeVaultManager.removeIndexedFolder(
                                                            context.applicationContext,
                                                            folder.absolutePath
                                                        )
                                                    }
                                                    refreshTick++
                                                }
                                            },
                                            modifier = Modifier.size(32.dp)
                                        ) {
                                            Icon(
                                                imageVector = Icons.Outlined.Close,
                                                contentDescription = "Remove folder",
                                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                modifier = Modifier.size(16.dp)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }

                    Button(
                        onClick = { showAddFolderDialog = true },
                        shape = CircleShape,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.inverseSurface,
                            contentColor = MaterialTheme.colorScheme.inverseOnSurface
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Add,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp)
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("Add Folder")
                    }
                }
            }
        }
    }

    if (showFolderPicker) {
        VaultFolderPickerDialog(
            currentPath = snapshot.vaultFullPath,
            onDismiss = { showFolderPicker = false },
            onUpdated = {
                showFolderPicker = false
                refreshTick++
            }
        )
    }

    if (showAddFolderDialog) {
        AddIndexedFolderDialog(
            onDismiss = { showAddFolderDialog = false },
            onAdded = {
                showAddFolderDialog = false
                refreshTick++
            }
        )
    }
}
