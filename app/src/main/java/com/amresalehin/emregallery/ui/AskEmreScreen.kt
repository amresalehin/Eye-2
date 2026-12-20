package com.amresalehin.emregallery.ui

import android.widget.Toast
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Menu
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.amresalehin.emregallery.data.MediaItem
import com.amresalehin.emregallery.pkm.KnowledgeLinkEvents
import com.amresalehin.emregallery.pkm.KnowledgeVaultManager
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeHit
import com.amresalehin.emregallery.pkm.UnifiedKnowledgeIndexer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

private enum class AskEmreSourceFilter(val label: String) {
    ALL("All"),
    VAULT("Documents"),
    PHOTOS("Photos")
}

/**
 * Dedicated unified PKM search & AI workspace screen ("Ask Emre"),
 * hosted as a top-level destination in the bottom navigation bar.
 *
 * Searches across Knowledge Vault notes, indexed local documents, and gallery media,
 * while surfacing named AI Workspaces, saved chat threads, passage-level RAG citations,
 * and one-tap PKM assistant actions.
 */
@Composable
fun AskEmreScreen(
    media: List<MediaItem>,
    bottomContentPadding: Dp,
    onOpenMenu: () -> Unit,
    onOpenMedia: (MediaItem, List<MediaItem>) -> Unit
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val scope = rememberCoroutineScope()

    var query by rememberSaveable { mutableStateOf("") }
    var sourceFilter by rememberSaveable { mutableStateOf(AskEmreSourceFilter.ALL) }
    var vaultHits by remember { mutableStateOf<List<UnifiedKnowledgeHit>>(emptyList()) }
    var isSearching by remember { mutableStateOf(false) }
    var totalIndexedFiles by remember { mutableStateOf(0) }
    var activeNewNoteFile by remember { mutableStateOf<File?>(null) }

    val knowledgeVersion by KnowledgeLinkEvents.version.collectAsState()

    LaunchedEffect(knowledgeVersion) {
        totalIndexedFiles = withContext(Dispatchers.IO) {
            UnifiedKnowledgeIndexer.countAllKnowledgeFiles(context.applicationContext)
        }
    }

    LaunchedEffect(query, knowledgeVersion) {
        if (query.isNotBlank()) {
            delay(180L)
        }
        isSearching = true
        vaultHits = withContext(Dispatchers.IO) {
            UnifiedKnowledgeIndexer.searchVaultAndIndexedDocs(
                context = context.applicationContext,
                query = query,
                limit = 50
            )
        }
        isSearching = false
    }

    val matchingPhotos = remember(query, media, sourceFilter) {
        val clean = query.trim().lowercase()
        if (clean.isEmpty() || sourceFilter == AskEmreSourceFilter.VAULT) {
            emptyList()
        } else {
            val tokens = clean.split(Regex("\\s+")).filter { it.isNotBlank() }
            media.asSequence()
                .filter { item ->
                    val haystack = "${item.name} ${item.relativePath}".lowercase()
                    tokens.all { token -> haystack.contains(token) }
                }
                .take(24)
                .toList()
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .statusBarsPadding()
    ) {
        // Header row
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp)
            ) {
                IconButton(onClick = onOpenMenu) {
                    Icon(
                        imageVector = Icons.Outlined.Menu,
                        contentDescription = "Open navigation drawer",
                        tint = MaterialTheme.colorScheme.onSurface
                    )
                }
                Column {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.AutoAwesome,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.size(18.dp)
                        )
                        Text(
                            text = "Ask Emre",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                    }
                    Text(
                        text = if (totalIndexedFiles > 0) {
                            "$totalIndexedFiles documents across storage · Unified search"
                        } else {
                            "Unified search & AI workspaces"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.inverseSurface,
                modifier = Modifier
                    .clip(CircleShape)
                    .clickable {
                        scope.launch {
                            val created = withContext(Dispatchers.IO) {
                                runCatching {
                                    KnowledgeVaultManager.saveMarkdownNote(
                                        context = context.applicationContext,
                                        title = query.trim().take(48).ifBlank { "Quick Note" },
                                        body = ""
                                    )
                                }.getOrNull()
                            }
                            if (created != null) {
                                activeNewNoteFile = created
                            } else {
                                Toast.makeText(context, "Could not create note", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                ) {
                    Icon(
                        imageVector = Icons.Outlined.Add,
                        contentDescription = "New Vault note",
                        tint = MaterialTheme.colorScheme.inverseOnSurface,
                        modifier = Modifier.size(15.dp)
                    )
                    Text(
                        text = "Note",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.inverseOnSurface
                    )
                }
            }
        }

        // Unified search bar
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
            border = BorderStroke(
                1.dp,
                MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f)
            ),
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (isSearching) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                } else {
                    Icon(
                        imageVector = Icons.Outlined.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.size(20.dp)
                    )
                }
                Box(modifier = Modifier.weight(1f)) {
                    if (query.isEmpty()) {
                        Text(
                            text = "Ask Emre or search notes, files, photos…",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                    BasicTextField(
                        value = query,
                        onValueChange = { query = it },
                        singleLine = true,
                        textStyle = MaterialTheme.typography.bodyMedium.copy(
                            color = MaterialTheme.colorScheme.onSurface
                        ),
                        cursorBrush = SolidColor(MaterialTheme.colorScheme.onSurface),
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                        keyboardActions = KeyboardActions(
                            onSearch = { focusManager.clearFocus() }
                        ),
                        modifier = Modifier.fillMaxWidth()
                    )
                }
                if (query.isNotEmpty()) {
                    IconButton(
                        onClick = { query = "" },
                        modifier = Modifier.size(24.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Close,
                            contentDescription = "Clear query",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.size(16.dp)
                        )
                    }
                }
            }
        }

        // Source filter pills
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 8.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            AskEmreSourceFilter.entries.forEach { filter ->
                val selected = sourceFilter == filter
                Surface(
                    shape = CircleShape,
                    color = if (selected) {
                        MaterialTheme.colorScheme.inverseSurface
                    } else {
                        MaterialTheme.colorScheme.surfaceContainerHigh
                    },
                    modifier = Modifier
                        .clip(CircleShape)
                        .clickable { sourceFilter = filter }
                ) {
                    Text(
                        text = filter.label,
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        color = if (selected) {
                            MaterialTheme.colorScheme.inverseOnSurface
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp)
                    )
                }
            }
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .weight(1f),
            contentPadding = PaddingValues(bottom = bottomContentPadding + 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            if (sourceFilter != AskEmreSourceFilter.VAULT && matchingPhotos.isNotEmpty()) {
                item(key = "ask_emre_photos") {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 16.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text(
                                text = "Photos",
                                style = MaterialTheme.typography.titleSmall,
                                fontWeight = FontWeight.Bold,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "${matchingPhotos.size}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            items(matchingPhotos, key = { it.uri }) { item ->
                                Surface(
                                    shape = RoundedCornerShape(12.dp),
                                    color = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    modifier = Modifier
                                        .size(84.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .clickable { onOpenMedia(item, matchingPhotos) }
                                ) {
                                    AsyncImage(
                                        model = item.uri,
                                        contentDescription = item.name,
                                        contentScale = ContentScale.Crop,
                                        modifier = Modifier.fillMaxSize()
                                    )
                                }
                            }
                        }
                    }
                }
            }

            if (sourceFilter != AskEmreSourceFilter.PHOTOS) {
                item(key = "ask_emre_vault") {
                    VaultSearchHitsSection(
                        hits = vaultHits,
                        isVaultOnlyMode = true,
                        query = query
                    )
                }
            }

            if (sourceFilter == AskEmreSourceFilter.PHOTOS && matchingPhotos.isEmpty()) {
                item(key = "ask_emre_photos_empty") {
                    Text(
                        text = if (query.isBlank()) {
                            "Type a query above to search matching photos alongside your Vault."
                        } else {
                            "No matching photos for \"$query\"."
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp)
                    )
                }
            }
        }
    }

    activeNewNoteFile?.let { file ->
        InAppMarkdownNoteDialog(
            file = file,
            onDismiss = { activeNewNoteFile = null },
            onSaved = {
                KnowledgeLinkEvents.notifyChanged()
            }
        )
    }
}
