package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.BookmarkAdded
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Lock
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.RemoveCircleOutline
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.DocumentCategory
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.NotebookSource
import com.example.data.repository.PlantRepository
import com.example.domain.DocumentIngestionEngine
import com.example.ui.theme.GreenAiColors
import com.example.ui.theme.GreenAiTheme
import com.example.ui.theme.PrimaryDeepTeal
import com.example.ui.theme.PureWhite
import com.example.ui.viewmodel.DocumentIngestionUiState

@Composable
fun NotebookSourcesDialog(
    notebookDocuments: List<NotebookSource>,
    personalCuratedSources: List<NotebookSource>,
    activeSourceIds: Set<String>,
    inFlightIds: Set<String>,
    ingestionState: DocumentIngestionUiState = DocumentIngestionUiState.Idle,
    actionMessage: String? = null,
    onDismissActionMessage: () -> Unit = {},
    onToggleSource: (String) -> Unit,
    onTogglePersonalCuratedActive: (String, Boolean) -> Unit,
    onSetAllActive: (Boolean) -> Unit,
    onOpenFilePicker: () -> Unit,
    onCancelIngestion: () -> Unit = {},
    onDismissIngestionState: () -> Unit = {},
    onSavePastedNote: (title: String, content: String, author: String) -> Unit,
    onViewDetails: (NotebookSource) -> Unit,
    onRequestPromote: (NotebookSource) -> Unit,
    onRemoveFromNotebook: (String) -> Unit,
    onRemoveFromPersonalCurated: (String) -> Unit,
    onRequestPermanentDelete: (NotebookSource) -> Unit,
    onRetryIndexing: (NotebookSource) -> Unit,
    onDismiss: () -> Unit,
    colors: GreenAiColors
) {
    var showPasteForm by remember { mutableStateOf(false) }
    var pasteTitle by remember { mutableStateOf("") }
    var pasteAuthor by remember { mutableStateOf("") }
    var pasteContent by remember { mutableStateOf("") }

    val isCuratedCorpusActive = activeSourceIds.contains(PlantRepository.CORE_CORPUS_ID)
    val isUploading = ingestionState is DocumentIngestionUiState.InProgress

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            shape = RoundedCornerShape(16.dp),
            color = colors.surfaceCard,
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .widthIn(max = 620.dp)
                .fillMaxHeight(0.88f)
                .border(1.dp, colors.borderSubtle, RoundedCornerShape(16.dp))
                .testTag("notebook_sources_dialog")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 16.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "Research Document Library",
                            fontWeight = FontWeight.Bold,
                            fontSize = 18.sp,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(2.dp))
                        Text(
                            text = "Core Sources, Notebook Documents & Personal Curated Library",
                            fontSize = 12.sp,
                            color = colors.textSecondary
                        )
                    }
                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close document library",
                            tint = colors.textSecondary
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    Button(
                        onClick = onOpenFilePicker,
                        enabled = !isUploading,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                        ),
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("upload_document_button")
                    ) {
                        Icon(Icons.Default.UploadFile, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Upload File", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }

                    OutlinedButton(
                        onClick = { showPasteForm = !showPasteForm },
                        shape = RoundedCornerShape(10.dp),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 12.dp),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("toggle_paste_note_button")
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.NoteAdd,
                            contentDescription = null,
                            tint = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (showPasteForm) "Hide Note" else "Paste Note",
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                        )
                    }
                }

                IngestionFeedbackBanner(
                    ingestionState = ingestionState,
                    actionMessage = actionMessage,
                    onCancelIngestion = onCancelIngestion,
                    onDismissIngestionState = onDismissIngestionState,
                    onDismissActionMessage = onDismissActionMessage,
                    colors = colors
                )

                AnimatedVisibility(visible = showPasteForm) {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceElevated),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 12.dp)
                            .border(0.7.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                    ) {
                        Column(
                            modifier = Modifier.padding(14.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Text("New Notebook Research Note", fontWeight = FontWeight.Bold, fontSize = 13.sp, color = colors.textPrimary)
                            OutlinedTextField(
                                value = pasteTitle,
                                onValueChange = { pasteTitle = it },
                                label = { Text("Title", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("paste_note_title_input")
                            )
                            OutlinedTextField(
                                value = pasteAuthor,
                                onValueChange = { pasteAuthor = it },
                                label = { Text("Author / Origin", fontSize = 12.sp) },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth().testTag("paste_note_author_input")
                            )
                            OutlinedTextField(
                                value = pasteContent,
                                onValueChange = { pasteContent = it },
                                label = { Text("Research excerpt or notes", fontSize = 12.sp) },
                                maxLines = 4,
                                modifier = Modifier.fillMaxWidth().testTag("paste_note_content_input")
                            )
                            Button(
                                onClick = {
                                    if (pasteContent.isNotBlank()) {
                                        onSavePastedNote(pasteTitle, pasteContent, pasteAuthor)
                                        pasteTitle = ""
                                        pasteAuthor = ""
                                        pasteContent = ""
                                        showPasteForm = false
                                    }
                                },
                                enabled = pasteContent.isNotBlank(),
                                shape = RoundedCornerShape(8.dp),
                                colors = ButtonDefaults.buttonColors(
                                    containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                    contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                                ),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).testTag("save_pasted_note_button")
                            ) {
                                Text("Index Note into Notebook", fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Active in Search (${activeSourceIds.size})",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = colors.textPrimary
                    )
                    Row {
                        TextButton(onClick = { onSetAllActive(true) }) {
                            Text("Select All", fontSize = 12.sp, color = if (colors.isDark) colors.brandAccent else colors.brandPrimary)
                        }
                        TextButton(onClick = { onSetAllActive(false) }) {
                            Text("Clear", fontSize = 12.sp, color = colors.textSecondary)
                        }
                    }
                }

                HorizontalDivider(color = colors.borderSubtle)

                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                    contentPadding = PaddingValues(vertical = 12.dp)
                ) {
                    // Section A: Green AI Core Sources (Protected)
                    item {
                        CategoryHeader(
                            title = DocumentCategory.CORE_SOURCE.label,
                            subtitle = "Application-managed & protected (read-only)",
                            colors = colors
                        )
                    }
                    item {
                        CoreCorpusSourceCard(
                            isActive = isCuratedCorpusActive,
                            onToggle = { onToggleSource(PlantRepository.CORE_CORPUS_ID) },
                            colors = colors
                        )
                    }

                    // Section B: Notebook Documents
                    item {
                        Spacer(modifier = Modifier.height(4.dp))
                        CategoryHeader(
                            title = "${DocumentCategory.NOTEBOOK_DOCUMENT.label} (${notebookDocuments.size})",
                            subtitle = "Uploaded files & notes; promote to keep in Personal Curated Sources",
                            colors = colors
                        )
                    }

                    if (notebookDocuments.isEmpty()) {
                        item {
                            EmptyCategoryHint(
                                text = "No documents in Notebook yet. Upload PDF, TXT, Markdown, CSV, or JSON files (up to 100 MB) or paste notes above.",
                                colors = colors
                            )
                        }
                    } else {
                        items(notebookDocuments, key = { "nb_${it.id}" }) { src ->
                            ManagedDocumentCard(
                                source = src,
                                collectionLabel = "NOTEBOOK",
                                isActive = activeSourceIds.contains(src.id),
                                isBusy = inFlightIds.contains(src.id) || src.isProcessing(),
                                isInNotebookView = true,
                                onToggleActive = { onToggleSource(src.id) },
                                onViewDetails = { onViewDetails(src) },
                                onPromote = { onRequestPromote(src) },
                                onRemoveFromCollection = { onRemoveFromNotebook(src.id) },
                                onPermanentDelete = { onRequestPermanentDelete(src) },
                                onRetry = { onRetryIndexing(src) },
                                colors = colors
                            )
                        }
                    }

                    // Section C: Personal Curated Sources
                    item {
                        Spacer(modifier = Modifier.height(4.dp))
                        CategoryHeader(
                            title = "${DocumentCategory.PERSONAL_CURATED.label} (${personalCuratedSources.size})",
                            subtitle = "Private personal research library retained across sessions",
                            colors = colors
                        )
                    }

                    if (personalCuratedSources.isEmpty()) {
                        item {
                            EmptyCategoryHint(
                                text = "No Personal Curated Sources yet. Use \"Add to Personal Curated Sources\" on an indexed Notebook document.",
                                colors = colors
                            )
                        }
                    } else {
                        items(personalCuratedSources, key = { "pc_${it.id}" }) { src ->
                            ManagedDocumentCard(
                                source = src,
                                collectionLabel = "PERSONAL CURATED",
                                isActive = src.isActiveInCurated,
                                isBusy = inFlightIds.contains(src.id) || src.isProcessing(),
                                isInNotebookView = false,
                                onToggleActive = { onTogglePersonalCuratedActive(src.id, !src.isActiveInCurated) },
                                onViewDetails = { onViewDetails(src) },
                                onPromote = {},
                                onRemoveFromCollection = { onRemoveFromPersonalCurated(src.id) },
                                onPermanentDelete = { onRequestPermanentDelete(src) },
                                onRetry = { onRetryIndexing(src) },
                                colors = colors
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(8.dp))

                Button(
                    onClick = onDismiss,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                    ),
                    shape = RoundedCornerShape(10.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("close_sources_dialog_button")
                ) {
                    Text("Done & Return to Research", fontWeight = FontWeight.Bold, fontSize = 14.sp)
                }
            }
        }
    }
}

@Composable
private fun CategoryHeader(title: String, subtitle: String, colors: GreenAiColors) {
    Column(modifier = Modifier.fillMaxWidth().padding(top = 4.dp, bottom = 2.dp)) {
        Text(text = title, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = colors.textPrimary)
        Text(text = subtitle, fontSize = 11.sp, color = colors.textSecondary)
    }
}

@Composable
private fun EmptyCategoryHint(text: String, colors: GreenAiColors) {
    Surface(
        color = colors.surfaceElevated,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(0.6.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
    ) {
        Row(
            modifier = Modifier.padding(14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(Icons.Default.Info, contentDescription = null, tint = colors.textSecondary, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(10.dp))
            Text(text = text, fontSize = 12.sp, lineHeight = 17.sp, color = colors.textSecondary)
        }
    }
}

@Composable
private fun CoreCorpusSourceCard(
    isActive: Boolean,
    onToggle: () -> Unit,
    colors: GreenAiColors
) {
    Surface(
        color = if (isActive) colors.surfaceElevated else colors.surfaceCard,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                0.8.dp,
                if (isActive) (if (colors.isDark) colors.brandAccent.copy(alpha = 0.55f) else colors.brandPrimary.copy(alpha = 0.45f)) else colors.borderSubtle,
                RoundedCornerShape(10.dp)
            )
            .clickable { onToggle() }
            .testTag("source_row_core_corpus")
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Checkbox(
                checked = isActive,
                onCheckedChange = { onToggle() },
                colors = CheckboxDefaults.colors(
                    checkedColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                    checkmarkColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                ),
                modifier = Modifier.size(48.dp)
            )
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Green AI Verified African Botanical Monographs",
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                    color = colors.textPrimary
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "POWO / WFO / WHO / Cochrane Peer-Reviewed Corpus",
                    fontSize = 11.sp,
                    color = colors.textSecondary
                )
                Spacer(modifier = Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(Icons.Default.Lock, contentDescription = null, tint = colors.textMuted, modifier = Modifier.size(12.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text(
                        text = "Core Source • Protected & Read-Only",
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        color = colors.textMuted
                    )
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ManagedDocumentCard(
    source: NotebookSource,
    collectionLabel: String,
    isActive: Boolean,
    isBusy: Boolean,
    isInNotebookView: Boolean,
    onToggleActive: () -> Unit,
    onViewDetails: () -> Unit,
    onPromote: () -> Unit,
    onRemoveFromCollection: () -> Unit,
    onPermanentDelete: () -> Unit,
    onRetry: () -> Unit,
    colors: GreenAiColors
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val status = source.statusEnum()
    val sizeText = if (source.fileSizeBytes > 0L) DocumentIngestionEngine.formatBytes(source.fileSizeBytes) else null
    val pageText = if (source.pageCount > 0) "${source.pageCount} pp." else null
    val metaLine = listOfNotNull(
        source.formatLabel.ifBlank { null },
        pageText,
        sizeText,
        "${source.chunkCount} chunks"
    ).joinToString(" • ")

    Surface(
        color = if (isActive) colors.surfaceElevated else colors.surfaceCard,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                0.8.dp,
                when {
                    status.isFailed -> Color(0xFFD32F2F).copy(alpha = 0.5f)
                    isActive -> (if (colors.isDark) colors.brandAccent.copy(alpha = 0.55f) else colors.brandPrimary.copy(alpha = 0.45f))
                    else -> colors.borderSubtle
                },
                RoundedCornerShape(10.dp)
            )
            .clickable { onToggleActive() }
            .testTag("source_row_${source.id}")
    ) {
        Column(modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp)) {
            Row(verticalAlignment = Alignment.Top) {
                Checkbox(
                    checked = isActive,
                    onCheckedChange = { onToggleActive() },
                    colors = CheckboxDefaults.colors(
                        checkedColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        checkmarkColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                    ),
                    modifier = Modifier.size(48.dp)
                )

                Column(modifier = Modifier.weight(1f).padding(top = 4.dp)) {
                    Text(
                        text = source.title,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        color = colors.textPrimary
                    )
                    Spacer(modifier = Modifier.height(3.dp))
                    Text(
                        text = buildString {
                            append(source.authorOrOrigin)
                            source.publicationYear?.let { append(" ($it)") }
                        },
                        fontSize = 11.sp,
                        color = colors.textSecondary
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = metaLine,
                        fontSize = 11.sp,
                        color = colors.textMuted
                    )

                    Spacer(modifier = Modifier.height(6.dp))
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp)
                    ) {
                        StatusChip(
                            label = collectionLabel,
                            bg = colors.brandPrimary.copy(alpha = 0.1f),
                            fg = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                        )
                        if (source.inPersonalCurated && isInNotebookView) {
                            StatusChip(
                                label = "Saved in Personal Curated",
                                bg = Color(0xFF00AA66).copy(alpha = 0.14f),
                                fg = Color(0xFF007A49)
                            )
                        }
                        if (status.isFailed) {
                            StatusChip(
                                label = status.label,
                                bg = Color(0xFFD32F2F).copy(alpha = 0.14f),
                                fg = Color(0xFFD32F2F)
                            )
                        } else if (status.isActive) {
                            StatusChip(
                                label = status.label,
                                bg = Color(0xFFE65100).copy(alpha = 0.14f),
                                fg = Color(0xFFE65100)
                            )
                        }
                    }

                    if (status.isFailed && !source.processingError.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = source.processingError,
                            fontSize = 11.sp,
                            lineHeight = 15.sp,
                            color = if (colors.isDark) Color(0xFFFFB4AB) else Color(0xFFB71C1C)
                        )
                    }
                }

                Box {
                    IconButton(
                        onClick = { menuExpanded = true },
                        modifier = Modifier.size(48.dp).testTag("doc_menu_${source.id}")
                    ) {
                        Icon(
                            imageVector = Icons.Default.MoreVert,
                            contentDescription = "Manage ${source.title}",
                            tint = colors.textSecondary
                        )
                    }

                    DropdownMenu(
                        expanded = menuExpanded,
                        onDismissRequest = { menuExpanded = false }
                    ) {
                        DropdownMenuItem(
                            text = { Text("View Document Details", fontSize = 13.sp) },
                            leadingIcon = { Icon(Icons.Default.Info, contentDescription = null) },
                            onClick = {
                                menuExpanded = false
                                onViewDetails()
                            }
                        )
                        if (isInNotebookView) {
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = if (source.inPersonalCurated) "Already in Personal Curated" else "Add to Personal Curated Sources",
                                        fontSize = 13.sp
                                    )
                                },
                                leadingIcon = {
                                    Icon(
                                        imageVector = if (source.inPersonalCurated) Icons.Default.BookmarkAdded else Icons.Default.BookmarkAdd,
                                        contentDescription = null
                                    )
                                },
                                enabled = !isBusy,
                                onClick = {
                                    menuExpanded = false
                                    onPromote()
                                }
                            )
                            DropdownMenuItem(
                                text = { Text("Remove from Notebook", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, contentDescription = null) },
                                enabled = !isBusy,
                                onClick = {
                                    menuExpanded = false
                                    onRemoveFromCollection()
                                }
                            )
                        } else {
                            DropdownMenuItem(
                                text = { Text("Remove from Personal Curated Sources", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Default.RemoveCircleOutline, contentDescription = null) },
                                enabled = !isBusy,
                                onClick = {
                                    menuExpanded = false
                                    onRemoveFromCollection()
                                }
                            )
                        }
                        if (status.isFailed && !source.localFilePath.isNullOrBlank()) {
                            DropdownMenuItem(
                                text = { Text("Retry Indexing", fontSize = 13.sp) },
                                leadingIcon = { Icon(Icons.Default.Refresh, contentDescription = null) },
                                enabled = !isBusy,
                                onClick = {
                                    menuExpanded = false
                                    onRetry()
                                }
                            )
                        }
                        HorizontalDivider()
                        DropdownMenuItem(
                            text = { Text("Delete Permanently", fontSize = 13.sp, color = Color(0xFFD32F2F)) },
                            leadingIcon = { Icon(Icons.Default.DeleteForever, contentDescription = null, tint = Color(0xFFD32F2F)) },
                            enabled = !isBusy,
                            onClick = {
                                menuExpanded = false
                                onPermanentDelete()
                            }
                        )
                    }
                }
            }

            if (status.isFailed && !source.localFilePath.isNullOrBlank()) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(start = 48.dp, top = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = onRetry,
                        enabled = !isBusy,
                        modifier = Modifier.heightIn(min = 40.dp)
                    ) {
                        Icon(Icons.Default.Refresh, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Retry Indexing", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

@Composable
private fun StatusChip(label: String, bg: Color, fg: Color) {
    Surface(color = bg, shape = RoundedCornerShape(4.dp)) {
        Text(
            text = label,
            fontSize = 10.sp,
            fontWeight = FontWeight.SemiBold,
            color = fg,
            modifier = Modifier.padding(horizontal = 6.dp, vertical = 2.dp)
        )
    }
}

@Composable
private fun IngestionFeedbackBanner(
    ingestionState: DocumentIngestionUiState,
    actionMessage: String?,
    onCancelIngestion: () -> Unit,
    onDismissIngestionState: () -> Unit,
    onDismissActionMessage: () -> Unit,
    colors: GreenAiColors
) {
    if (!actionMessage.isNullOrBlank()) {
        Spacer(modifier = Modifier.height(10.dp))
        Surface(
            color = colors.surfaceElevated,
            shape = RoundedCornerShape(8.dp),
            modifier = Modifier
                .fillMaxWidth()
                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = actionMessage,
                    fontSize = 12.sp,
                    color = colors.textPrimary,
                    modifier = Modifier.weight(1f)
                )
                IconButton(onClick = onDismissActionMessage, modifier = Modifier.size(36.dp)) {
                    Icon(Icons.Default.Close, contentDescription = "Dismiss message", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                }
            }
        }
    }

    when (ingestionState) {
        is DocumentIngestionUiState.InProgress -> {
            val prog = ingestionState.progress
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = colors.surfaceElevated,
                shape = RoundedCornerShape(10.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.8.dp, colors.brandAccent.copy(alpha = 0.6f), RoundedCornerShape(10.dp))
                    .testTag("ingestion_progress_card")
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = prog.fileName,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            color = colors.textPrimary,
                            maxLines = 1,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = onCancelIngestion, modifier = Modifier.testTag("cancel_upload_button")) {
                            Text("Cancel", fontSize = 12.sp, fontWeight = FontWeight.Bold, color = Color(0xFFD32F2F))
                        }
                    }
                    Text(text = prog.statusMessage, fontSize = 11.sp, color = colors.textSecondary)
                    Spacer(modifier = Modifier.height(6.dp))
                    if (prog.progressFraction != null) {
                        LinearProgressIndicator(
                            progress = { prog.progressFraction },
                            color = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(
                            color = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            trackColor = colors.borderSubtle,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        is DocumentIngestionUiState.Error -> {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = Color(0xFFD32F2F).copy(alpha = 0.12f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.8.dp, Color(0xFFD32F2F).copy(alpha = 0.5f), RoundedCornerShape(8.dp))
                    .testTag("ingestion_error_banner")
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = ingestionState.message,
                        fontSize = 12.sp,
                        color = if (colors.isDark) Color(0xFFFFB4AB) else Color(0xFFB71C1C),
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissIngestionState, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss error", tint = Color(0xFFD32F2F), modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        is DocumentIngestionUiState.Success -> {
            Spacer(modifier = Modifier.height(10.dp))
            Surface(
                color = colors.brandAccent.copy(alpha = 0.14f),
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(0.8.dp, colors.brandAccent.copy(alpha = 0.45f), RoundedCornerShape(8.dp))
                    .testTag("ingestion_success_banner")
            ) {
                Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = "Indexed ${ingestionState.fileName} (${DocumentIngestionEngine.formatBytes(ingestionState.fileSizeBytes)} • ${ingestionState.chunkCount} chunks)",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        color = colors.textPrimary,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismissIngestionState, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Dismiss notice", tint = colors.textSecondary, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        DocumentIngestionUiState.Idle -> Unit
    }
}

@Composable
fun PromoteToPersonalCuratedDialog(
    source: NotebookSource,
    onConfirmPromote: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GreenAiTheme.colors
    val status = source.statusEnum()
    val isIndexed = status == DocumentProcessingStatus.INDEXED && source.chunkCount > 0
    val alreadySaved = source.inPersonalCurated

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        title = {
            Text(
                text = "Add to Personal Curated Sources",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = colors.textPrimary
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(
                    text = source.title,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                    color = colors.textPrimary
                )
                DetailRow("Author / Origin", source.authorOrOrigin, colors)
                DetailRow("Publication Year", source.publicationYear?.toString() ?: "Not specified", colors)
                DetailRow("Document Type", source.formatLabel.ifBlank { source.sourceType }, colors)
                DetailRow(
                    "Extraction & Indexing",
                    if (isIndexed) "Successful (${source.chunkCount} chunks, ${source.embeddingCount} embeddings)" else status.label,
                    colors
                )

                Spacer(modifier = Modifier.height(4.dp))
                Surface(
                    color = if (alreadySaved) Color(0xFF00AA66).copy(alpha = 0.12f) else colors.surfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier.fillMaxWidth().border(0.6.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                ) {
                    Row(modifier = Modifier.padding(12.dp), verticalAlignment = Alignment.Top) {
                        Icon(
                            imageVector = if (alreadySaved) Icons.Default.CheckCircle else Icons.Default.Info,
                            contentDescription = null,
                            tint = if (alreadySaved) Color(0xFF007A49) else colors.textSecondary,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Text(
                            text = if (alreadySaved) {
                                "This document is already saved in your Personal Curated Sources. Duplicate copies will not be created."
                            } else {
                                "Saves a reference to your private Personal Curated Sources on this device without duplicating the file or embeddings. Promotion organizes your personal library and does not indicate scientific verification or add the file to Green AI Core Sources."
                            },
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmPromote,
                enabled = isIndexed && !alreadySaved,
                colors = ButtonDefaults.buttonColors(
                    containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                    contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                ),
                modifier = Modifier.testTag("confirm_promote_button")
            ) {
                Text(if (alreadySaved) "Already Saved" else "Confirm & Add")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        }
    )
}

@Composable
fun DocumentDetailsDialog(
    source: NotebookSource,
    isBusy: Boolean,
    onPromote: () -> Unit,
    onRemoveFromNotebook: () -> Unit,
    onRemoveFromPersonalCurated: () -> Unit,
    onPermanentDelete: () -> Unit,
    onRetry: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GreenAiTheme.colors
    val status = source.statusEnum()

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("Document Details", fontWeight = FontWeight.Bold, fontSize = 17.sp, color = colors.textPrimary)
                IconButton(onClick = onDismiss) {
                    Icon(Icons.Default.Close, contentDescription = "Close details", tint = colors.textSecondary)
                }
            }
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Text(source.title, fontWeight = FontWeight.Bold, fontSize = 15.sp, color = colors.textPrimary)
                DetailRow("Author / Origin", source.authorOrOrigin, colors)
                DetailRow("Publication Year", source.publicationYear?.toString() ?: "Not specified", colors)
                DetailRow("Format", source.formatLabel, colors)
                DetailRow("File Size", DocumentIngestionEngine.formatBytes(source.fileSizeBytes), colors)
                if (source.pageCount > 0) DetailRow("Pages", "${source.pageCount}", colors)
                DetailRow("Indexed Passages", "${source.chunkCount} chunks • ${source.embeddingCount} embeddings", colors)
                DetailRow("Word Count", "${source.wordCount}", colors)
                DetailRow("Processing Status", status.label, colors)
                DetailRow(
                    "Collections",
                    listOfNotNull(
                        if (source.inNotebook) "Notebook Documents" else null,
                        if (source.inPersonalCurated) "Personal Curated Sources" else null
                    ).joinToString(" • ").ifBlank { "Unassigned" },
                    colors
                )
                if (!source.processingError.isNullOrBlank()) {
                    Surface(
                        color = Color(0xFFD32F2F).copy(alpha = 0.12f),
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(modifier = Modifier.padding(10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ErrorOutline, contentDescription = null, tint = Color(0xFFD32F2F), modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(source.processingError, fontSize = 12.sp, color = Color(0xFFD32F2F))
                        }
                    }
                }
                if (source.rawContent.isNotBlank()) {
                    Text("Extracted Text Preview:", fontWeight = FontWeight.Bold, fontSize = 12.sp, color = colors.textSecondary)
                    Surface(
                        color = colors.surfaceElevated,
                        shape = RoundedCornerShape(8.dp),
                        modifier = Modifier.fillMaxWidth().border(0.5.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                    ) {
                        Text(
                            text = source.rawContent.take(500),
                            fontSize = 12.sp,
                            lineHeight = 17.sp,
                            color = colors.textPrimary,
                            modifier = Modifier.padding(10.dp)
                        )
                    }
                }
            }
        },
        confirmButton = {
            Column(modifier = Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                if (source.inNotebook && !source.inPersonalCurated && source.canPromoteToPersonalCurated()) {
                    Button(
                        onClick = onPromote,
                        enabled = !isBusy,
                        colors = ButtonDefaults.buttonColors(
                            containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                            contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                        ),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Text("Add to Personal Curated Sources", fontSize = 13.sp)
                    }
                }
                if (status.isFailed && !source.localFilePath.isNullOrBlank()) {
                    OutlinedButton(onClick = onRetry, enabled = !isBusy, modifier = Modifier.fillMaxWidth()) {
                        Text("Retry Indexing", fontSize = 13.sp)
                    }
                }
                Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (source.inNotebook) {
                        OutlinedButton(onClick = onRemoveFromNotebook, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                            Text("Remove Notebook", fontSize = 11.sp)
                        }
                    }
                    if (source.inPersonalCurated) {
                        OutlinedButton(onClick = onRemoveFromPersonalCurated, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                            Text("Remove Curated", fontSize = 11.sp)
                        }
                    }
                    OutlinedButton(onClick = onPermanentDelete, enabled = !isBusy, modifier = Modifier.weight(1f)) {
                        Text("Delete Forever", fontSize = 11.sp, color = Color(0xFFD32F2F))
                    }
                }
            }
        }
    )
}

@Composable
fun PermanentDeleteConfirmationDialog(
    source: NotebookSource,
    isLockedByOperation: Boolean,
    onConfirmDelete: () -> Unit,
    onDismiss: () -> Unit
) {
    val colors = GreenAiTheme.colors
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = colors.surfaceCard,
        title = {
            Text(
                text = "Delete Document Permanently?",
                fontWeight = FontWeight.Bold,
                fontSize = 17.sp,
                color = Color(0xFFD32F2F)
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = "You are about to permanently delete '${source.title}'.",
                    fontWeight = FontWeight.SemiBold,
                    fontSize = 13.sp,
                    color = colors.textPrimary
                )
                Text(
                    text = "This removes the local file, extracted text, ${source.chunkCount} chunks, ${source.embeddingCount} embeddings, and search index entries from both Notebook Documents and Personal Curated Sources.",
                    fontSize = 12.sp,
                    lineHeight = 17.sp,
                    color = colors.textSecondary
                )
                if (isLockedByOperation) {
                    Text(
                        text = "Deletion is temporarily blocked because this document is currently processing or part of an active research query.",
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Bold,
                        color = Color(0xFFD32F2F)
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = onConfirmDelete,
                enabled = !isLockedByOperation,
                colors = ButtonDefaults.buttonColors(containerColor = Color(0xFFD32F2F), contentColor = PureWhite),
                modifier = Modifier.testTag("confirm_permanent_delete_button")
            ) {
                Text("Delete Permanently")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = colors.textSecondary)
            }
        }
    )
}

@Composable
private fun DetailRow(label: String, value: String, colors: GreenAiColors) {
    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(text = "$label:", fontSize = 12.sp, fontWeight = FontWeight.SemiBold, color = colors.textSecondary)
        Spacer(modifier = Modifier.width(12.dp))
        Text(text = value, fontSize = 12.sp, color = colors.textPrimary)
    }
}
