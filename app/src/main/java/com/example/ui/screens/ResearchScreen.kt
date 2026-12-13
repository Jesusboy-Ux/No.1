package com.example.ui.screens

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.MenuBook
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Layers
import androidx.compose.material.icons.filled.Public
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSender
import com.example.data.model.DocumentChunk
import com.example.data.model.NotebookSource
import com.example.data.model.QueryCorpusScope
import com.example.data.model.RagOutcomeType
import com.example.data.model.ResearchMode
import com.example.ui.components.AiMarkdownResponseView
import com.example.ui.components.CitationChip
import com.example.ui.components.DocumentDetailsDialog
import com.example.ui.components.EvidenceBadge
import com.example.ui.components.NotebookSourcesDialog
import com.example.ui.components.PermanentDeleteConfirmationDialog
import com.example.ui.components.PromoteToPersonalCuratedDialog
import com.example.ui.components.SafetyWarningBanner
import com.example.ui.theme.AccentLime
import com.example.ui.theme.BotanicalDisplayFontFamily
import com.example.ui.theme.GreenAiColors
import com.example.ui.theme.GreenAiTheme
import com.example.ui.theme.PrimaryDeepTeal
import com.example.ui.theme.PureWhite
import com.example.ui.viewmodel.DocumentIngestionUiState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResearchScreen(
    messages: List<ChatMessage>,
    isThinking: Boolean,
    researchMode: ResearchMode,
    queryCorpusScope: QueryCorpusScope = QueryCorpusScope.ALL_ACTIVE,
    notebookDocuments: List<NotebookSource>,
    personalCuratedSources: List<NotebookSource> = emptyList(),
    activeSourceIds: Set<String>,
    inFlightIds: Set<String> = emptySet(),
    documentIngestionState: DocumentIngestionUiState = DocumentIngestionUiState.Idle,
    libraryActionMessage: String? = null,
    inspectedSourceDetails: NotebookSource? = null,
    promotionCandidateSource: NotebookSource? = null,
    permanentDeleteCandidateSource: NotebookSource? = null,
    onSelectResearchMode: (ResearchMode) -> Unit,
    onSelectQueryScope: (QueryCorpusScope) -> Unit = {},
    onToggleSourceActive: (String) -> Unit,
    onTogglePersonalCuratedActive: (String, Boolean) -> Unit = { _, _ -> },
    onSetAllSourcesActive: (Boolean) -> Unit,
    onImportPastedNote: (title: String, content: String, author: String) -> Unit,
    onImportDocumentFile: (Uri) -> Unit,
    onCancelDocumentIngestion: () -> Unit = {},
    onDismissIngestionState: () -> Unit = {},
    onDismissActionMessage: () -> Unit = {},
    onViewDocumentDetails: (NotebookSource?) -> Unit = {},
    onRequestPromoteToPersonalCurated: (NotebookSource?) -> Unit = {},
    onConfirmPromoteToPersonalCurated: (String) -> Unit = {},
    onRemoveFromNotebook: (String) -> Unit = {},
    onRemoveFromPersonalCurated: (String) -> Unit = {},
    onRequestPermanentDelete: (NotebookSource?) -> Unit = {},
    onConfirmPermanentDelete: (String) -> Unit = {},
    onRetryIndexing: (NotebookSource) -> Unit = {},
    onSendMessage: (String) -> Unit,
    onSelectCitation: (DocumentChunk) -> Unit,
    onBookmarkMessage: (ChatMessage) -> Unit,
    onCopyText: (String) -> Unit,
    modifier: Modifier = Modifier
) {
    val colors = GreenAiTheme.colors
    var inputText by remember { mutableStateOf("") }
    val listState = rememberLazyListState()
    var showSourcesDialog by remember { mutableStateOf(false) }

    val filePickerLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument()
    ) { uri: Uri? ->
        uri?.let { onImportDocumentFile(it) }
    }

    val quickQuestions = when {
        researchMode == ResearchMode.DIRECT_INTERNET_AI -> listOf(
            "Recent 2024 studies on Sutherlandia frutescens?",
            "Global pharmacology of African ginger (Siphonochilus aethiopicus)",
            "How does Prunus africana compare to synthetic BPH medications?",
            "Phytochemical extraction protocols for Pelargonium sidoides"
        )
        queryCorpusScope == QueryCorpusScope.NOTEBOOK_ONLY && notebookDocuments.isNotEmpty() -> listOf(
            "Summarize the main findings in my Notebook document",
            "What safety precautions or limitations are reported?",
            "What methods or compounds are described?",
            "List key conclusions with page citations"
        )
        else -> listOf(
            "Active phytochemicals in Artemisia afra?",
            "Is Bitter Leaf safe in pregnancy?",
            "Clinical trials for Devil's Claw in back pain",
            "Moringa leaf nutrition vs root bark toxicity"
        )
    }

    LaunchedEffect(messages.size, isThinking) {
        if (messages.isNotEmpty()) {
            listState.animateScrollToItem(messages.size - 1)
        }
    }

    if (showSourcesDialog) {
        NotebookSourcesDialog(
            notebookDocuments = notebookDocuments,
            personalCuratedSources = personalCuratedSources,
            activeSourceIds = activeSourceIds,
            inFlightIds = inFlightIds,
            ingestionState = documentIngestionState,
            actionMessage = libraryActionMessage,
            onDismissActionMessage = onDismissActionMessage,
            onToggleSource = onToggleSourceActive,
            onTogglePersonalCuratedActive = onTogglePersonalCuratedActive,
            onSetAllActive = onSetAllSourcesActive,
            onOpenFilePicker = {
                filePickerLauncher.launch(
                    arrayOf(
                        "application/pdf",
                        "text/plain",
                        "text/markdown",
                        "text/csv",
                        "text/comma-separated-values",
                        "application/json",
                        "text/*",
                        "*/*"
                    )
                )
            },
            onCancelIngestion = onCancelDocumentIngestion,
            onDismissIngestionState = onDismissIngestionState,
            onSavePastedNote = onImportPastedNote,
            onViewDetails = { src -> onViewDocumentDetails(src) },
            onRequestPromote = { src -> onRequestPromoteToPersonalCurated(src) },
            onRemoveFromNotebook = onRemoveFromNotebook,
            onRemoveFromPersonalCurated = onRemoveFromPersonalCurated,
            onRequestPermanentDelete = { src -> onRequestPermanentDelete(src) },
            onRetryIndexing = onRetryIndexing,
            onDismiss = { showSourcesDialog = false },
            colors = colors
        )
    }

    inspectedSourceDetails?.let { detailSrc ->
        DocumentDetailsDialog(
            source = detailSrc,
            isBusy = inFlightIds.contains(detailSrc.id) || detailSrc.isProcessing(),
            onPromote = { onRequestPromoteToPersonalCurated(detailSrc) },
            onRemoveFromNotebook = { onRemoveFromNotebook(detailSrc.id) },
            onRemoveFromPersonalCurated = { onRemoveFromPersonalCurated(detailSrc.id) },
            onPermanentDelete = { onRequestPermanentDelete(detailSrc) },
            onRetry = { onRetryIndexing(detailSrc) },
            onDismiss = { onViewDocumentDetails(null) }
        )
    }

    promotionCandidateSource?.let { promoSrc ->
        PromoteToPersonalCuratedDialog(
            source = promoSrc,
            onConfirmPromote = { onConfirmPromoteToPersonalCurated(promoSrc.id) },
            onDismiss = { onRequestPromoteToPersonalCurated(null) }
        )
    }

    permanentDeleteCandidateSource?.let { deleteSrc ->
        PermanentDeleteConfirmationDialog(
            source = deleteSrc,
            isLockedByOperation = inFlightIds.contains(deleteSrc.id) || deleteSrc.isProcessing(),
            onConfirmDelete = { onConfirmPermanentDelete(deleteSrc.id) },
            onDismiss = { onRequestPermanentDelete(null) }
        )
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .background(colors.screenBackground)
            .imePadding()
    ) {
        ResearchModeSelector(
            currentMode = researchMode,
            onSelectMode = onSelectResearchMode,
            colors = colors
        )

        if (researchMode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
            QueryScopeBar(
                currentScope = queryCorpusScope,
                onSelectScope = onSelectQueryScope,
                colors = colors
            )
            NotebookSourcesStatusBar(
                notebookCount = notebookDocuments.size,
                personalCuratedCount = personalCuratedSources.size,
                activeCount = activeSourceIds.size,
                hasFailedDocs = notebookDocuments.any { it.hasFailed() },
                onManageSources = { showSourcesDialog = true },
                colors = colors
            )
        } else {
            DirectInternetNoticeBar(colors = colors)
        }

        LazyColumn(
            state = listState,
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth()
        ) {
            item {
                ResearchWorkspaceHeader(
                    mode = researchMode,
                    scope = queryCorpusScope,
                    colors = colors
                )
            }

            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = if (researchMode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                            "Suggested Inquiries (${queryCorpusScope.label}):"
                        } else {
                            "Live Global Research Inquiries:"
                        },
                        fontWeight = FontWeight.SemiBold,
                        fontSize = 12.sp,
                        color = colors.textPrimary
                    )
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        items(quickQuestions) { query ->
                            Surface(
                                color = colors.surfaceCard,
                                shape = RoundedCornerShape(8.dp),
                                modifier = Modifier
                                    .heightIn(min = 40.dp)
                                    .border(0.7.dp, colors.borderSubtle, RoundedCornerShape(8.dp))
                                    .clickable { onSendMessage(query) }
                                    .testTag("quick_query_chip")
                            ) {
                                Text(
                                    text = query,
                                    fontSize = 12.sp,
                                    color = colors.textPrimary,
                                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)
                                )
                            }
                        }
                    }
                }
            }

            items(messages, key = { it.id }) { message ->
                ResearchMessageItem(
                    message = message,
                    colors = colors,
                    onSelectCitation = onSelectCitation,
                    onOpenSources = { showSourcesDialog = true },
                    onBookmark = { onBookmarkMessage(message) },
                    onCopy = { onCopyText(message.text) }
                )
            }

            if (isThinking) {
                item {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = colors.surfaceCard),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .border(0.7.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                            .testTag("ai_thinking_card")
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.padding(16.dp)
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(32.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(if (colors.isDark) colors.surfaceElevated else colors.brandPrimary.copy(alpha = 0.1f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Image(
                                    painter = painterResource(id = R.drawable.green_ai_logo),
                                    contentDescription = null,
                                    contentScale = ContentScale.Fit,
                                    modifier = Modifier.size(24.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                color = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column {
                                Text(
                                    text = if (researchMode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                                        "Searching ${queryCorpusScope.label}..."
                                    } else {
                                        "Querying Live Global Botanical Intelligence..."
                                    },
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 13.sp,
                                    color = colors.textPrimary
                                )
                                Text(
                                    text = if (researchMode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                                        "Matching semantic embeddings and passages with exact citations."
                                    } else {
                                        "Synthesizing open-web pharmacognosy knowledge."
                                    },
                                    fontSize = 11.sp,
                                    color = colors.textSecondary
                                )
                            }
                        }
                    }
                }
            }
        }

        Surface(
            tonalElevation = 4.dp,
            color = colors.surfaceCard,
            modifier = Modifier
                .fillMaxWidth()
                .border(0.5.dp, colors.borderSubtle)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                OutlinedTextField(
                    value = inputText,
                    onValueChange = { inputText = it },
                    placeholder = {
                        Text(
                            text = if (researchMode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                                "Ask about ${queryCorpusScope.label.lowercase()}..."
                            } else {
                                "Ask unconstrained internet AI query..."
                            },
                            fontSize = 13.sp,
                            color = colors.textMuted
                        )
                    },
                    maxLines = 3,
                    shape = RoundedCornerShape(10.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedTextColor = colors.textPrimary,
                        unfocusedTextColor = colors.textPrimary,
                        focusedBorderColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                        unfocusedBorderColor = colors.borderSubtle,
                        focusedContainerColor = colors.surfaceElevated,
                        unfocusedContainerColor = colors.surfaceElevated,
                        cursorColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                    ),
                    modifier = Modifier
                        .weight(1f)
                        .testTag("research_query_input")
                )

                Spacer(modifier = Modifier.width(10.dp))

                val isReadyToSend = inputText.isNotBlank() && !isThinking
                IconButton(
                    onClick = {
                        if (isReadyToSend) {
                            val text = inputText
                            inputText = ""
                            onSendMessage(text)
                        }
                    },
                    enabled = isReadyToSend,
                    modifier = Modifier
                        .size(48.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isReadyToSend) {
                                if (colors.isDark) colors.brandAccent else colors.brandPrimary
                            } else {
                                colors.borderSubtle
                            }
                        )
                        .testTag("send_query_button")
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.Send,
                        contentDescription = "Send research inquiry",
                        tint = if (isReadyToSend) {
                            if (colors.isDark) PrimaryDeepTeal else AccentLime
                        } else {
                            colors.textMuted
                        },
                        modifier = Modifier.size(20.dp)
                    )
                }
            }
        }
    }
}

@Composable
fun ResearchModeSelector(
    currentMode: ResearchMode,
    onSelectMode: (ResearchMode) -> Unit,
    colors: GreenAiColors
) {
    Surface(
        color = colors.surfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, colors.borderSubtle)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surfaceElevated, RoundedCornerShape(10.dp))
                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                .padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            val isLocalSelected = currentMode == ResearchMode.LOCAL_NOTEBOOK_RAG
            Surface(
                color = if (isLocalSelected) {
                    if (colors.isDark) colors.brandAccent else colors.brandPrimary
                } else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clickable { onSelectMode(ResearchMode.LOCAL_NOTEBOOK_RAG) }
                    .testTag("mode_toggle_local_rag")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.AutoMirrored.Filled.MenuBook,
                        contentDescription = null,
                        tint = if (isLocalSelected) {
                            if (colors.isDark) PrimaryDeepTeal else PureWhite
                        } else colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Notebook RAG",
                        fontWeight = if (isLocalSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp,
                        color = if (isLocalSelected) {
                            if (colors.isDark) PrimaryDeepTeal else PureWhite
                        } else colors.textSecondary
                    )
                }
            }

            val isInternetSelected = currentMode == ResearchMode.DIRECT_INTERNET_AI
            Surface(
                color = if (isInternetSelected) {
                    if (colors.isDark) colors.brandAccent else colors.brandPrimary
                } else Color.Transparent,
                shape = RoundedCornerShape(8.dp),
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 40.dp)
                    .clickable { onSelectMode(ResearchMode.DIRECT_INTERNET_AI) }
                    .testTag("mode_toggle_direct_internet")
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier.padding(vertical = 8.dp, horizontal = 8.dp)
                ) {
                    Icon(
                        imageVector = Icons.Default.Public,
                        contentDescription = null,
                        tint = if (isInternetSelected) {
                            if (colors.isDark) PrimaryDeepTeal else PureWhite
                        } else colors.textSecondary,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text(
                        text = "Direct Internet AI",
                        fontWeight = if (isInternetSelected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 12.sp,
                        color = if (isInternetSelected) {
                            if (colors.isDark) PrimaryDeepTeal else PureWhite
                        } else colors.textSecondary
                    )
                }
            }
        }
    }
}

@Composable
fun QueryScopeBar(
    currentScope: QueryCorpusScope,
    onSelectScope: (QueryCorpusScope) -> Unit,
    colors: GreenAiColors
) {
    Surface(
        color = colors.surfaceCard,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, colors.borderSubtle)
            .padding(horizontal = 14.dp, vertical = 6.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            for (scope in QueryCorpusScope.entries) {
                val selected = currentScope == scope
                Surface(
                    color = if (selected) {
                        if (colors.isDark) colors.brandAccent.copy(alpha = 0.2f) else colors.brandPrimary.copy(alpha = 0.12f)
                    } else colors.surfaceElevated,
                    shape = RoundedCornerShape(8.dp),
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .border(
                            0.8.dp,
                            if (selected) (if (colors.isDark) colors.brandAccent else colors.brandPrimary) else colors.borderSubtle,
                            RoundedCornerShape(8.dp)
                        )
                        .clickable { onSelectScope(scope) }
                        .testTag("query_scope_${scope.name.lowercase()}")
                ) {
                    Box(
                        contentAlignment = Alignment.Center,
                        modifier = Modifier.padding(horizontal = 6.dp, vertical = 8.dp)
                    ) {
                        Text(
                            text = scope.label,
                            fontSize = 11.sp,
                            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                            color = if (selected) {
                                if (colors.isDark) colors.brandAccent else colors.brandPrimary
                            } else colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun NotebookSourcesStatusBar(
    notebookCount: Int,
    personalCuratedCount: Int,
    activeCount: Int,
    hasFailedDocs: Boolean,
    onManageSources: () -> Unit,
    colors: GreenAiColors
) {
    Surface(
        color = colors.surfaceElevated,
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, colors.borderSubtle)
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = if (hasFailedDocs) Icons.Default.ErrorOutline else Icons.Default.Layers,
                    contentDescription = null,
                    tint = if (hasFailedDocs) Color(0xFFD32F2F) else if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text(
                    text = "Notebook: $notebookCount • Curated: $personalCuratedCount • Active: $activeCount",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    color = colors.textPrimary
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            OutlinedButton(
                onClick = onManageSources,
                shape = RoundedCornerShape(8.dp),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                modifier = Modifier
                    .heightIn(min = 42.dp)
                    .testTag("manage_sources_button")
            ) {
                Icon(
                    imageVector = Icons.Default.Tune,
                    contentDescription = "Manage Sources",
                    tint = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                    modifier = Modifier.size(15.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = "Manage Sources",
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    color = if (colors.isDark) colors.brandAccent else colors.brandPrimary
                )
            }
        }
    }
}

@Composable
fun DirectInternetNoticeBar(colors: GreenAiColors) {
    Surface(
        color = if (colors.isDark) Color(0xFF132F38) else Color(0xFFE8F4F8),
        modifier = Modifier
            .fillMaxWidth()
            .border(0.5.dp, if (colors.isDark) Color(0xFF244A56) else Color(0xFFBCE0EC))
            .padding(horizontal = 14.dp, vertical = 8.dp)
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth()
        ) {
            Icon(
                imageVector = Icons.Default.Language,
                contentDescription = null,
                tint = if (colors.isDark) Color(0xFF64D2EC) else Color(0xFF007A99),
                modifier = Modifier.size(16.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = "Live AI Mode: Answers draw unconstrained from global pharmacology & web knowledge.",
                fontSize = 11.sp,
                color = if (colors.isDark) Color(0xFFB4E6F3) else Color(0xFF004D60)
            )
        }
    }
}

@Composable
fun ResearchWorkspaceHeader(
    mode: ResearchMode,
    scope: QueryCorpusScope,
    colors: GreenAiColors
) {
    Card(
        colors = CardDefaults.cardColors(
            containerColor = if (colors.isDark) colors.surfaceElevated else colors.brandPrimary
        ),
        shape = RoundedCornerShape(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .border(
                0.7.dp,
                if (colors.isDark) colors.borderSubtle else Color.Transparent,
                RoundedCornerShape(12.dp)
            )
            .testTag("research_intro_card")
    ) {
        Column(modifier = Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.12f))
                        .border(0.6.dp, AccentLime.copy(alpha = 0.35f), RoundedCornerShape(8.dp)),
                    contentAlignment = Alignment.Center
                ) {
                    Image(
                        painter = painterResource(id = R.drawable.green_ai_logo),
                        contentDescription = "Official Green AI Logo",
                        contentScale = ContentScale.Fit,
                        modifier = Modifier.size(32.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = if (mode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                            "RESEARCH LAB • ${scope.label.uppercase()}"
                        } else {
                            "RESEARCH LAB • DIRECT INTERNET AI"
                        },
                        fontFamily = BotanicalDisplayFontFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 15.sp,
                        letterSpacing = 0.8.sp,
                        color = PureWhite
                    )
                    Text(
                        text = if (mode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                            scope.subtitle
                        } else {
                            "Broad Pharmacological & Web Intelligence"
                        },
                        fontSize = 12.sp,
                        color = AccentLime
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = if (mode == ResearchMode.LOCAL_NOTEBOOK_RAG) {
                    "Answers combine semantic & passage retrieval across your enabled sources with explicit page references where available."
                } else {
                    "Ask open-ended botanical and pharmacological questions without local corpus restrictions."
                },
                fontSize = 12.sp,
                lineHeight = 18.sp,
                color = PureWhite.copy(alpha = 0.9f)
            )
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun ResearchMessageItem(
    message: ChatMessage,
    colors: GreenAiColors,
    onSelectCitation: (DocumentChunk) -> Unit,
    onOpenSources: () -> Unit,
    onBookmark: () -> Unit,
    onCopy: () -> Unit
) {
    if (message.sender == ChatSender.USER) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.End
        ) {
            Surface(
                color = if (colors.isDark) colors.surfaceElevated else colors.brandPrimary,
                shape = RoundedCornerShape(topStart = 12.dp, topEnd = 4.dp, bottomStart = 12.dp, bottomEnd = 12.dp),
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .border(
                        0.5.dp,
                        if (colors.isDark) colors.borderSubtle else Color.Transparent,
                        RoundedCornerShape(topStart = 12.dp, topEnd = 4.dp, bottomStart = 12.dp, bottomEnd = 12.dp)
                    )
                    .testTag("user_chat_bubble")
            ) {
                Text(
                    text = message.text,
                    color = PureWhite,
                    fontSize = 14.sp,
                    lineHeight = 20.sp,
                    modifier = Modifier.padding(16.dp)
                )
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.Start
        ) {
            Card(
                colors = CardDefaults.cardColors(containerColor = colors.aiCardBg),
                shape = RoundedCornerShape(topStart = 4.dp, topEnd = 12.dp, bottomStart = 12.dp, bottomEnd = 12.dp),
                elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .border(
                        0.8.dp,
                        if (message.outcomeType.isTechnicalFailure) Color(0xFFD32F2F).copy(alpha = 0.55f) else colors.aiCardBorder,
                        RoundedCornerShape(topStart = 4.dp, topEnd = 12.dp, bottomStart = 12.dp, bottomEnd = 12.dp)
                    )
                    .testTag("assistant_chat_card")
            ) {
                Column(modifier = Modifier.padding(18.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (message.outcomeType.isTechnicalFailure) "Technical Notice" else "Green AI Analysis",
                                fontWeight = FontWeight.Bold,
                                fontSize = 14.sp,
                                color = if (message.outcomeType.isTechnicalFailure) Color(0xFFD32F2F) else colors.aiTextHeading
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            if (message.researchMode == ResearchMode.DIRECT_INTERNET_AI) {
                                Surface(
                                    color = if (colors.isDark) Color(0xFF1E3A44) else Color(0xFFE0F2F7),
                                    shape = RoundedCornerShape(6.dp),
                                    modifier = Modifier.border(
                                        0.5.dp,
                                        if (colors.isDark) Color(0xFF35697B) else Color(0xFFA5D8E8),
                                        RoundedCornerShape(6.dp)
                                    )
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                                    ) {
                                        Icon(
                                            imageVector = Icons.Default.Public,
                                            contentDescription = null,
                                            tint = if (colors.isDark) Color(0xFF64D2EC) else Color(0xFF007A99),
                                            modifier = Modifier.size(12.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = "Direct Internet AI",
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            color = if (colors.isDark) Color(0xFF64D2EC) else Color(0xFF007A99)
                                        )
                                    }
                                }
                            } else if (!message.outcomeType.isTechnicalFailure) {
                                message.evidenceStatus?.let { status ->
                                    EvidenceBadge(level = status)
                                }
                            }
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            IconButton(
                                onClick = onCopy,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("copy_research_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.ContentCopy,
                                    contentDescription = "Copy research analysis",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(18.dp)
                                )
                            }

                            IconButton(
                                onClick = onBookmark,
                                modifier = Modifier
                                    .size(48.dp)
                                    .testTag("bookmark_research_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Default.BookmarkBorder,
                                    contentDescription = "Save analysis to bookmarks",
                                    tint = colors.textSecondary,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    AiMarkdownResponseView(
                        markdownText = message.text,
                        colors = colors,
                        modifier = Modifier.fillMaxWidth()
                    )

                    message.suggestedRecoveryAction?.let { action ->
                        Spacer(modifier = Modifier.height(14.dp))
                        Surface(
                            color = colors.surfaceElevated,
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .border(0.8.dp, colors.borderSubtle, RoundedCornerShape(10.dp))
                        ) {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Text(
                                    text = action,
                                    fontSize = 12.sp,
                                    lineHeight = 17.sp,
                                    color = colors.textPrimary
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Button(
                                    onClick = onOpenSources,
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (colors.isDark) colors.brandAccent else colors.brandPrimary,
                                        contentColor = if (colors.isDark) PrimaryDeepTeal else PureWhite
                                    ),
                                    shape = RoundedCornerShape(8.dp),
                                    modifier = Modifier.heightIn(min = 44.dp)
                                ) {
                                    Icon(Icons.Default.Build, contentDescription = null, modifier = Modifier.size(16.dp))
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Open Document Library", fontSize = 12.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }

                    message.safetyWarning?.let { warning ->
                        Spacer(modifier = Modifier.height(14.dp))
                        SafetyWarningBanner(warningText = warning)
                    }

                    if (message.retrievedChunks.isNotEmpty()) {
                        Spacer(modifier = Modifier.height(16.dp))
                        Text(
                            text = "Cited Passages (${message.retrievedChunks.size}):",
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            color = colors.textPrimary
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            for ((idx, chunk) in message.retrievedChunks.withIndex()) {
                                CitationChip(
                                    index = idx + 1,
                                    chunk = chunk,
                                    onClick = { onSelectCitation(chunk) }
                                )
                            }
                        }
                    }

                    message.externalNotice?.let { notice ->
                        Spacer(modifier = Modifier.height(12.dp))
                        Text(
                            text = notice,
                            fontSize = 11.sp,
                            fontStyle = FontStyle.Italic,
                            color = colors.textSecondary
                        )
                    }
                }
            }
        }
    }
}
