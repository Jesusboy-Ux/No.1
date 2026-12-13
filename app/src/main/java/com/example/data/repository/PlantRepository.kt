package com.example.data.repository

import androidx.sqlite.db.SimpleSQLiteQuery
import com.example.data.CuratedKnowledgeBase
import com.example.data.api.GeminiService
import com.example.data.api.GroundedAiResult
import com.example.data.local.AppDatabase
import com.example.data.model.ChatMessage
import com.example.data.model.ChatSender
import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentEmbedding
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.MedicinalPlant
import com.example.data.model.NotebookSource
import com.example.data.model.QueryCorpusScope
import com.example.data.model.RagOutcomeType
import com.example.data.model.ResearchMode
import com.example.data.model.SavedBookmark
import com.example.domain.DocumentIngestionEngine
import com.example.domain.EmbeddingEngine
import com.example.domain.RetrievalEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.withContext
import java.util.UUID

sealed interface PromotionResult {
    data class Promoted(val source: NotebookSource) : PromotionResult
    data class AlreadySaved(val source: NotebookSource) : PromotionResult
    data class NotReady(val message: String) : PromotionResult
    data object NotFound : PromotionResult
}

sealed interface DocumentActionResult {
    data class Success(val message: String, val deletedPermanently: Boolean = false) : DocumentActionResult
    data class Blocked(val reason: String) : DocumentActionResult
}

class PlantRepository(
    private val database: AppDatabase,
    private val geminiService: GeminiService = GeminiService(),
    private val retrievalEngine: RetrievalEngine = RetrievalEngine()
) {

    companion object {
        const val CORE_CORPUS_ID = "CURATED_CORPUS"
    }

    fun getAllPlants(): Flow<List<MedicinalPlant>> {
        return database.plantDao().getAllPlants().map { dbPlants ->
            if (dbPlants.isEmpty()) {
                CuratedKnowledgeBase.curatedPlants
            } else {
                val customOnly = dbPlants.filter { it.isUserCreated }
                CuratedKnowledgeBase.curatedPlants + customOnly
            }
        }
    }

    suspend fun getPlantById(id: String): MedicinalPlant? {
        val dbPlant = database.plantDao().getPlantById(id)
        if (dbPlant != null) return dbPlant
        return CuratedKnowledgeBase.curatedPlants.firstOrNull { it.id == id }
    }

    suspend fun getAllChunks(): List<DocumentChunk> = withContext(Dispatchers.IO) {
        val curated = CuratedKnowledgeBase.curatedDocumentChunks
        return@withContext try {
            val dbChunks = database.chunkDao().searchChunks("")
            if (dbChunks.isNotEmpty()) {
                val customOnly = dbChunks.filter { dbChunk -> curated.none { it.id == dbChunk.id } }
                curated + customOnly
            } else {
                curated
            }
        } catch (_: Exception) {
            curated
        }
    }

    /**
     * Loads candidate chunks scoped by collection & query tokens, capped safely for large PDFs
     * while preserving early/abstract representative chunks for overview queries.
     */
    suspend fun getCandidateChunksForQuery(
        question: String,
        activeSourceIds: Set<String>?,
        scope: QueryCorpusScope = QueryCorpusScope.ALL_ACTIVE
    ): List<DocumentChunk> = withContext(Dispatchers.IO) {
        val allSources = database.notebookSourceDao().getAllSourcesOnce()
        val targeted = resolveTargetedSources(allSources, activeSourceIds, scope)
        loadCandidateChunksInternal(question, targeted.includeCoreCorpus, targeted.selectedSourceIds)
    }

    private data class TargetedCorpus(
        val includeCoreCorpus: Boolean,
        val selectedSources: List<NotebookSource>,
        val selectedSourceIds: List<String>
    )

    private fun resolveTargetedSources(
        allSources: List<NotebookSource>,
        activeSourceIds: Set<String>?,
        scope: QueryCorpusScope
    ): TargetedCorpus {
        val coreEnabledByToggle = activeSourceIds == null || activeSourceIds.contains(CORE_CORPUS_ID)

        val includeCore = when (scope) {
            QueryCorpusScope.ALL_ACTIVE -> coreEnabledByToggle
            QueryCorpusScope.CURATED_LIBRARY -> coreEnabledByToggle
            QueryCorpusScope.NOTEBOOK_ONLY -> false
        }

        val selected = when (scope) {
            QueryCorpusScope.ALL_ACTIVE -> {
                allSources.filter { src ->
                    if (activeSourceIds == null) {
                        src.inNotebook || src.inPersonalCurated
                    } else {
                        (src.inNotebook && activeSourceIds.contains(src.id)) ||
                            (src.inPersonalCurated && (activeSourceIds.contains(src.id) || src.isActiveInCurated))
                    }
                }
            }
            QueryCorpusScope.NOTEBOOK_ONLY -> {
                allSources.filter { src ->
                    src.inNotebook && (activeSourceIds == null || activeSourceIds.contains(src.id))
                }
            }
            QueryCorpusScope.CURATED_LIBRARY -> {
                allSources.filter { src ->
                    src.inPersonalCurated && (activeSourceIds == null || src.isActiveInCurated || activeSourceIds.contains(src.id))
                }
            }
        }

        return TargetedCorpus(
            includeCoreCorpus = includeCore,
            selectedSources = selected,
            selectedSourceIds = selected.map { it.id }
        )
    }

    private suspend fun loadCandidateChunksInternal(
        question: String,
        includeCore: Boolean,
        userSourceIds: List<String>
    ): List<DocumentChunk> {
        val curatedSet = if (includeCore) CuratedKnowledgeBase.curatedDocumentChunks else emptyList()
        if (userSourceIds.isEmpty()) {
            return curatedSet
        }

        val tokens = EmbeddingEngine.tokenizeNormalized(question)
            .flatMap { token ->
                val stem = EmbeddingEngine.stemToken(token)
                if (stem != token && stem.length >= 4) listOf(token, stem) else listOf(token)
            }
            .distinct()
            .take(10)

        val matchedUserChunks = try {
            val args = mutableListOf<Any>()
            val placeholders = userSourceIds.joinToString(",") { "?" }
            args.addAll(userSourceIds)

            val whereClauses = mutableListOf("sourceId IN ($placeholders)")
            if (tokens.isNotEmpty()) {
                val tokenConditions = tokens.joinToString(" OR ") {
                    args.add("%$it%")
                    args.add("%$it%")
                    args.add("%$it%")
                    "(text LIKE ? OR keywords LIKE ? OR sourceTitle LIKE ?)"
                }
                whereClauses.add("($tokenConditions)")
            }

            val sql = "SELECT * FROM document_chunks WHERE ${whereClauses.joinToString(" AND ")} ORDER BY rowid ASC LIMIT 240"
            database.chunkDao().getCandidateChunks(SimpleSQLiteQuery(sql, args.toTypedArray()))
        } catch (_: Exception) {
            emptyList()
        }

        // Also pull up to a small representative window from each selected user source so
        // summary/overview queries or conceptual synonym queries always have source coverage.
        val representativeChunks = mutableListOf<DocumentChunk>()
        val perSourceSampleLimit = (48 / userSourceIds.size.coerceAtLeast(1)).coerceIn(8, 24)
        for (srcId in userSourceIds.take(10)) {
            runCatching {
                representativeChunks.addAll(database.chunkDao().getChunksForSource(srcId, perSourceSampleLimit))
            }
        }

        val seenIds = HashSet<String>(curatedSet.size + matchedUserChunks.size + representativeChunks.size)
        val combined = ArrayList<DocumentChunk>()
        for (chunk in curatedSet) {
            if (seenIds.add(chunk.id)) combined.add(chunk)
        }
        for (chunk in matchedUserChunks) {
            if (seenIds.add(chunk.id)) combined.add(chunk)
        }
        for (chunk in representativeChunks) {
            if (seenIds.add(chunk.id)) combined.add(chunk)
        }
        return combined
    }

    suspend fun insertCustomPlant(
        plant: MedicinalPlant,
        chunks: List<DocumentChunk>
    ) = withContext(Dispatchers.IO) {
        database.plantDao().insertPlant(plant)
        if (chunks.isNotEmpty()) {
            val embeddings = chunks.map { EmbeddingEngine.buildEmbedding(it) }
            insertChunksAndEmbeddings(chunks, embeddings)
        }
    }

    // Notebook Sources & Personal Curated Library

    fun getAllNotebookSources(): Flow<List<NotebookSource>> {
        return database.notebookSourceDao().getAllSources()
    }

    suspend fun getNotebookSourceById(id: String): NotebookSource? = withContext(Dispatchers.IO) {
        database.notebookSourceDao().getSourceById(id)
    }

    suspend fun findIndexedSourceByHash(sha256: String): NotebookSource? = withContext(Dispatchers.IO) {
        if (sha256.isBlank()) null else database.notebookSourceDao().findIndexedByHash(sha256)
    }

    suspend fun insertNotebookSource(
        source: NotebookSource,
        chunks: List<DocumentChunk>
    ) = withContext(Dispatchers.IO) {
        val embeddings = chunks.map { EmbeddingEngine.buildEmbedding(it) }
        val updatedSource = source.copy(
            embeddingCount = embeddings.size,
            processingStatus = DocumentProcessingStatus.INDEXED.name,
            processingError = null
        )
        database.notebookSourceDao().insertSource(updatedSource)
        insertChunksAndEmbeddings(chunks, embeddings)
    }

    suspend fun insertChunkBatch(chunks: List<DocumentChunk>) = withContext(Dispatchers.IO) {
        if (chunks.isNotEmpty()) {
            chunks.chunked(250).forEach { batch ->
                database.chunkDao().insertChunks(batch)
            }
        }
    }

    suspend fun insertChunksAndEmbeddings(
        chunks: List<DocumentChunk>,
        embeddings: List<DocumentEmbedding>
    ) = withContext(Dispatchers.IO) {
        if (chunks.isNotEmpty()) {
            chunks.chunked(250).forEach { batch ->
                database.chunkDao().insertChunks(batch)
            }
        }
        if (embeddings.isNotEmpty()) {
            embeddings.chunked(250).forEach { batch ->
                database.embeddingDao().insertEmbeddings(batch)
            }
        }
    }

    suspend fun clearSourceIndex(sourceId: String) = withContext(Dispatchers.IO) {
        database.embeddingDao().deleteEmbeddingsBySourceId(sourceId)
        database.chunkDao().deleteChunksBySourceId(sourceId)
    }

    suspend fun insertNotebookSourceMetadata(source: NotebookSource) = withContext(Dispatchers.IO) {
        database.notebookSourceDao().insertSource(source)
    }

    suspend fun setNotebookSourceActive(id: String, isActive: Boolean) = withContext(Dispatchers.IO) {
        database.notebookSourceDao().setSourceActive(id, isActive)
    }

    suspend fun setPersonalCuratedActive(id: String, isActive: Boolean) = withContext(Dispatchers.IO) {
        database.notebookSourceDao().setSourceActiveInCurated(id, isActive)
    }

    suspend fun setAllNotebookSourcesActive(isActive: Boolean) = withContext(Dispatchers.IO) {
        database.notebookSourceDao().setAllSourcesActive(isActive)
    }

    /**
     * Promotes an existing Notebook document to Personal Curated Sources without duplicating
     * its stored file, extracted text, chunks, or embeddings.
     */
    suspend fun promoteToPersonalCurated(sourceId: String): PromotionResult = withContext(Dispatchers.IO) {
        val existing = database.notebookSourceDao().getSourceById(sourceId)
            ?: return@withContext PromotionResult.NotFound

        if (existing.inPersonalCurated) {
            return@withContext PromotionResult.AlreadySaved(existing)
        }
        if (existing.isProcessing()) {
            return@withContext PromotionResult.NotReady(
                "Document is still ${existing.statusEnum().label.lowercase()}. Wait for indexing to complete."
            )
        }
        if (existing.hasFailed() || existing.chunkCount <= 0) {
            return@withContext PromotionResult.NotReady(
                existing.processingError ?: "Text extraction or indexing did not succeed. Retry indexing before adding to Personal Curated Sources."
            )
        }

        val now = System.currentTimeMillis()
        database.notebookSourceDao().setPersonalCurated(
            id = sourceId,
            inPersonalCurated = true,
            promotedAt = now,
            isActiveInCurated = true
        )
        val updated = database.notebookSourceDao().getSourceById(sourceId) ?: existing.copy(
            inPersonalCurated = true,
            promotedAt = now,
            isActiveInCurated = true
        )
        PromotionResult.Promoted(updated)
    }

    /**
     * Removes a document from Notebook membership.
     * Keeps underlying file, chunks, and embeddings intact if still part of Personal Curated Sources.
     */
    suspend fun removeFromNotebook(
        sourceId: String,
        inFlightSourceIds: Set<String> = emptySet()
    ): DocumentActionResult = withContext(Dispatchers.IO) {
        if (isCoreSourceId(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Green AI Core Sources are application-managed and cannot be removed or modified.")
        }
        if (inFlightSourceIds.contains(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Cannot remove a document while it is actively processing or being queried.")
        }
        val source = database.notebookSourceDao().getSourceById(sourceId)
            ?: return@withContext DocumentActionResult.Blocked("Document no longer exists.")
        if (source.isProcessing()) {
            return@withContext DocumentActionResult.Blocked("Document is still processing. Cancel processing before removing.")
        }

        if (source.inPersonalCurated) {
            database.notebookSourceDao().setInNotebook(sourceId, false)
            database.notebookSourceDao().setSourceActive(sourceId, false)
            DocumentActionResult.Success(
                message = "Removed '${source.title}' from Notebook. Retained in Personal Curated Sources.",
                deletedPermanently = false
            )
        } else {
            eraseSourceCompletely(source)
            DocumentActionResult.Success(
                message = "Deleted '${source.title}' and its local index.",
                deletedPermanently = true
            )
        }
    }

    /**
     * Removes a document from Personal Curated Sources membership.
     * Keeps underlying file, chunks, and embeddings intact if still part of Notebook.
     */
    suspend fun removeFromPersonalCurated(
        sourceId: String,
        inFlightSourceIds: Set<String> = emptySet()
    ): DocumentActionResult = withContext(Dispatchers.IO) {
        if (isCoreSourceId(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Green AI Core Sources cannot be removed.")
        }
        if (inFlightSourceIds.contains(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Cannot modify a document while it is actively processing or being queried.")
        }
        val source = database.notebookSourceDao().getSourceById(sourceId)
            ?: return@withContext DocumentActionResult.Blocked("Document no longer exists.")

        if (source.inNotebook) {
            database.notebookSourceDao().setPersonalCurated(
                id = sourceId,
                inPersonalCurated = false,
                promotedAt = null,
                isActiveInCurated = false
            )
            DocumentActionResult.Success(
                message = "Removed '${source.title}' from Personal Curated Sources. Still available in Notebook.",
                deletedPermanently = false
            )
        } else {
            eraseSourceCompletely(source)
            DocumentActionResult.Success(
                message = "Removed '${source.title}' from device storage.",
                deletedPermanently = true
            )
        }
    }

    /**
     * Permanently deletes the document from both Notebook and Personal Curated Sources,
     * wiping its local file, chunks, embeddings, metadata, and search-index entries.
     */
    suspend fun permanentlyDeleteDocument(
        sourceId: String,
        inFlightSourceIds: Set<String> = emptySet()
    ): DocumentActionResult = withContext(Dispatchers.IO) {
        if (isCoreSourceId(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Green AI Core Sources are protected and cannot be deleted.")
        }
        if (inFlightSourceIds.contains(sourceId)) {
            return@withContext DocumentActionResult.Blocked("Cannot delete while processing or an active research query is using this document.")
        }
        val source = database.notebookSourceDao().getSourceById(sourceId)
            ?: return@withContext DocumentActionResult.Blocked("Document not found.")
        if (source.isProcessing()) {
            return@withContext DocumentActionResult.Blocked("Document is still processing. Cancel processing before deleting permanently.")
        }

        eraseSourceCompletely(source)
        DocumentActionResult.Success(
            message = "Permanently deleted '${source.title}' and all local chunks, embeddings, and files.",
            deletedPermanently = true
        )
    }

    suspend fun deleteNotebookSource(id: String) = withContext(Dispatchers.IO) {
        if (isCoreSourceId(id)) return@withContext
        val existing = database.notebookSourceDao().getSourceById(id)
        if (existing != null) {
            eraseSourceCompletely(existing)
        } else {
            database.embeddingDao().deleteEmbeddingsBySourceId(id)
            database.chunkDao().deleteChunksBySourceId(id)
            database.notebookSourceDao().deleteSourceById(id)
        }
    }

    private suspend fun eraseSourceCompletely(source: NotebookSource) {
        database.embeddingDao().deleteEmbeddingsBySourceId(source.id)
        database.chunkDao().deleteChunksBySourceId(source.id)
        database.notebookSourceDao().deleteSourceById(source.id)
        DocumentIngestionEngine.deleteStoredFile(source.localFilePath)
    }

    private fun isCoreSourceId(sourceId: String): Boolean {
        return sourceId == CORE_CORPUS_ID || sourceId.startsWith("PLANT-") || sourceId.startsWith("REF-")
    }

    /**
     * Recovers any ingestion records interrupted by process death or crash on previous launch.
     */
    suspend fun recoverInterruptedIngestions(): Int = withContext(Dispatchers.IO) {
        val allSources = database.notebookSourceDao().getAllSourcesOnce()
        var recoveredCount = 0
        for (source in allSources) {
            if (source.isProcessing()) {
                database.embeddingDao().deleteEmbeddingsBySourceId(source.id)
                database.chunkDao().deleteChunksBySourceId(source.id)
                database.notebookSourceDao().insertSource(
                    source.copy(
                        chunkCount = 0,
                        embeddingCount = 0,
                        processingStatus = DocumentProcessingStatus.FAILED_INDEXING.name,
                        processingError = "Upload or indexing was interrupted before completion. Tap Retry to re-index."
                    )
                )
                recoveredCount++
            }
        }
        recoveredCount
    }

    fun getAllBookmarks(): Flow<List<SavedBookmark>> {
        return database.bookmarkDao().getAllBookmarks()
    }

    suspend fun toggleBookmark(bookmark: SavedBookmark): Boolean {
        val count = database.bookmarkDao().isBookmarked(bookmark.targetId)
        return if (count > 0) {
            database.bookmarkDao().deleteBookmarkByTargetId(bookmark.targetId)
            false
        } else {
            database.bookmarkDao().insertBookmark(bookmark)
            true
        }
    }

    suspend fun isBookmarked(targetId: String): Boolean {
        return database.bookmarkDao().isBookmarked(targetId) > 0
    }

    suspend fun deleteBookmark(id: String) {
        database.bookmarkDao().deleteBookmarkById(id)
    }

    suspend fun answerResearchQuestion(
        question: String,
        mode: ResearchMode = ResearchMode.LOCAL_NOTEBOOK_RAG,
        activeSourceIds: Set<String>? = null,
        scope: QueryCorpusScope = QueryCorpusScope.ALL_ACTIVE
    ): ChatMessage = withContext(Dispatchers.IO) {
        if (mode == ResearchMode.DIRECT_INTERNET_AI) {
            val liveResult = geminiService.generateDirectInternetAnswer(question)
            return@withContext ChatMessage(
                id = UUID.randomUUID().toString(),
                sender = ChatSender.ASSISTANT,
                text = liveResult.answerText,
                timestamp = System.currentTimeMillis(),
                retrievedChunks = emptyList(),
                evidenceStatus = null,
                safetyWarning = null,
                isEvidenceGrounded = false,
                externalNotice = liveResult.externalNotice ?: "Direct Internet AI Query",
                researchMode = ResearchMode.DIRECT_INTERNET_AI
            )
        }

        val allSources = database.notebookSourceDao().getAllSourcesOnce()
        val targeted = resolveTargetedSources(allSources, activeSourceIds, scope)

        val candidateChunks = loadCandidateChunksInternal(
            question = question,
            includeCore = targeted.includeCoreCorpus,
            userSourceIds = targeted.selectedSourceIds
        )

        // Load persisted semantic embeddings for candidate chunks belonging to user sources
        val userCandidateIds = candidateChunks
            .asSequence()
            .filter { !it.isCoreSource() }
            .map { it.id }
            .toList()

        val embeddingVectors = HashMap<String, FloatArray>(userCandidateIds.size)
        if (userCandidateIds.isNotEmpty()) {
            userCandidateIds.chunked(300).forEach { idBatch ->
                runCatching {
                    val rows = database.embeddingDao().getEmbeddingsForChunkIds(idBatch)
                    for (row in rows) {
                        embeddingVectors[row.chunkId] = EmbeddingEngine.decodeVector(row.vectorBytes)
                    }
                }
            }
        }

        val assessment = retrievalEngine.retrieveHybrid(
            query = question,
            candidateChunks = candidateChunks,
            embeddingsByChunkId = embeddingVectors,
            selectedSources = targeted.selectedSources,
            includeCoreCorpus = targeted.includeCoreCorpus
        )

        val aiResult: GroundedAiResult = geminiService.generateGroundedAnswer(
            question = question,
            assessment = assessment,
            scope = scope
        )

        val recoveryAction = when {
            assessment.outcomeType == RagOutcomeType.FAILED_RETRIEVAL && !targeted.includeCoreCorpus && targeted.selectedSources.isEmpty() ->
                "Open Manage Sources to select Notebook documents or switch to All Sources."
            assessment.outcomeType.isTechnicalFailure ->
                "Open Manage Sources to inspect failed documents and tap Retry."
            assessment.failedSources.isNotEmpty() ->
                "${assessment.failedSources.size} selected document(s) had indexing errors. Open Manage Sources to retry them."
            else -> null
        }

        ChatMessage(
            id = UUID.randomUUID().toString(),
            sender = ChatSender.ASSISTANT,
            text = aiResult.answerText,
            timestamp = System.currentTimeMillis(),
            retrievedChunks = assessment.retrievedChunks,
            evidenceStatus = assessment.evidenceLevel,
            safetyWarning = assessment.safetyWarning,
            isEvidenceGrounded = !assessment.outcomeType.isTechnicalFailure,
            externalNotice = aiResult.externalNotice,
            researchMode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            outcomeType = assessment.outcomeType,
            failedSourceIds = assessment.failedSources.map { it.id },
            suggestedRecoveryAction = recoveryAction
        )
    }

    suspend fun initializeDatabase() = withContext(Dispatchers.IO) {
        database.plantDao().insertPlants(CuratedKnowledgeBase.curatedPlants)
        database.chunkDao().insertChunks(CuratedKnowledgeBase.curatedDocumentChunks)
    }
}
