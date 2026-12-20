# Emre Gallery — Unified PKM Engine Changelog

## New Core Package: `com.amresalehin.emregallery.pkm`
1. **`KnowledgeUri.kt`** — Canonical typed-URI bridge (`media://`, `file://`, `note://`, `web://`) while keeping raw `content://` MediaStore URIs 100% backwards compatible.
2. **`TagSpacesSidecarCodec.kt`** — TagSpaces-compatible `.ts/` sidecar metadata & filename-bracket tag engine:
   - Per-file `.ts/{filename}.ext.json` (`id`, `tags`, `description`, `lat`, `lng`, `lastUpdated`, `appName = "Emre"`) and per-folder `.ts/tsm.json`.
   - Automatic 0-byte `.ts/.nomedia` marker creation so Android MediaScanner never pollutes the gallery with sidecar thumbnails.
   - Filename-bracket tag parser & generator (`name[tag1 tag2].ext`) with compound-extension safety (`.tar.gz`, etc.), dot-in-tag safety (`[20261220 89.4kg]`), and final-bracket parsing for multi-bracket filenames.
   - Atomic sidecar sync hooks (`syncSidecarOnRename`, `syncSidecarOnMove`, `deleteSidecarForFile`, `cleanOrphanSidecars`).
3. **`KnowledgeLinkStore.kt`** — SQLite WAL bidirectional link & backlink store (`emre_knowledge_links.db`) + `WikilinkParser` extracting `[[wikilinks]]` (with aliases and heading anchors), `media://`, `file://`, `web://`, and inline `#tags`.
4. **`KnowledgeVaultManager.kt`** — Plain-Markdown local-first vault (`EmreVault/{notes,daily,clips}/`) with LF/CRLF-tolerant YAML frontmatter, one-tap `promoteMediaToNote()`, `YYYY-MM-DD.md` daily capture stream (`appendToDailyNote()`), and zero-dependency HTML-to-readable-text web clipping (`clipWebContentToVault()`).
5. **`UnifiedKnowledgeIndexer.kt`** — File Brain-inspired incremental filesystem crawler & hybrid search fusion engine:
   - Fast-path `mtime + size` short-circuit before hashing/re-embedding.
   - Default noisy-directory exclusions (`.git`, `.ts`, `node_modules`, `build`, `cache`, `app_webview`, etc.) and strict path-boundary checks.
   - Per-file caps (`MAX_FILE_SIZE_BYTES = 15 MB`, `MAX_CHUNKS_PER_FILE = 32`) protecting Int8 vector storage and mobile workers.
   - Reciprocal Rank Fusion (`fuseLexicalAndSemantic()`, `k = 60`) merging lexical FTS and semantic Int8 vector hits.
6. **`ContextCompactor.kt`** — AnythingLLM Mobile-inspired RAM-scaled context window budgeting (`<4 GB -> 512`, `<6 GB -> 1024`, `>=6 GB -> 2048`), 35% RAG chunk cap, `truncateMiddle()`, and `[CONTEXT_START] ... [CONTEXT_END]` prompt formatting for on-device GGUF Q&A.

## Integrations into Existing Modules
- **`MediaKnowledgeDocumentBuilder.kt` & `IndexingForegroundService.kt`**: Wired `MediaNoteStore` user notes into synthesized semantic documents (`v4|` hash when note present; `v3|` preserved when absent) and added `buildForFile()` for local documents/notes.
- **`MediaNoteStore.kt`**: Automatically syncs `[[wikilinks]]`, typed URIs, and `#tags` into `KnowledgeLinkStore` on every `saveNote()`.
- **`FileExplorerEngine.kt`**: Automatically syncs `.ts/` sidecars on `rename()`, `moveRecursivelySafeSuspend()`, and `deletePathsSuspend()`.
- **`ConnectedKnowledgeSection.kt`**: Displays **Linked Knowledge** (backlinks & outgoing links from `KnowledgeLinkStore`) above the existing **Similar** visual strip in `ViewerDetailsDrawer`.
- **`ViewerEnhancementCards.kt`**: Added one-tap **Promote to Markdown Note** action in `ViewerNoteCard` (combines media reference, user note, and cached OCR text into `EmreVault/notes/`).
- **`ShareReceiverActivity.kt`**: Added plain-text quick-note capture (no URL required) and a one-tap **Clip to Vault** button in the translucent share sheet alongside the media downloader.

## Unit Tests Added (`app/src/test/java/com/amresalehin/emregallery/pkm/`)
- `TagSpacesSidecarCodecTest.kt`
- `KnowledgeLinkAndVaultTest.kt`
- `UnifiedKnowledgeAndCompactorTest.kt`

Run locally with:
```bash
./gradlew testDebugUnitTest -PbuildLlamaNative=false --tests "com.amresalehin.emregallery.pkm.*"
```
## Final UI & PKM Polish (6 Remaining Gaps Closed)
- **Custom Vault Folder Picker** (`KnowledgeVaultIndexingCard.kt`, `VaultUiComponents.kt`): Added an edit button and tap-to-change Vault path header opening `VaultFolderPickerDialog` with one-tap `Documents` and `App Default` presets plus custom path input via `KnowledgeVaultManager.setCustomVaultRoot()`.
- **File Sidecar Tag & Note Editor** (`FilesScreen.kt`, `VaultUiComponents.kt`): Added **Tags & Note** to the file item 3-dot menu (`SingleFileAction.TAGS_AND_NOTE`) opening `FileSidecarEditorDialog`, which reads/writes `.ts/{filename}.json` sidecars and syncs `[[wikilinks]]`/`#tags` to `KnowledgeLinkStore`.
- **In-App Markdown Viewer & Editor** (`VaultUiComponents.kt`, `ConnectedKnowledgeSection.kt`, `FilesScreen.kt`): Added `InAppMarkdownNoteDialog` (monochrome Preview/Edit modal with YAML frontmatter parsing, tag chips, Markdown headings/bullets, and live save + link re-sync) wired into Search Vault hits, Media Viewer Linked Knowledge pills, and `.md` files in `FilesScreen`.
- **Grounded Vault Q&A** (`pkm/VaultGroundedQaEngine.kt`, `VaultUiComponents.kt`, `SearchScreen.kt`): Added a monochrome **Ask Vault** pill in `VaultSearchHitsSection` powered by `ContextCompactor.buildGroundedPrompt()` + on-device `LlamaCppBridge.generateText()` (with cited `[1]`, `[2]` extractive fallback when no local GGUF model is installed) and clickable source chips opening cited notes in-app.
- **Knowledge Link Graph Backup Parity** (`IntelligenceBackupModels.kt`, `BackupDatabaseRewriter.kt`, `IntelligenceBackupManager.kt`): Added `emre_knowledge_links.db` to `BackupCategory.SEMANTIC`, registered `knowledge_links(source_uri, target_uri)` for cross-device MediaStore URI remapping, and added `KnowledgeLinkStore.resetInstanceForRestore()` to `resetAllStoreSingletons()`.
- **Quick "New Vault Note" Creation** (`FilesScreen.kt`, `VaultUiComponents.kt`): Added **New Vault Note** to the `+` FAB menu in `FilesScreen` opening `NewVaultNoteDialog` (auto-targeting the current folder when browsing inside `EmreVault`, otherwise `EmreVault/notes`) and immediately opening the created note in-app.
