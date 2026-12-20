package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Edit
import androidx.compose.material.icons.outlined.FolderCopy
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    val totalVaultFiles: Int = 0,
    val indexedVaultDocs: Int = 0,
    val vaultPathDisplay: String = "EmreVault",
    val vaultFullPath: String = ""
)

@Composable
fun KnowledgeVaultIndexingCard(
    cardBackground: Color,
    cardBorder: Color,
    numberFormat: NumberFormat,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var refreshTick by remember { mutableIntStateOf(0) }
    var isIndexing by remember { mutableStateOf(false) }
    var isCleaning by remember { mutableStateOf(false) }
    var showFolderPicker by remember { mutableStateOf(false) }
    var snapshot by remember { mutableStateOf(VaultIndexingSnapshot()) }

    LaunchedEffect(Unit) {
        KnowledgeLinkEvents.version.collect { refreshTick++ }
    }

    LaunchedEffect(refreshTick) {
        snapshot = withContext(Dispatchers.IO) {
            runCatching {
                val appCtx = context.applicationContext
                val root = KnowledgeVaultManager.resolveVaultRoot(appCtx)
                val totalFiles = countVaultFiles(root)
                val profile = SemanticIndexingSettings.getSelectedProfile(appCtx)
                val indexedKeys = MediaKnowledgeStore.getInstance(appCtx)
                    .getIndexedHashes(profile.knowledgeModelId)
                    .keys
                val indexedVault = indexedKeys.count {
                    it.startsWith("note://", ignoreCase = true) ||
                        it.startsWith("file://", ignoreCase = true)
                }
                VaultIndexingSnapshot(
                    totalVaultFiles = totalFiles,
                    indexedVaultDocs = indexedVault,
                    vaultPathDisplay = root.name.ifBlank { "EmreVault" },
                    vaultFullPath = root.absolutePath
                )
            }.getOrDefault(VaultIndexingSnapshot())
        }
    }

    val progress = if (snapshot.totalVaultFiles > 0) {
        (snapshot.indexedVaultDocs.toFloat() / snapshot.totalVaultFiles.toFloat()).coerceIn(0f, 1f)
    } else {
        0f
    }

    Surface(
        shape = RoundedCornerShape(24.dp),
        color = cardBackground,
        border = BorderStroke(1.dp, cardBorder),
        modifier = modifier.fillMaxWidth()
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
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    modifier = Modifier
                        .weight(1f)
                        .clip(RoundedCornerShape(12.dp))
                        .clickable { showFolderPicker = true }
                ) {
                    Icon(
                        imageVector = Icons.Outlined.FolderCopy,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(22.dp)
                    )
                    Column {
                        Text(
                            text = "Knowledge Vault",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Text(
                            text = "${snapshot.vaultPathDisplay} · ${numberFormat.format(snapshot.indexedVaultDocs)} / ${numberFormat.format(snapshot.totalVaultFiles)} indexed",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
                IconButton(
                    onClick = { showFolderPicker = true },
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Edit,
                        contentDescription = "Change Vault folder",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            LinearProgressIndicator(
                progress = { if (isIndexing) 0.5f else progress },
                modifier = Modifier
                    .fillMaxWidth()
                    .height(6.dp)
                    .clip(CircleShape),
                color = MaterialTheme.colorScheme.onSurface,
                trackColor = MaterialTheme.colorScheme.surfaceContainerHigh
            )

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Button(
                    onClick = {
                        if (isIndexing) return@Button
                        isIndexing = true
                        scope.launch {
                            val newlyIndexed = withContext(Dispatchers.IO) {
                                runCatching {
                                    val root = KnowledgeVaultManager.resolveVaultRoot(context.applicationContext)
                                    UnifiedKnowledgeIndexer.indexDirectoryIntoKnowledgeStore(
                                        context = context.applicationContext,
                                        rootDir = root,
                                        isVaultRoot = true
                                    )
                                }.getOrDefault(0)
                            }
                            isIndexing = false
                            refreshTick++
                            Toast.makeText(
                                context,
                                if (newlyIndexed > 0) "Indexed $newlyIndexed vault items" else "Vault is up to date",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = !isIndexing,
                    shape = CircleShape,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.inverseSurface,
                        contentColor = MaterialTheme.colorScheme.inverseOnSurface
                    ),
                    modifier = Modifier.weight(1f)
                ) {
                    if (isIndexing) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.inverseOnSurface
                        )
                        Spacer(Modifier.width(8.dp))
                        Text("Indexing…")
                    } else {
                        Text("Index Vault")
                    }
                }

                OutlinedButton(
                    onClick = {
                        if (isCleaning) return@OutlinedButton
                        isCleaning = true
                        scope.launch {
                            val removed = withContext(Dispatchers.IO) {
                                runCatching {
                                    val root = KnowledgeVaultManager.resolveVaultRoot(context.applicationContext)
                                    TagSpacesSidecarCodec.cleanOrphanSidecars(root, dryRun = false)
                                }.getOrDefault(0)
                            }
                            isCleaning = false
                            Toast.makeText(
                                context,
                                if (removed > 0) "Cleaned $removed orphan sidecars" else "No orphan sidecars found",
                                Toast.LENGTH_SHORT
                            ).show()
                        }
                    },
                    enabled = !isCleaning,
                    shape = CircleShape,
                    border = BorderStroke(1.dp, cardBorder)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.DeleteOutline,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "Clean Sidecars",
                        color = MaterialTheme.colorScheme.onSurface
                    )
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
}

private fun countVaultFiles(root: File): Int {
    if (!root.exists() || !root.isDirectory) return 0
    var count = 0
    val stack = ArrayDeque<File>()
    stack.add(root)
    while (stack.isNotEmpty()) {
        val dir = stack.removeFirst()
        val children = dir.listFiles() ?: continue
        for (child in children) {
            if (child.isDirectory) {
                if (!UnifiedKnowledgeIndexer.isIgnoredDirectoryName(child.name)) {
                    stack.add(child)
                }
            } else {
                val ext = TagSpacesSidecarCodec.extractFileExtension(child.name)
                if (ext in UnifiedKnowledgeIndexer.INDEXABLE_EXTENSIONS) {
                    count++
                }
            }
        }
    }
    return count
}
