package com.example.ui.viewmodel

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.widget.Toast
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.example.data.CuratedKnowledgeBase
import com.example.data.api.BackendHealthStatus
import com.example.data.api.ExternalBotanicalPortal
import com.example.data.api.GeminiVisionOutcome
import com.example.data.api.PlantNetOutcome
import com.example.data.api.PlantScannerService
import com.example.data.api.ScanServiceStatus
import com.example.data.local.ProxyUrlValidation
import com.example.data.local.ScannerPreferences
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSender
import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.EvidenceGraphData
import com.example.data.model.EvidenceLevel
import com.example.data.model.GraphNode
import com.example.data.model.GraphNodeType
import com.example.data.model.IdentificationLabel
import com.example.data.model.IdentificationSourceAttribution
import com.example.data.model.MedicinalPlant
import com.example.data.model.NotebookSource
import com.example.data.model.PlantNetCandidateAssessment
import com.example.data.model.PlantOrgan
import com.example.data.model.PlantScanResult
import com.example.data.model.QueryCorpusScope
import com.example.data.model.RagOutcomeType
import com.example.data.model.ResearchMode
import com.example.data.model.SavedBookmark
import com.example.data.model.ScannerFallbackMode
import com.example.data.model.SourceReference
import com.example.data.repository.DocumentActionResult
import com.example.data.repository.PlantRepository
import com.example.data.repository.PromotionResult
import com.example.domain.DocumentChunker
import com.example.domain.DocumentEmbeddingException
import com.example.domain.DocumentExtractionException
import com.example.domain.DocumentIndexingException
import com.example.domain.DocumentIngestionEngine
import com.example.domain.DocumentIngestionProgress
import com.example.domain.EmptyDocumentTextException
import com.example.domain.EvidenceGraphBuilder
import com.example.ui.theme.AppThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.UUID

enum class AppNavTab(val title: String, val subtitle: String) {
    ATLAS("Botanical Atlas", "African Medicinal Taxonomy & Herbarium"),
    SCANNER("Plant Scanner", "Optical Botanical Identification & POWO Verification"),
    RESEARCH("Research Lab", "Evidence-Grounded AI Pharmacognosy"),
    EVIDENCE_GRAPH("Evidence Graph", "Relational Phytochemical & Clinical Map"),
    CONTRIBUTE("Contribute", "Submit Ethnobotanical Field Data"),
    SAVED("Saved Research", "Bookmarked Dossiers & Citations"),
    ABOUT("About Green AI", "MeNI Research Charter & Methodologies"),

    // Aliases to maintain complete backwards compatibility
    HOME("Botanical Atlas", "African Medicinal Taxonomy & Herbarium"),
    LIBRARY("Botanical Atlas", "African Medicinal Taxonomy & Herbarium"),
    EVIDENCE("Evidence Graph", "Relational Phytochemical & Clinical Map")
}

data class IngestionFormState(
    val scientificName: String = "",
    val commonNames: String = "",
    val family: String = "",
    val localNames: String = "",
    val plantParts: String = "",
    val traditionalUses: String = "",
    val preparation: String = "",
    val phytochemicals: String = "",
    val laboratoryEvidence: String = "",
    val clinicalEvidence: String = "",
    val safetyInformation: String = "",
    val limitations: String = "",
    val sourceAuthor: String = "",
    val sourceYear: String = "2024",
    val sourceTitle: String = "",
    val sourceJournal: String = "",
    val sourceDoiOrUrl: String = "",
    val excerptChunkText: String = "",
    val evidenceTier: EvidenceLevel = EvidenceLevel.TRADITIONAL_USE_REPORTED,
    val isSubmitting: Boolean = false,
    val successMessage: String? = null,
    val errorMessage: String? = null
)

sealed interface DocumentIngestionUiState {
    data object Idle : DocumentIngestionUiState
    data class InProgress(val progress: DocumentIngestionProgress) : DocumentIngestionUiState
    data class Success(
        val fileName: String,
        val fileSizeBytes: Long,
        val chunkCount: Int,
        val wordCount: Int
    ) : DocumentIngestionUiState
    data class Error(val message: String) : DocumentIngestionUiState
}

class GreenAiViewModel(
    private val repository: PlantRepository,
    context: Context? = null,
    scannerServiceOverride: PlantScannerService? = null
) : ViewModel() {

    private val appContext = context?.applicationContext
    private val prefs = appContext?.getSharedPreferences("green_ai_user_preferences", Context.MODE_PRIVATE)
    private val scannerPrefs = ScannerPreferences(appContext)

    private val _themeMode = MutableStateFlow(
        prefs?.getString("green_ai_theme_mode", AppThemeMode.LIGHT.name)?.let {
            try { AppThemeMode.valueOf(it) } catch (_: Exception) { AppThemeMode.LIGHT }
        } ?: AppThemeMode.LIGHT
    )
    val themeMode: StateFlow<AppThemeMode> = _themeMode.asStateFlow()

    fun setThemeMode(mode: AppThemeMode) {
        _themeMode.value = mode
        prefs?.edit()?.putString("green_ai_theme_mode", mode.name)?.apply()
    }

    fun toggleTheme() {
        val next = when (_themeMode.value) {
            AppThemeMode.LIGHT -> AppThemeMode.DARK
            AppThemeMode.DARK -> AppThemeMode.LIGHT
            AppThemeMode.SYSTEM -> AppThemeMode.DARK
        }
        setThemeMode(next)
    }

    private val _currentTab = MutableStateFlow(AppNavTab.HOME)
    val currentTab: StateFlow<AppNavTab> = _currentTab.asStateFlow()

    private val _selectedPlant = MutableStateFlow<MedicinalPlant?>(null)
    val selectedPlant: StateFlow<MedicinalPlant?> = _selectedPlant.asStateFlow()

    private val _searchQuery = MutableStateFlow("")
    val searchQuery: StateFlow<String> = _searchQuery.asStateFlow()

    private val _filterEvidence = MutableStateFlow<EvidenceLevel?>(null)
    val filterEvidence: StateFlow<EvidenceLevel?> = _filterEvidence.asStateFlow()

    private val _researchMode = MutableStateFlow(ResearchMode.LOCAL_NOTEBOOK_RAG)
    val researchMode: StateFlow<ResearchMode> = _researchMode.asStateFlow()

    fun setResearchMode(mode: ResearchMode) {
        _researchMode.value = mode
    }

    private val _queryCorpusScope = MutableStateFlow(QueryCorpusScope.ALL_ACTIVE)
    val queryCorpusScope: StateFlow<QueryCorpusScope> = _queryCorpusScope.asStateFlow()

    fun setQueryCorpusScope(scope: QueryCorpusScope) {
        _queryCorpusScope.value = scope
    }

    // All user-managed documents persisted in Room (split into Notebook & Personal Curated views)
    val notebookSources: StateFlow<List<NotebookSource>> = repository.getAllNotebookSources()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val notebookDocuments: StateFlow<List<NotebookSource>> = notebookSources
        .map { list -> list.filter { it.inNotebook } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    val personalCuratedSources: StateFlow<List<NotebookSource>> = notebookSources
        .map { list -> list.filter { it.inPersonalCurated } }
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    private val _activeSourceIds = MutableStateFlow<Set<String>>(setOf(PlantRepository.CORE_CORPUS_ID))
    val activeSourceIds: StateFlow<Set<String>> = _activeSourceIds.asStateFlow()

    private val _inFlightIngestionSourceId = MutableStateFlow<String?>(null)
    val inFlightIngestionSourceId: StateFlow<String?> = _inFlightIngestionSourceId.asStateFlow()

    private val _activeQuerySourceIds = MutableStateFlow<Set<String>>(emptySet())
    val activeQuerySourceIds: StateFlow<Set<String>> = _activeQuerySourceIds.asStateFlow()

    private val _inspectedSourceDetails = MutableStateFlow<NotebookSource?>(null)
    val inspectedSourceDetails: StateFlow<NotebookSource?> = _inspectedSourceDetails.asStateFlow()

    private val _promotionCandidateSource = MutableStateFlow<NotebookSource?>(null)
    val promotionCandidateSource: StateFlow<NotebookSource?> = _promotionCandidateSource.asStateFlow()

    private val _permanentDeleteCandidateSource = MutableStateFlow<NotebookSource?>(null)
    val permanentDeleteCandidateSource: StateFlow<NotebookSource?> = _permanentDeleteCandidateSource.asStateFlow()

    private val _libraryActionMessage = MutableStateFlow<String?>(null)
    val libraryActionMessage: StateFlow<String?> = _libraryActionMessage.asStateFlow()

    fun clearLibraryActionMessage() {
        _libraryActionMessage.value = null
    }

    fun openDocumentDetails(source: NotebookSource?) {
        _inspectedSourceDetails.value = source
    }

    fun requestPromoteToPersonalCurated(source: NotebookSource?) {
        if (source == null) {
            _promotionCandidateSource.value = null
            return
        }
        _promotionCandidateSource.value = source
    }

    fun confirmPromoteToPersonalCurated(sourceId: String, context: Context? = null) {
        viewModelScope.launch {
            when (val result = repository.promoteToPersonalCurated(sourceId)) {
                is PromotionResult.Promoted -> {
                    _promotionCandidateSource.value = null
                    val msg = "Added '${result.source.title}' to Personal Curated Sources."
                    _libraryActionMessage.value = msg
                    context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
                }
                is PromotionResult.AlreadySaved -> {
                    _promotionCandidateSource.value = null
                    val msg = "'${result.source.title}' is already saved in Personal Curated Sources."
                    _libraryActionMessage.value = msg
                    context?.let { Toast.makeText(it, msg, Toast.LENGTH_SHORT).show() }
                }
                is PromotionResult.NotReady -> {
                    _libraryActionMessage.value = result.message
                    context?.let { Toast.makeText(it, result.message, Toast.LENGTH_LONG).show() }
                }
                PromotionResult.NotFound -> {
                    _promotionCandidateSource.value = null
                    _libraryActionMessage.value = "Document not found."
                }
            }
        }
    }

    fun toggleSourceActive(sourceId: String) {
        val current = _activeSourceIds.value.toMutableSet()
        val becomingActive = !current.contains(sourceId)
        if (becomingActive) {
            current.add(sourceId)
        } else {
            current.remove(sourceId)
        }
        _activeSourceIds.value = current
        if (sourceId != PlantRepository.CORE_CORPUS_ID) {
            viewModelScope.launch {
                repository.setNotebookSourceActive(sourceId, becomingActive)
            }
        }
    }

    fun togglePersonalCuratedActive(sourceId: String, active: Boolean) {
        viewModelScope.launch {
            repository.setPersonalCuratedActive(sourceId, active)
        }
    }

    fun setAllSourcesActive(active: Boolean) {
        if (active) {
            val allIds = notebookDocuments.value.map { it.id }.toMutableSet()
            allIds.add(PlantRepository.CORE_CORPUS_ID)
            _activeSourceIds.value = allIds
        } else {
            _activeSourceIds.value = emptySet()
        }
        viewModelScope.launch {
            repository.setAllNotebookSourcesActive(active)
        }
    }

    private val _documentIngestionState = MutableStateFlow<DocumentIngestionUiState>(DocumentIngestionUiState.Idle)
    val documentIngestionState: StateFlow<DocumentIngestionUiState> = _documentIngestionState.asStateFlow()

    private var activeIngestionJob: Job? = null

    fun clearDocumentIngestionState() {
        if (_documentIngestionState.value !is DocumentIngestionUiState.InProgress) {
            _documentIngestionState.value = DocumentIngestionUiState.Idle
        }
    }

    fun cancelDocumentIngestion() {
        activeIngestionJob?.cancel()
    }

    fun importPastedNote(title: String, content: String, author: String) {
        val cleanTitle = title.trim().ifBlank { "Untitled Research Note" }
        val cleanContent = content.trim()
        if (cleanContent.isBlank()) return

        val sourceId = "NOTE-" + UUID.randomUUID().toString().take(8)
        val authorOrigin = author.trim().ifBlank { "Pasted Research Note" }

        viewModelScope.launch {
            val chunks = withContext(Dispatchers.Default) {
                DocumentChunker.chunkText(
                    sourceId = sourceId,
                    sourceTitle = cleanTitle,
                    authorOrOrigin = authorOrigin,
                    rawText = cleanContent
                )
            }
            val wordCount = cleanContent.split(Regex("\\s+")).filter { it.isNotEmpty() }.size
            val preview = cleanContent.take(DocumentChunker.MAX_PREVIEW_CHARS)

            val source = NotebookSource(
                id = sourceId,
                title = cleanTitle,
                authorOrOrigin = authorOrigin,
                sourceType = "PASTED_NOTE",
                rawContent = preview,
                chunkCount = chunks.size,
                wordCount = wordCount,
                fileSizeBytes = cleanContent.toByteArray(Charsets.UTF_8).size.toLong(),
                formatLabel = "NOTE",
                isActive = true,
                inNotebook = true,
                inPersonalCurated = false,
                processingStatus = DocumentProcessingStatus.INDEXED.name
            )

            repository.insertNotebookSource(source, chunks)
            val updated = _activeSourceIds.value.toMutableSet()
            updated.add(sourceId)
            _activeSourceIds.value = updated
            _libraryActionMessage.value = "Added research note '$cleanTitle' (${chunks.size} indexed passages)."
        }
    }

    fun importDocumentFile(uri: Uri, context: Context) {
        if (_documentIngestionState.value is DocumentIngestionUiState.InProgress) {
            Toast.makeText(context, "Another document upload is currently in progress.", Toast.LENGTH_SHORT).show()
            return
        }

        val sourceId = "DOC-" + UUID.randomUUID().toString().take(8)
        _inFlightIngestionSourceId.value = sourceId
        activeIngestionJob = viewModelScope.launch {
            _documentIngestionState.value = DocumentIngestionUiState.InProgress(
                DocumentIngestionProgress(
                    sourceId = sourceId,
                    fileName = "Selected Document",
                    fileSizeBytes = 0L,
                    progressFraction = null,
                    stage = DocumentProcessingStatus.EXTRACTING,
                    statusMessage = "Validating document format & storage..."
                )
            )

            try {
                // Ensure clean index before starting
                repository.clearSourceIndex(sourceId)

                val source = DocumentIngestionEngine.ingestUri(
                    context = context,
                    uri = uri,
                    sourceId = sourceId,
                    onBatchFlush = { chunkBatch, embeddingBatch ->
                        repository.insertChunksAndEmbeddings(chunkBatch, embeddingBatch)
                    },
                    onProgress = { progress ->
                        _documentIngestionState.value = DocumentIngestionUiState.InProgress(progress)
                    }
                )

                // Check for exact duplicate content already indexed to avoid redundant duplicates
                val existingByHash = repository.findIndexedSourceByHash(source.contentHashSha256)
                if (existingByHash != null && existingByHash.id != sourceId) {
                    repository.clearSourceIndex(sourceId)
                    DocumentIngestionEngine.deleteStoredFile(source.localFilePath)

                    // Ensure it is enabled in Notebook if it was previously only in Personal Curated
                    if (!existingByHash.inNotebook) {
                        val reactivated = existingByHash.copy(inNotebook = true, isActive = true)
                        repository.insertNotebookSourceMetadata(reactivated)
                    } else {
                        repository.setNotebookSourceActive(existingByHash.id, true)
                    }

                    val updated = _activeSourceIds.value.toMutableSet()
                    updated.add(existingByHash.id)
                    _activeSourceIds.value = updated

                    _documentIngestionState.value = DocumentIngestionUiState.Success(
                        fileName = existingByHash.title,
                        fileSizeBytes = existingByHash.fileSizeBytes,
                        chunkCount = existingByHash.chunkCount,
                        wordCount = existingByHash.wordCount
                    )
                    _libraryActionMessage.value = "'${existingByHash.title}' is already indexed; activated existing local copy without duplicating chunks."
                    return@launch
                }

                repository.insertNotebookSourceMetadata(source)
                val updated = _activeSourceIds.value.toMutableSet()
                updated.add(sourceId)
                _activeSourceIds.value = updated

                _documentIngestionState.value = DocumentIngestionUiState.Success(
                    fileName = source.title,
                    fileSizeBytes = source.fileSizeBytes,
                    chunkCount = source.chunkCount,
                    wordCount = source.wordCount
                )
                Toast.makeText(
                    context,
                    "Indexed ${source.title} (${source.chunkCount} chunks)",
                    Toast.LENGTH_SHORT
                ).show()
            } catch (_: CancellationException) {
                withContext(NonCancellable) {
                    repository.deleteNotebookSource(sourceId)
                }
                _documentIngestionState.value = DocumentIngestionUiState.Error("Document upload cancelled and partial data cleaned up.")
            } catch (e: Exception) {
                val failureStatus = when (e) {
                    is DocumentEmbeddingException -> DocumentProcessingStatus.FAILED_EMBEDDING
                    is DocumentIndexingException -> DocumentProcessingStatus.FAILED_INDEXING
                    is DocumentExtractionException, is EmptyDocumentTextException -> DocumentProcessingStatus.FAILED_EXTRACTION
                    else -> null
                }
                withContext(NonCancellable) {
                    repository.clearSourceIndex(sourceId)
                    if (failureStatus != null) {
                        // Record failed entry if the file made it to local storage or failed text extraction so the user gets clear diagnosis & Retry
                        val currentProg = (_documentIngestionState.value as? DocumentIngestionUiState.InProgress)?.progress
                        val failedName = currentProg?.fileName?.takeIf { it.isNotBlank() && it != "Selected Document" }
                        if (failedName != null) {
                            repository.insertNotebookSourceMetadata(
                                NotebookSource(
                                    id = sourceId,
                                    title = failedName.substringBeforeLast('.').ifBlank { failedName },
                                    authorOrOrigin = "Upload Error",
                                    sourceType = "FILE_UPLOAD",
                                    rawContent = "",
                                    chunkCount = 0,
                                    wordCount = 0,
                                    fileSizeBytes = currentProg.fileSizeBytes,
                                    formatLabel = failedName.substringAfterLast('.', "DOC").uppercase(),
                                    isActive = true,
                                    inNotebook = true,
                                    inPersonalCurated = false,
                                    processingStatus = failureStatus.name,
                                    processingError = e.localizedMessage ?: failureStatus.label
                                )
                            )
                            val updated = _activeSourceIds.value.toMutableSet()
                            updated.add(sourceId)
                            _activeSourceIds.value = updated
                        } else {
                            repository.deleteNotebookSource(sourceId)
                        }
                    } else {
                        repository.deleteNotebookSource(sourceId)
                    }
                }
                val friendlyError = e.localizedMessage ?: "Failed to index document."
                _documentIngestionState.value = DocumentIngestionUiState.Error(friendlyError)
                Toast.makeText(context, friendlyError, Toast.LENGTH_LONG).show()
            } finally {
                _inFlightIngestionSourceId.value = null
                activeIngestionJob = null
            }
        }
    }

    fun retryDocumentIndexing(source: NotebookSource, context: Context) {
        if (_documentIngestionState.value is DocumentIngestionUiState.InProgress) {
            Toast.makeText(context, "Another document operation is in progress.", Toast.LENGTH_SHORT).show()
            return
        }
        _inFlightIngestionSourceId.value = source.id
        activeIngestionJob = viewModelScope.launch {
            _documentIngestionState.value = DocumentIngestionUiState.InProgress(
                DocumentIngestionProgress(
                    sourceId = source.id,
                    fileName = source.title,
                    fileSizeBytes = source.fileSizeBytes,
                    progressFraction = null,
                    stage = DocumentProcessingStatus.EXTRACTING,
                    statusMessage = "Retrying extraction & indexing for ${source.title}..."
                )
            )
            try {
                repository.clearSourceIndex(source.id)
                val reindexed = DocumentIngestionEngine.ingestStoredFile(
                    context = context,
                    existingSource = source,
                    onBatchFlush = { chunkBatch, embeddingBatch ->
                        repository.insertChunksAndEmbeddings(chunkBatch, embeddingBatch)
                    },
                    onProgress = { progress ->
                        _documentIngestionState.value = DocumentIngestionUiState.InProgress(progress)
                    }
                )
                repository.insertNotebookSourceMetadata(reindexed)
                _documentIngestionState.value = DocumentIngestionUiState.Success(
                    fileName = reindexed.title,
                    fileSizeBytes = reindexed.fileSizeBytes,
                    chunkCount = reindexed.chunkCount,
                    wordCount = reindexed.wordCount
                )
                _libraryActionMessage.value = "Re-indexed '${reindexed.title}' (${reindexed.chunkCount} chunks)."
            } catch (e: Exception) {
                val status = when (e) {
                    is DocumentEmbeddingException -> DocumentProcessingStatus.FAILED_EMBEDDING
                    is DocumentIndexingException -> DocumentProcessingStatus.FAILED_INDEXING
                    else -> DocumentProcessingStatus.FAILED_EXTRACTION
                }
                withContext(NonCancellable) {
                    repository.clearSourceIndex(source.id)
                    repository.insertNotebookSourceMetadata(
                        source.copy(
                            chunkCount = 0,
                            embeddingCount = 0,
                            processingStatus = status.name,
                            processingError = e.localizedMessage ?: status.label
                        )
                    )
                }
                val friendlyError = e.localizedMessage ?: "Retry failed."
                _documentIngestionState.value = DocumentIngestionUiState.Error(friendlyError)
            } finally {
                _inFlightIngestionSourceId.value = null
                activeIngestionJob = null
            }
        }
    }

    fun removeFromNotebook(sourceId: String, context: Context? = null) {
        viewModelScope.launch {
            val blockedIds = currentInFlightIds()
            when (val res = repository.removeFromNotebook(sourceId, blockedIds)) {
                is DocumentActionResult.Success -> {
                    val updated = _activeSourceIds.value.toMutableSet()
                    updated.remove(sourceId)
                    _activeSourceIds.value = updated
                    if (_inspectedSourceDetails.value?.id == sourceId && res.deletedPermanently) {
                        _inspectedSourceDetails.value = null
                    }
                    _libraryActionMessage.value = res.message
                    context?.let { Toast.makeText(it, res.message, Toast.LENGTH_SHORT).show() }
                }
                is DocumentActionResult.Blocked -> {
                    _libraryActionMessage.value = res.reason
                    context?.let { Toast.makeText(it, res.reason, Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    fun removeFromPersonalCurated(sourceId: String, context: Context? = null) {
        viewModelScope.launch {
            val blockedIds = currentInFlightIds()
            when (val res = repository.removeFromPersonalCurated(sourceId, blockedIds)) {
                is DocumentActionResult.Success -> {
                    if (_inspectedSourceDetails.value?.id == sourceId && res.deletedPermanently) {
                        _inspectedSourceDetails.value = null
                    }
                    _libraryActionMessage.value = res.message
                    context?.let { Toast.makeText(it, res.message, Toast.LENGTH_SHORT).show() }
                }
                is DocumentActionResult.Blocked -> {
                    _libraryActionMessage.value = res.reason
                    context?.let { Toast.makeText(it, res.reason, Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    fun requestPermanentDelete(source: NotebookSource?) {
        _permanentDeleteCandidateSource.value = source
    }

    fun confirmPermanentDelete(sourceId: String, context: Context? = null) {
        viewModelScope.launch {
            val blockedIds = currentInFlightIds()
            when (val res = repository.permanentlyDeleteDocument(sourceId, blockedIds)) {
                is DocumentActionResult.Success -> {
                    _permanentDeleteCandidateSource.value = null
                    if (_inspectedSourceDetails.value?.id == sourceId) {
                        _inspectedSourceDetails.value = null
                    }
                    val updated = _activeSourceIds.value.toMutableSet()
                    updated.remove(sourceId)
                    _activeSourceIds.value = updated
                    _libraryActionMessage.value = res.message
                    context?.let { Toast.makeText(it, res.message, Toast.LENGTH_SHORT).show() }
                }
                is DocumentActionResult.Blocked -> {
                    _permanentDeleteCandidateSource.value = null
                    _libraryActionMessage.value = res.reason
                    context?.let { Toast.makeText(it, res.reason, Toast.LENGTH_LONG).show() }
                }
            }
        }
    }

    fun deleteNotebookSource(sourceId: String) {
        removeFromNotebook(sourceId)
    }

    private fun currentInFlightIds(): Set<String> {
        val set = HashSet<String>(_activeQuerySourceIds.value)
        _inFlightIngestionSourceId.value?.let { set.add(it) }
        return set
    }

    private val _chatMessages = MutableStateFlow<List<ChatMessage>>(emptyList())
    val chatMessages: StateFlow<List<ChatMessage>> = _chatMessages.asStateFlow()

    private val _isAiThinking = MutableStateFlow(false)
    val isAiThinking: StateFlow<Boolean> = _isAiThinking.asStateFlow()

    private val _selectedCitationChunk = MutableStateFlow<DocumentChunk?>(null)
    val selectedCitationChunk: StateFlow<DocumentChunk?> = _selectedCitationChunk.asStateFlow()

    private val _ingestionForm = MutableStateFlow(IngestionFormState())
    val ingestionForm: StateFlow<IngestionFormState> = _ingestionForm.asStateFlow()

    // Plant Scanner integration (zero client-side API keys; routes through backend proxy)
    private val _proxyBaseUrl = MutableStateFlow(scannerPrefs.getEffectiveProxyUrl())
    val proxyBaseUrl: StateFlow<String> = _proxyBaseUrl.asStateFlow()

    private val _hasCustomProxyUrl = MutableStateFlow(scannerPrefs.hasProxyUrlOverride())
    val hasCustomProxyUrl: StateFlow<Boolean> = _hasCustomProxyUrl.asStateFlow()

    private val _proxyUrlError = MutableStateFlow<String?>(null)
    val proxyUrlError: StateFlow<String?> = _proxyUrlError.asStateFlow()

    private val _fallbackMode = MutableStateFlow(scannerPrefs.getFallbackMode())
    val fallbackMode: StateFlow<ScannerFallbackMode> = _fallbackMode.asStateFlow()

    private val _backendHealth = MutableStateFlow(BackendHealthStatus())
    val backendHealth: StateFlow<BackendHealthStatus> = _backendHealth.asStateFlow()

    private val _bookmarkedScanIds = MutableStateFlow<Set<String>>(emptySet())
    val bookmarkedScanIds: StateFlow<Set<String>> = _bookmarkedScanIds.asStateFlow()

    private val plantScannerService = scannerServiceOverride ?: PlantScannerService(
        baseUrlProvider = { _proxyBaseUrl.value }
    )

    private val _scannedPhotos = MutableStateFlow<List<Pair<Bitmap, PlantOrgan>>>(emptyList())
    val scannedPhotos: StateFlow<List<Pair<Bitmap, PlantOrgan>>> = _scannedPhotos.asStateFlow()

    private val _selectedOrgan = MutableStateFlow(PlantOrgan.LEAF)
    val selectedOrgan: StateFlow<PlantOrgan> = _selectedOrgan.asStateFlow()

    private val _scannerStatus = MutableStateFlow<ScanServiceStatus>(ScanServiceStatus.Idle)
    val scannerStatus: StateFlow<ScanServiceStatus> = _scannerStatus.asStateFlow()

    val externalBotanicalPortals: List<ExternalBotanicalPortal> = plantScannerService.externalPortals

    val allReferences: List<SourceReference> = CuratedKnowledgeBase.curatedReferences

    // Saved bookmarks from Room
    val savedBookmarks: StateFlow<List<SavedBookmark>> = repository.getAllBookmarks()
        .stateIn(
            scope = viewModelScope,
            started = SharingStarted.WhileSubscribed(5000),
            initialValue = emptyList()
        )

    // Filtered plant list
    val plants: StateFlow<List<MedicinalPlant>> = combine(
        repository.getAllPlants(),
        _searchQuery,
        _filterEvidence
    ) { allPlants, query, evidenceFilter ->
        allPlants.filter { plant ->
            val matchesQuery = query.isBlank() ||
                plant.scientificName.contains(query, ignoreCase = true) ||
                plant.commonNamesList.contains(query, ignoreCase = true) ||
                plant.family.contains(query, ignoreCase = true) ||
                plant.localNamesJson.contains(query, ignoreCase = true) ||
                plant.traditionalUsesList.contains(query, ignoreCase = true) ||
                plant.phytochemicalsList.contains(query, ignoreCase = true)

            val matchesEvidence = evidenceFilter == null || plant.reviewStatus == evidenceFilter

            matchesQuery && matchesEvidence
        }
    }.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = CuratedKnowledgeBase.curatedPlants
    )

    init {
        viewModelScope.launch {
            repository.initializeDatabase()
            repository.recoverInterruptedIngestions()
        }

        // Keep activeSourceIds synchronized with persisted Notebook active flags across restarts
        viewModelScope.launch {
            val knownPersistedIds = mutableSetOf<String>()
            repository.getAllNotebookSources().collect { sources ->
                val current = _activeSourceIds.value.toMutableSet()
                var changed = false
                for (src in sources) {
                    if (src.inNotebook && !knownPersistedIds.contains(src.id)) {
                        knownPersistedIds.add(src.id)
                        if (src.isActive && !current.contains(src.id)) {
                            current.add(src.id)
                            changed = true
                        }
                    }
                    if (!src.inNotebook && current.contains(src.id)) {
                        current.remove(src.id)
                        changed = true
                    }
                }
                if (changed) {
                    _activeSourceIds.value = current
                }
            }
        }

        _chatMessages.value = listOf(
            ChatMessage(
                id = "welcome-01",
                sender = ChatSender.ASSISTANT,
                text = "Welcome to Green AI Research Lab — Team Message ATM (MeNI).\n\n" +
                    "Query across **Green AI Core Sources**, your uploaded **Notebook Documents**, and your **Personal Curated Sources** using grounded local retrieval and verifiable citations.\n\n" +
                    "Upload PDF, TXT, Markdown, CSV, or JSON materials via **Manage Sources**, or switch between **All Sources**, **Notebook Only**, and **Curated Library**.",
                timestamp = System.currentTimeMillis(),
                isEvidenceGrounded = true
            )
        )
    }

    fun setTab(tab: AppNavTab) {
        _currentTab.value = tab
    }

    fun selectPlant(plant: MedicinalPlant?) {
        _selectedPlant.value = plant
    }

    fun setSearchQuery(query: String) {
        _searchQuery.value = query
    }

    fun setFilterEvidence(level: EvidenceLevel?) {
        _filterEvidence.value = level
    }

    fun selectCitationChunk(chunk: DocumentChunk?) {
        _selectedCitationChunk.value = chunk
    }

    fun startResearchWithQuery(query: String) {
        _selectedPlant.value = null
        _currentTab.value = AppNavTab.RESEARCH
        askQuestion(query)
    }

    // Evidence Graph & Botanical Canvas states
    private val _evidenceGraphData = MutableStateFlow(EvidenceGraphBuilder.buildGraph())
    val evidenceGraphData: StateFlow<EvidenceGraphData> = _evidenceGraphData.asStateFlow()

    private val _selectedGraphNode = MutableStateFlow<GraphNode?>(null)
    val selectedGraphNode: StateFlow<GraphNode?> = _selectedGraphNode.asStateFlow()

    private val _graphFilterType = MutableStateFlow<GraphNodeType?>(null)
    val graphFilterType: StateFlow<GraphNodeType?> = _graphFilterType.asStateFlow()

    private val _graphFilterEvidence = MutableStateFlow<EvidenceLevel?>(null)
    val graphFilterEvidence: StateFlow<EvidenceLevel?> = _graphFilterEvidence.asStateFlow()

    fun selectGraphNode(node: GraphNode?) {
        _selectedGraphNode.value = node
    }

    fun setGraphFilterType(type: GraphNodeType?) {
        _graphFilterType.value = type
    }

    fun setGraphFilterEvidence(level: EvidenceLevel?) {
        _graphFilterEvidence.value = level
    }

    fun navigateToGraphWithPlant(plantId: String) {
        val node = _evidenceGraphData.value.nodes.firstOrNull { it.associatedPlantId == plantId }
        _selectedGraphNode.value = node
        _selectedPlant.value = null
        _currentTab.value = AppNavTab.EVIDENCE_GRAPH
    }

    fun askQuestion(questionText: String) {
        val trimmed = questionText.trim()
        if (trimmed.isBlank() || _isAiThinking.value) return

        val currentMode = _researchMode.value
        val currentScope = _queryCorpusScope.value
        val activeSnapshot = _activeSourceIds.value

        val userMessage = ChatMessage(
            id = UUID.randomUUID().toString(),
            sender = ChatSender.USER,
            text = trimmed,
            timestamp = System.currentTimeMillis(),
            researchMode = currentMode
        )

        _chatMessages.value = _chatMessages.value + userMessage
        _isAiThinking.value = true
        _activeQuerySourceIds.value = activeSnapshot.filter { it != PlantRepository.CORE_CORPUS_ID }.toSet()

        viewModelScope.launch {
            try {
                val assistantResponse = repository.answerResearchQuestion(
                    question = trimmed,
                    mode = currentMode,
                    activeSourceIds = activeSnapshot,
                    scope = currentScope
                )
                _chatMessages.value = _chatMessages.value + assistantResponse
            } catch (e: Exception) {
                val errorResponse = ChatMessage(
                    id = UUID.randomUUID().toString(),
                    sender = ChatSender.ASSISTANT,
                    text = "### Retrieval Error\n\nEncountered an internal retrieval error while evaluating your query: ${e.localizedMessage ?: "Unknown error"}.\n\n**Recovery Action:** Verify your active sources in Manage Sources and try again.",
                    timestamp = System.currentTimeMillis(),
                    evidenceStatus = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                    isEvidenceGrounded = false,
                    researchMode = currentMode,
                    outcomeType = RagOutcomeType.FAILED_RETRIEVAL,
                    suggestedRecoveryAction = "Open Manage Sources and retry."
                )
                _chatMessages.value = _chatMessages.value + errorResponse
            } finally {
                _activeQuerySourceIds.value = emptySet()
                _isAiThinking.value = false
            }
        }
    }

    fun toggleBookmark(
        targetId: String,
        type: String,
        title: String,
        subtitle: String,
        snippet: String,
        evidence: EvidenceLevel?
    ) {
        viewModelScope.launch {
            val bookmark = SavedBookmark(
                id = "BM-" + UUID.randomUUID().toString().take(8),
                targetId = targetId,
                itemType = type,
                title = title,
                subtitle = subtitle,
                snippet = snippet,
                evidenceLevel = evidence
            )
            repository.toggleBookmark(bookmark)
        }
    }

    fun deleteBookmark(id: String) {
        viewModelScope.launch {
            repository.deleteBookmark(id)
        }
    }

    fun copyTextToClipboard(context: Context, text: String, toastMessage: String = "Research text copied to clipboard") {
        try {
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val clip = ClipData.newPlainText("Green AI Research", text)
            clipboard.setPrimaryClip(clip)
            Toast.makeText(context, toastMessage, Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {}
    }

    // Ingestion form state updates
    fun updateIngestionField(update: (IngestionFormState) -> IngestionFormState) {
        _ingestionForm.value = update(_ingestionForm.value)
    }

    fun submitIngestion() {
        val form = _ingestionForm.value
        if (form.scientificName.isBlank() || form.commonNames.isBlank()) {
            _ingestionForm.value = form.copy(errorMessage = "Scientific name and common names are required.")
            return
        }

        viewModelScope.launch {
            _ingestionForm.value = form.copy(isSubmitting = true, errorMessage = null, successMessage = null)
            try {
                val plantId = "CUSTOM-" + UUID.randomUUID().toString().take(6)
                val newPlant = MedicinalPlant(
                    id = plantId,
                    scientificName = form.scientificName.trim(),
                    commonNamesList = form.commonNames.trim(),
                    family = form.family.ifBlank { "Unspecified" }.trim(),
                    localNamesJson = if (form.localNames.isNotBlank()) "{\"Documented\": \"${form.localNames.trim()}\"}" else "{}",
                    plantPartsList = form.plantParts.ifBlank { "Unspecified" }.trim(),
                    geographicalContext = "User contributed record for verified African Traditional Medicine research.",
                    traditionalUsesList = form.traditionalUses.ifBlank { "Not documented" }.trim(),
                    preparationMethod = form.preparation.ifBlank { "Not documented" }.trim(),
                    phytochemicalsList = form.phytochemicals.ifBlank { "Under investigation" }.trim(),
                    laboratoryEvidence = form.laboratoryEvidence.ifBlank { "No laboratory data entered." }.trim(),
                    clinicalEvidence = form.clinicalEvidence.ifBlank { "No human clinical trials registered." }.trim(),
                    safetyInformation = form.safetyInformation.ifBlank { "Safety data not yet documented; exercise caution." }.trim(),
                    limitations = form.limitations.ifBlank { "Preliminary contributed monograph; pending peer review." }.trim(),
                    referencesJson = "[]",
                    reviewStatus = form.evidenceTier,
                    isUserCreated = true
                )

                val chunkList = mutableListOf<DocumentChunk>()
                if (form.excerptChunkText.isNotBlank()) {
                    chunkList.add(
                        DocumentChunk(
                            id = "CHUNK-" + UUID.randomUUID().toString().take(6),
                            plantId = plantId,
                            plantScientificName = form.scientificName.trim(),
                            sourceId = "REF-" + UUID.randomUUID().toString().take(6),
                            sourceTitle = form.sourceTitle.ifBlank { "Contributed Monograph on ${form.scientificName}" },
                            authors = form.sourceAuthor.ifBlank { "Project Contributor" },
                            year = form.sourceYear.toIntOrNull() ?: 2024,
                            citation = "${form.sourceAuthor.ifBlank { "Contributor" }} (${form.sourceYear}), ${form.sourceJournal.ifBlank { "Monograph" }}",
                            section = "Contributed Research Excerpt",
                            text = form.excerptChunkText.trim(),
                            evidenceTier = form.evidenceTier,
                            keywords = "${form.scientificName}, ${form.commonNames}, ${form.phytochemicals}"
                        )
                    )
                }

                repository.insertCustomPlant(newPlant, chunkList)
                _ingestionForm.value = IngestionFormState(
                    successMessage = "Successfully contributed '${form.scientificName}' into the Green AI knowledge repository!"
                )
            } catch (e: Exception) {
                _ingestionForm.value = form.copy(
                    isSubmitting = false,
                    errorMessage = "Failed to submit record: ${e.localizedMessage}"
                )
            }
        }
    }

    // --- Plant Scanner Operations ---

    fun setScannerOrgan(organ: PlantOrgan) {
        _selectedOrgan.value = organ
    }

    fun addScannedPhoto(bitmap: Bitmap, organ: PlantOrgan = _selectedOrgan.value) {
        if (_scannedPhotos.value.size < 5) {
            _scannedPhotos.value = _scannedPhotos.value + (bitmap to organ)
        }
    }

    fun removeScannedPhoto(index: Int) {
        val current = _scannedPhotos.value.toMutableList()
        if (index in current.indices) {
            current.removeAt(index)
            _scannedPhotos.value = current
        }
    }

    fun updatePhotoOrgan(index: Int, organ: PlantOrgan) {
        val current = _scannedPhotos.value.toMutableList()
        if (index in current.indices) {
            current[index] = current[index].first to organ
            _scannedPhotos.value = current
        }
    }

    fun setScannerFallbackMode(mode: ScannerFallbackMode) {
        scannerPrefs.setFallbackMode(mode)
        _fallbackMode.value = mode
    }

    fun updateProxyBaseUrl(rawUrl: String): Boolean {
        return when (val result = scannerPrefs.saveProxyUrlOverride(rawUrl)) {
            is ProxyUrlValidation.Valid -> {
                _proxyUrlError.value = null
                _proxyBaseUrl.value = scannerPrefs.getEffectiveProxyUrl()
                _hasCustomProxyUrl.value = scannerPrefs.hasProxyUrlOverride()
                true
            }
            is ProxyUrlValidation.Invalid -> {
                _proxyUrlError.value = result.reason
                false
            }
        }
    }

    fun resetProxyUrlToDefault() {
        scannerPrefs.clearProxyUrlOverride()
        _proxyUrlError.value = null
        _proxyBaseUrl.value = scannerPrefs.getEffectiveProxyUrl()
        _hasCustomProxyUrl.value = false
    }

    fun clearProxyUrlError() {
        _proxyUrlError.value = null
    }

    fun testBackendConnection(rawUrl: String? = null) {
        viewModelScope.launch {
            _backendHealth.value = BackendHealthStatus(
                isChecking = true,
                statusMessage = "Testing connection to Green AI botanical proxy..."
            )
            val candidate = rawUrl?.trim()?.takeIf { it.isNotEmpty() } ?: _proxyBaseUrl.value
            _backendHealth.value = plantScannerService.checkBackendHealth(candidate)
        }
    }

    fun clearScanner() {
        _scannedPhotos.value = emptyList()
        _scannerStatus.value = ScanServiceStatus.Idle
    }

    fun submitPlantForIdentification() {
        val photos = _scannedPhotos.value
        if (photos.isEmpty() || _scannerStatus.value is ScanServiceStatus.Analyzing) return

        if (!plantScannerService.hasConfiguredBackendUrl()) {
            _scannerStatus.value = ScanServiceStatus.MissingConfiguration(
                message = "No Green AI backend proxy URL is configured yet. Deploy the Node.js proxy with your server-side PLANTNET_API_KEY (and optional GEMINI_API_KEY), then enter its public HTTPS URL in Backend Settings above.\n\nNo private API keys are ever stored in this Android app.",
                availableExternalPortals = plantScannerService.externalPortals
            )
            return
        }

        viewModelScope.launch {
            _scannerStatus.value = ScanServiceStatus.Analyzing("Preserving specimen photos and preparing Pl@ntNet submission...")
            val preservedPaths = withContext(Dispatchers.IO) {
                ScannerPreferences.saveSpecimenThumbnails(appContext, photos)
            }

            when (
                val outcome = plantScannerService.identifyWithPlantNetProxy(
                    photos = photos,
                    preservedPaths = preservedPaths,
                    onProgress = { stepMsg ->
                        _scannerStatus.value = ScanServiceStatus.Analyzing(stepMsg)
                    }
                )
            ) {
                is PlantNetOutcome.Sufficient -> {
                    _scannerStatus.value = ScanServiceStatus.Success(outcome.result)
                }
                is PlantNetOutcome.Inconclusive -> {
                    handleInsufficientPlantNet(
                        photos = photos,
                        reasonTitle = outcome.reasonTitle,
                        reasonMessage = outcome.reasonMessage,
                        errorCode = outcome.code,
                        partialAssessment = outcome.partialAssessment,
                        preservedPaths = preservedPaths,
                        canRetryPlantNet = true
                    )
                }
                is PlantNetOutcome.Failed -> {
                    handleInsufficientPlantNet(
                        photos = photos,
                        reasonTitle = outcome.reasonTitle,
                        reasonMessage = outcome.userMessage,
                        errorCode = outcome.errorCode,
                        partialAssessment = null,
                        preservedPaths = preservedPaths,
                        canRetryPlantNet = outcome.canRetry
                    )
                }
            }
        }
    }

    private suspend fun handleInsufficientPlantNet(
        photos: List<Pair<Bitmap, PlantOrgan>>,
        reasonTitle: String,
        reasonMessage: String,
        errorCode: String,
        partialAssessment: PlantNetCandidateAssessment?,
        preservedPaths: List<String>,
        canRetryPlantNet: Boolean
    ) {
        if (_fallbackMode.value == ScannerFallbackMode.AUTOMATIC_FALLBACK) {
            runGeminiVisionFallbackOnce(
                photos = photos,
                priorPlantNetAssessment = partialAssessment,
                preservedPaths = preservedPaths,
                wasAutomaticFallback = true,
                automaticFallbackReason = reasonMessage
            )
        } else {
            _scannerStatus.value = ScanServiceStatus.AwaitingFallbackDecision(
                reasonTitle = reasonTitle,
                reasonMessage = reasonMessage,
                errorCode = errorCode,
                partialPlantNetAssessment = partialAssessment,
                preservedSpecimenPaths = preservedPaths,
                canRetryPlantNet = canRetryPlantNet
            )
        }
    }

    fun tryGeminiVisionFallback() {
        val currentState = _scannerStatus.value as? ScanServiceStatus.AwaitingFallbackDecision ?: return
        val photos = _scannedPhotos.value
        if (photos.isEmpty()) return

        viewModelScope.launch {
            runGeminiVisionFallbackOnce(
                photos = photos,
                priorPlantNetAssessment = currentState.partialPlantNetAssessment,
                preservedPaths = currentState.preservedSpecimenPaths,
                wasAutomaticFallback = false,
                automaticFallbackReason = null
            )
        }
    }

    fun continueWithoutFurtherIdentification() {
        val currentState = _scannerStatus.value as? ScanServiceStatus.AwaitingFallbackDecision
        if (currentState?.partialPlantNetAssessment != null) {
            val photos = _scannedPhotos.value
            viewModelScope.launch {
                _scannerStatus.value = ScanServiceStatus.Analyzing("Preparing partial Pl@ntNet botanical record...")
                val partialResult = plantScannerService.buildPartialPlantNetResult(
                    assessment = currentState.partialPlantNetAssessment,
                    photos = photos,
                    preservedPaths = currentState.preservedSpecimenPaths
                )
                _scannerStatus.value = ScanServiceStatus.Success(partialResult)
            }
        } else {
            _scannerStatus.value = ScanServiceStatus.Idle
        }
    }

    private suspend fun runGeminiVisionFallbackOnce(
        photos: List<Pair<Bitmap, PlantOrgan>>,
        priorPlantNetAssessment: PlantNetCandidateAssessment?,
        preservedPaths: List<String>,
        wasAutomaticFallback: Boolean,
        automaticFallbackReason: String?
    ) {
        _scannerStatus.value = ScanServiceStatus.Analyzing(
            if (wasAutomaticFallback) {
                "Pl@ntNet was insufficient; running single-pass Gemini Vision secondary analysis..."
            } else {
                "Running single-pass Gemini Vision morphological analysis..."
            }
        )

        when (
            val outcome = plantScannerService.identifyWithGeminiVisionProxy(
                photos = photos,
                priorPlantNetAssessment = priorPlantNetAssessment,
                preservedPaths = preservedPaths,
                wasAutomaticFallback = wasAutomaticFallback,
                automaticFallbackReason = automaticFallbackReason,
                onProgress = { msg ->
                    _scannerStatus.value = ScanServiceStatus.Analyzing(msg)
                }
            )
        ) {
            is GeminiVisionOutcome.Success -> {
                _scannerStatus.value = ScanServiceStatus.Success(outcome.result)
            }
            is GeminiVisionOutcome.Failed -> {
                val partialResult = if (priorPlantNetAssessment != null) {
                    plantScannerService.buildPartialPlantNetResult(
                        assessment = priorPlantNetAssessment,
                        photos = photos,
                        preservedPaths = preservedPaths
                    )
                } else null

                val combinedMessage = buildString {
                    if (!automaticFallbackReason.isNullOrBlank()) {
                        append("Primary Pl@ntNet step: $automaticFallbackReason\n\n")
                    }
                    append("Secondary Gemini Vision step: ${outcome.userMessage}")
                }

                _scannerStatus.value = ScanServiceStatus.Error(
                    message = combinedMessage,
                    suggestion = "You can verify any candidate scientific name below via Kew POWO & GBIF, or adjust your specimen photos and retry.",
                    canRetry = false,
                    partialPlantNetResult = partialResult
                )
            }
        }
    }

    fun inspectPartialPlantNetResult(partialResult: PlantScanResult) {
        _scannerStatus.value = ScanServiceStatus.Success(partialResult)
    }

    fun bookmarkScanResult(result: PlantScanResult) {
        viewModelScope.launch {
            val summary = buildString {
                append("Source: ${result.sourceAttributionLabel}. ")
                result.plantNetAssessment?.let { pn ->
                    val pct = pn.confidenceScore?.let { " (${(it * 100).toInt()}%)" }.orEmpty()
                    append("Pl@ntNet: ${pn.scientificName}$pct. ")
                }
                result.geminiVisionAssessment?.let { gv ->
                    append("Gemini Vision (AI candidate): ${gv.scientificName}. ")
                }
                if (result.disagreement?.hasDisagreement == true) {
                    append("Disagreement flagged; verify against Kew POWO / GBIF. ")
                }
                append("Not a confirmed botanical identity or medicinal clearance.")
            }

            val bookmark = SavedBookmark(
                id = "SCAN-${result.id}",
                targetId = result.preservedSpecimenPaths.firstOrNull() ?: result.id,
                itemType = "PLANT_SCAN",
                title = result.primaryScientificName,
                subtitle = result.sourceAttributionLabel,
                snippet = summary,
                evidenceLevel = null
            )
            repository.toggleBookmark(bookmark)
            _bookmarkedScanIds.value = _bookmarkedScanIds.value + result.id
        }
    }

    fun crossCheckScientificName(scientificName: String) {
        val query = scientificName.trim()
        if (query.isBlank()) return

        viewModelScope.launch {
            _scannerStatus.value = ScanServiceStatus.Analyzing("Cross-checking '$query' against Kew Gardens POWO and GBIF...")
            val ref = plantScannerService.crossCheckTaxonomy(query)
            if (ref != null) {
                val crossCheckResult = PlantScanResult(
                    id = UUID.randomUUID().toString(),
                    primaryScientificName = ref.canonicalName,
                    authorship = ref.matchedScientificName.removePrefix(ref.canonicalName).trim().takeIf { it.isNotBlank() },
                    family = ref.family.ifBlank { "Verified Botanical Taxon" },
                    genus = ref.genus.ifBlank { ref.canonicalName.split(" ").firstOrNull() ?: "" },
                    commonNames = emptyList(),
                    observedOrgans = emptyList(),
                    identificationService = IdentificationSourceAttribution.MANUAL_TAXONOMY_CHECK.displayText,
                    sourceAttribution = IdentificationSourceAttribution.MANUAL_TAXONOMY_CHECK,
                    sourceAttributionLabel = IdentificationSourceAttribution.MANUAL_TAXONOMY_CHECK.displayText,
                    confidenceScore = ref.confidence.toDouble() / 100.0,
                    confidenceDocumentation = "Taxonomic cross-reference confidence: ${ref.confidence}%. Validated against international botanical nomenclature index.",
                    primaryLabel = IdentificationLabel.CROSS_REFERENCE_FOUND,
                    morphologicalObservations = "Taxonomic record retrieved directly from international botanical herbarium index.",
                    taxonomicReference = ref,
                    alternatives = emptyList(),
                    curatedMonographMatch = CuratedKnowledgeBase.curatedPlants.firstOrNull {
                        it.scientificName.contains(ref.canonicalName, ignoreCase = true) ||
                            ref.canonicalName.contains(it.scientificName, ignoreCase = true)
                    }
                )
                _scannerStatus.value = ScanServiceStatus.Success(crossCheckResult)
            } else {
                _scannerStatus.value = ScanServiceStatus.Error(
                    message = "Could not find an authoritative botanical record for '$query' in Kew POWO or GBIF. Verify spelling or rank."
                )
            }
        }
    }

    class Factory(
        private val repository: PlantRepository,
        private val context: Context? = null
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            if (modelClass.isAssignableFrom(GreenAiViewModel::class.java)) {
                return GreenAiViewModel(repository, context) as T
            }
            throw IllegalArgumentException("Unknown ViewModel class")
        }
    }
}
