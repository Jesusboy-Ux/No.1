package com.example

import android.content.Context
import android.net.Uri
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.local.AppDatabase
import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.EvidenceLevel
import com.example.data.model.NotebookSource
import com.example.data.model.QueryCorpusScope
import com.example.data.model.RagOutcomeType
import com.example.data.model.ResearchMode
import com.example.data.repository.DocumentActionResult
import com.example.data.repository.PlantRepository
import com.example.data.repository.PromotionResult
import com.example.domain.DocumentChunker
import com.example.domain.DocumentIngestionEngine
import com.example.domain.EmbeddingEngine
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.pdmodel.PDPage
import com.tom_roush.pdfbox.pdmodel.PDPageContentStream
import com.tom_roush.pdfbox.pdmodel.font.PDType1Font
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@RunWith(RobolectricTestRunner::class)
class BetaDocumentRagRobolectricTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var repository: PlantRepository
    private val tempFiles = mutableListOf<File>()

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PlantRepository(database)
        runBlocking { repository.initializeDatabase() }
    }

    @After
    fun tearDown() {
        database.close()
        tempFiles.forEach { it.delete() }
        File(context.filesDir, "research_docs").deleteRecursively()
    }

    @Test
    fun `text cleaning rejoins hyphenated words and expands ligatures without inventing pages`() {
        val raw = "Phytochemi-\ncal pro\uFB01le of \uFB02avonoids in extracts.\u0007\n\nSecond paragraph."
        val cleaned = DocumentChunker.cleanExtractedText(raw)

        assertTrue(cleaned.contains("Phytochemical"))
        assertTrue(cleaned.contains("profile of flavonoids"))
        assertFalse(cleaned.contains("\u0007"))

        val chunks = DocumentChunker.chunkText(
            sourceId = "NOTE-TEST-1",
            sourceTitle = "Flavonoid Field Note",
            authorOrOrigin = "Dr. A.Mensah",
            rawText = cleaned
        )
        assertTrue(chunks.isNotEmpty())
        assertNull(chunks.first().pageStart)
        assertNull(chunks.first().formattedPageRange())
    }

    @Test
    fun `pdf ingestion extracts page numbers embeddings and answers uploaded document questions directly`() = runBlocking {
        PDFBoxResourceLoader.init(context)
        val pdfFile = File(context.cacheDir, "zanthoxylum_monograph.pdf").also { tempFiles.add(it) }
        PDDocument().use { doc ->
            val p1 = PDPage()
            doc.addPage(p1)
            PDPageContentStream(doc, p1).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 12f)
                cs.newLineAtOffset(50f, 700f)
                cs.showText("Zanthoxylum zanthoxyloides root bark contains fagaronine and pellitorine alkaloids.")
                cs.endText()
            }

            val p2 = PDPage()
            doc.addPage(p2)
            PDPageContentStream(doc, p2).use { cs ->
                cs.beginText()
                cs.setFont(PDType1Font.HELVETICA, 12f)
                cs.newLineAtOffset(50f, 700f)
                cs.showText("Clinical sickle cell management extracts reduced painful crises at 150 mg daily dosage.")
                cs.endText()
            }
            doc.save(pdfFile)
        }

        val sourceId = "DOC-PDF-001"
        val ingestedSource = DocumentIngestionEngine.ingestUri(
            context = context,
            uri = Uri.fromFile(pdfFile),
            sourceId = sourceId,
            onBatchFlush = { chunks, embeddings ->
                repository.insertChunksAndEmbeddings(chunks, embeddings)
            },
            onProgress = {}
        )
        repository.insertNotebookSourceMetadata(ingestedSource)

        assertEquals(2, ingestedSource.pageCount)
        assertTrue(ingestedSource.chunkCount >= 1)
        assertEquals(ingestedSource.chunkCount, ingestedSource.embeddingCount)
        assertTrue(File(ingestedSource.localFilePath!!).exists())

        val storedChunks = database.chunkDao().getChunksForSource(sourceId)
        assertTrue(storedChunks.all { it.pageStart != null })

        // Query in NOTEBOOK_ONLY mode
        val reply = repository.answerResearchQuestion(
            question = "What alkaloids are found in Zanthoxylum zanthoxyloides root bark and what dosage was used?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(sourceId),
            scope = QueryCorpusScope.NOTEBOOK_ONLY
        )

        assertEquals(RagOutcomeType.GROUNDED_DIRECT, reply.outcomeType)
        assertTrue(reply.retrievedChunks.isNotEmpty())
        assertTrue(reply.retrievedChunks.all { it.sourceId == sourceId })
        assertTrue(reply.text.contains("fagaronine", ignoreCase = true) || reply.text.contains("150 mg", ignoreCase = true))
        assertFalse(reply.text.contains("could not find sufficient", ignoreCase = true))
        assertTrue(reply.text.contains("p. 1") || reply.text.contains("p. 2") || reply.text.contains("pp. 1"))
    }

    @Test
    fun `promotion reuses file chunks and embeddings without duplication and survives independent removal`() = runBlocking {
        val textFile = File(context.cacheDir, "sutherlandia_notes.txt").also { tempFiles.add(it) }
        textFile.writeText(
            "Sutherlandia frutescens leaves contain L-canavanine, D-pinitol, and sutherlandioside glycosides. " +
                "Human safety evaluation over 3 months at 800 mg/day showed no clinically significant hepatotoxicity."
        )

        val sourceId = "DOC-PROMO-01"
        val source = DocumentIngestionEngine.ingestUri(
            context = context,
            uri = Uri.fromFile(textFile),
            sourceId = sourceId,
            onBatchFlush = { chunks, embeddings ->
                repository.insertChunksAndEmbeddings(chunks, embeddings)
            },
            onProgress = {}
        ).copy(authorOrOrigin = "Dr. T. Ndlovu", publicationYear = 2024)
        repository.insertNotebookSourceMetadata(source)

        val initialChunkCount = database.chunkDao().countChunksForSource(sourceId)
        val initialEmbeddingCount = database.embeddingDao().countEmbeddingsForSource(sourceId)
        assertTrue(initialChunkCount > 0)
        assertEquals(initialChunkCount, initialEmbeddingCount)

        // Promote to Personal Curated Sources
        val firstPromo = repository.promoteToPersonalCurated(sourceId)
        assertTrue(firstPromo is PromotionResult.Promoted)
        val promotedSource = (firstPromo as PromotionResult.Promoted).source
        assertTrue(promotedSource.inNotebook)
        assertTrue(promotedSource.inPersonalCurated)

        // Ensure zero duplication of chunks, embeddings, or local file
        assertEquals(initialChunkCount, database.chunkDao().countChunksForSource(sourceId))
        assertEquals(initialEmbeddingCount, database.embeddingDao().countEmbeddingsForSource(sourceId))
        assertEquals(1, database.notebookSourceDao().getAllSourcesOnce().size)

        // Duplicate promotion must be prevented
        val duplicatePromo = repository.promoteToPersonalCurated(sourceId)
        assertTrue(duplicatePromo is PromotionResult.AlreadySaved)

        // Removing from Notebook keeps underlying file/chunks/embeddings for Personal Curated
        val removeNotebookResult = repository.removeFromNotebook(sourceId)
        assertTrue(removeNotebookResult is DocumentActionResult.Success)
        assertFalse((removeNotebookResult as DocumentActionResult.Success).deletedPermanently)

        val afterNbRemove = repository.getNotebookSourceById(sourceId)!!
        assertFalse(afterNbRemove.inNotebook)
        assertTrue(afterNbRemove.inPersonalCurated)
        assertTrue(File(afterNbRemove.localFilePath!!).exists())
        assertEquals(initialChunkCount, database.chunkDao().countChunksForSource(sourceId))

        // Still retrievable in CURATED_LIBRARY scope
        val curatedReply = repository.answerResearchQuestion(
            question = "What compounds are in Sutherlandia frutescens?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(PlantRepository.CORE_CORPUS_ID),
            scope = QueryCorpusScope.CURATED_LIBRARY
        )
        assertTrue(curatedReply.retrievedChunks.any { it.sourceId == sourceId })

        // Now removing from Personal Curated (when no longer in Notebook) cleans up completely
        val removeCuratedResult = repository.removeFromPersonalCurated(sourceId)
        assertTrue(removeCuratedResult is DocumentActionResult.Success)
        assertTrue((removeCuratedResult as DocumentActionResult.Success).deletedPermanently)
        assertNull(repository.getNotebookSourceById(sourceId))
        assertEquals(0, database.chunkDao().countChunksForSource(sourceId))
        assertEquals(0, database.embeddingDao().countEmbeddingsForSource(sourceId))
        assertFalse(File(afterNbRemove.localFilePath!!).exists())
    }

    @Test
    fun `permanent deletion and core source protection and in-flight locks work as specified`() = runBlocking {
        // Core sources cannot be deleted
        val coreDelete = repository.permanentlyDeleteDocument(PlantRepository.CORE_CORPUS_ID)
        assertTrue(coreDelete is DocumentActionResult.Blocked)
        val plantDelete = repository.removeFromNotebook("PLANT-001")
        assertTrue(plantDelete is DocumentActionResult.Blocked)

        val localFile = File(context.filesDir, "research_docs/DOC-LOCK-01.txt").apply {
            parentFile?.mkdirs()
            writeText("Moringa oleifera leaf powder nutritional amino acid study in East Africa.")
        }
        val sourceId = "DOC-LOCK-01"
        val chunks = DocumentChunker.chunkText(sourceId, "Moringa East Africa Study", "M. Okafor", localFile.readText())
        repository.insertNotebookSource(
            NotebookSource(
                id = sourceId,
                title = "Moringa East Africa Study",
                authorOrOrigin = "M. Okafor",
                sourceType = "FILE_UPLOAD",
                rawContent = "Moringa oleifera leaf powder",
                chunkCount = chunks.size,
                wordCount = 12,
                formatLabel = "TXT",
                inNotebook = true,
                inPersonalCurated = true,
                localFilePath = localFile.absolutePath
            ),
            chunks
        )

        // Blocked while active in an in-flight research operation
        val blockedDelete = repository.permanentlyDeleteDocument(sourceId, inFlightSourceIds = setOf(sourceId))
        assertTrue(blockedDelete is DocumentActionResult.Blocked)
        assertNotNull(repository.getNotebookSourceById(sourceId))

        // Succeeds when idle and removes file + chunks + embeddings + row
        val permanentDelete = repository.permanentlyDeleteDocument(sourceId)
        assertTrue(permanentDelete is DocumentActionResult.Success)
        assertNull(repository.getNotebookSourceById(sourceId))
        assertEquals(0, database.chunkDao().countChunksForSource(sourceId))
        assertEquals(0, database.embeddingDao().countEmbeddingsForSource(sourceId))
        assertFalse(localFile.exists())
    }

    @Test
    fun `rag handles partial conflicting insufficient and technical failure cases accurately`() = runBlocking {
        // Case 5a: Extraction failure must NOT report insufficient scientific evidence
        val failedId = "DOC-FAIL-01"
        repository.insertNotebookSourceMetadata(
            NotebookSource(
                id = failedId,
                title = "Scanned Monograph Without OCR",
                sourceType = "FILE_UPLOAD",
                rawContent = "",
                chunkCount = 0,
                wordCount = 0,
                formatLabel = "PDF",
                inNotebook = true,
                processingStatus = DocumentProcessingStatus.FAILED_EXTRACTION.name,
                processingError = "No extractable text was found (image-only scanned PDF)."
            )
        )
        val failureReply = repository.answerResearchQuestion(
            question = "What does the scanned monograph report?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(failedId),
            scope = QueryCorpusScope.NOTEBOOK_ONLY
        )
        assertEquals(RagOutcomeType.FAILED_EXTRACTION, failureReply.outcomeType)
        assertFalse(failureReply.text.contains("Insufficient or conflicting evidence", ignoreCase = true))
        assertTrue(failureReply.text.contains("Extraction", ignoreCase = true))
        assertNotNull(failureReply.suggestedRecoveryAction)

        // Case 2: Partial evidence (covers Kigelia antimicrobial assay, lacks pediatric renal dosing)
        val partialId = "DOC-PARTIAL-01"
        val partialChunks = DocumentChunker.chunkText(
            sourceId = partialId,
            sourceTitle = "Kigelia africana Assay",
            authorOrOrigin = "Dr. J. Banda",
            rawText = "Kigelia africana fruit extracts showed significant antimicrobial inhibition against Staphylococcus aureus with MIC of 0.5 mg/mL."
        )
        repository.insertNotebookSource(
            NotebookSource(
                id = partialId,
                title = "Kigelia africana Assay",
                authorOrOrigin = "Dr. J. Banda",
                sourceType = "PASTED_NOTE",
                rawContent = "Kigelia africana antimicrobial",
                chunkCount = partialChunks.size,
                wordCount = 18,
                inNotebook = true
            ),
            partialChunks
        )
        val partialReply = repository.answerResearchQuestion(
            question = "Does Kigelia africana inhibit Staphylococcus aureus and what is the pediatric renal toxicity?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(partialId),
            scope = QueryCorpusScope.NOTEBOOK_ONLY
        )
        assertEquals(RagOutcomeType.PARTIAL_EVIDENCE, partialReply.outcomeType)
        assertTrue(partialReply.text.contains("Staphylococcus", ignoreCase = true))
        assertTrue(partialReply.text.contains("Do Not Establish", ignoreCase = true))

        // Case 3: Conflicting evidence across two uploaded sources
        val srcA = "DOC-CONFLICT-A"
        val srcB = "DOC-CONFLICT-B"
        val chunksA = listOf(
            DocumentChunk(
                id = "${srcA}_1",
                plantId = srcA,
                plantScientificName = "Hypoxis hemerocallidea",
                sourceId = srcA,
                sourceTitle = "Trial Alpha 2022",
                authors = "Author A",
                year = 2022,
                citation = "Author A (2022)",
                section = "Clinical Findings",
                text = "Hypoxis hemerocallidea extract produced significant improvement in urinary symptom scores and was superior to placebo.",
                evidenceTier = EvidenceLevel.HUMAN_RESEARCH_AVAILABLE,
                keywords = "hypoxis, urinary, clinical",
                pageStart = 4,
                pageEnd = 4
            )
        )
        val chunksB = listOf(
            DocumentChunk(
                id = "${srcB}_1",
                plantId = srcB,
                plantScientificName = "Hypoxis hemerocallidea",
                sourceId = srcB,
                sourceTitle = "Trial Beta 2024",
                authors = "Author B",
                year = 2024,
                citation = "Author B (2024)",
                section = "Clinical Findings",
                text = "A multicenter randomized study of Hypoxis hemerocallidea found no significant difference and failed to demonstrate efficacy over placebo.",
                evidenceTier = EvidenceLevel.HUMAN_RESEARCH_AVAILABLE,
                keywords = "hypoxis, randomized, placebo",
                pageStart = 9,
                pageEnd = 9
            )
        )
        repository.insertNotebookSource(
            NotebookSource(id = srcA, title = "Trial Alpha 2022", rawContent = "", chunkCount = 1, wordCount = 18, inNotebook = true),
            chunksA
        )
        repository.insertNotebookSource(
            NotebookSource(id = srcB, title = "Trial Beta 2024", rawContent = "", chunkCount = 1, wordCount = 20, inNotebook = true),
            chunksB
        )
        val conflictReply = repository.answerResearchQuestion(
            question = "Is Hypoxis hemerocallidea effective in urinary clinical trials?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(srcA, srcB),
            scope = QueryCorpusScope.NOTEBOOK_ONLY
        )
        assertEquals(RagOutcomeType.CONFLICTING_EVIDENCE, conflictReply.outcomeType)
        assertTrue(conflictReply.text.contains("Conflicting Evidence", ignoreCase = true))
        assertTrue(conflictReply.text.contains("Trial Alpha 2022"))
        assertTrue(conflictReply.text.contains("Trial Beta 2024"))

        // Case 4: Unrelated query returns INSUFFICIENT_EVIDENCE
        val insufficientReply = repository.answerResearchQuestion(
            question = "What is the melting point of titanium alloy in jet turbines?",
            mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
            activeSourceIds = setOf(partialId),
            scope = QueryCorpusScope.NOTEBOOK_ONLY
        )
        assertEquals(RagOutcomeType.INSUFFICIENT_EVIDENCE, insufficientReply.outcomeType)
        assertTrue(insufficientReply.retrievedChunks.isEmpty())
    }

    @Test
    fun `interrupted ingestion recovery cleans partial chunks and marks source retryable`() = runBlocking {
        val stuckId = "DOC-STUCK-01"
        val partialChunk = DocumentChunker.chunkText(stuckId, "Interrupted Paper", "Author", "Partial text before crash.")
        repository.insertNotebookSourceMetadata(
            NotebookSource(
                id = stuckId,
                title = "Interrupted Paper",
                rawContent = "Partial",
                chunkCount = 0,
                wordCount = 4,
                processingStatus = DocumentProcessingStatus.EMBEDDING.name
            )
        )
        repository.insertChunksAndEmbeddings(partialChunk, partialChunk.map { EmbeddingEngine.buildEmbedding(it) })

        val recovered = repository.recoverInterruptedIngestions()
        assertEquals(1, recovered)

        val updated = repository.getNotebookSourceById(stuckId)!!
        assertEquals(DocumentProcessingStatus.FAILED_INDEXING, updated.statusEnum())
        assertEquals(0, database.chunkDao().countChunksForSource(stuckId))
        assertEquals(0, database.embeddingDao().countEmbeddingsForSource(stuckId))
    }

    @Test
    fun `database persistence across restart retains personal curated sources and embeddings`() = runBlocking {
        val dbName = "green_ai_restart_test_${System.currentTimeMillis()}.db"
        val db1 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val repo1 = PlantRepository(db1)
            val srcId = "DOC-PERSIST-01"
            val chunks = DocumentChunker.chunkText(
                sourceId = srcId,
                sourceTitle = "Persisted Monograph",
                authorOrOrigin = "K. Mensah",
                rawText = "Prunus africana bark phytosterols show anti-inflammatory activity in benign prostatic hyperplasia."
            )
            repo1.insertNotebookSource(
                NotebookSource(
                    id = srcId,
                    title = "Persisted Monograph",
                    authorOrOrigin = "K. Mensah",
                    rawContent = "Prunus africana bark",
                    chunkCount = chunks.size,
                    wordCount = 12,
                    inNotebook = true
                ),
                chunks
            )
            repo1.promoteToPersonalCurated(srcId)
        } finally {
            db1.close()
        }

        // Reopen DB on fresh PlantRepository instance (simulating app restart)
        val db2 = Room.databaseBuilder(context, AppDatabase::class.java, dbName)
            .allowMainThreadQueries()
            .build()
        try {
            val repo2 = PlantRepository(db2)
            val persisted = repo2.getNotebookSourceById("DOC-PERSIST-01")
            assertNotNull(persisted)
            assertTrue(persisted!!.inPersonalCurated)
            assertTrue(persisted.embeddingCount > 0)

            val reply = repo2.answerResearchQuestion(
                question = "What activity does Prunus africana bark show?",
                mode = ResearchMode.LOCAL_NOTEBOOK_RAG,
                activeSourceIds = setOf(PlantRepository.CORE_CORPUS_ID),
                scope = QueryCorpusScope.CURATED_LIBRARY
            )
            assertEquals(RagOutcomeType.GROUNDED_DIRECT, reply.outcomeType)
            assertTrue(reply.retrievedChunks.any { it.sourceId == "DOC-PERSIST-01" })
        } finally {
            db2.close()
            context.deleteDatabase(dbName)
        }
    }
}
