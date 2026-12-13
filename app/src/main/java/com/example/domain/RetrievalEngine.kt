package com.example.domain

import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.EvidenceLevel
import com.example.data.model.NotebookSource
import com.example.data.model.RagOutcomeType
import java.util.Locale

data class ScoredChunk(
    val chunk: DocumentChunk,
    val combinedScore: Double,
    val semanticSimilarity: Double,
    val lexicalScore: Double,
    val matchedTokens: Set<String>
)

data class RetrievalAssessment(
    val retrievedChunks: List<DocumentChunk>,
    val scoredChunks: List<ScoredChunk>,
    val outcomeType: RagOutcomeType,
    val evidenceLevel: EvidenceLevel,
    val safetyWarning: String?,
    val partialMissingTopics: List<String> = emptyList(),
    val conflictSummary: String? = null,
    val failedSources: List<NotebookSource> = emptyList(),
    val recoveryHint: String? = null
)

class RetrievalEngine {

    private val stopWords = setOf(
        "a", "an", "the", "is", "are", "was", "were", "in", "on", "at", "to", "for",
        "of", "with", "by", "about", "what", "which", "who", "whom", "where", "when",
        "why", "how", "can", "could", "should", "would", "may", "might", "do", "does",
        "did", "and", "or", "it", "its", "this", "that", "these", "those", "there",
        "be", "been", "being", "tell", "me", "any", "some", "all", "have", "has", "had",
        "use", "used", "using", "from", "into", "than", "then", "also", "more", "most",
        "explain", "describe", "please", "give", "show", "find", "list"
    )

    private val queryMetaWords = setOf(
        "document", "documents", "paper", "papers", "pdf", "file", "files", "note", "notes",
        "source", "sources", "article", "study", "studies", "uploaded", "notebook", "curated",
        "say", "says", "said", "mention", "mentions", "state", "states", "according"
    )

    private val overviewTriggerPhrases = listOf(
        "summarize", "summary", "overview", "main finding", "key finding", "key point",
        "key takeaway", "abstract", "what is this", "what does the document",
        "what does this paper", "what is in", "tell me about the uploaded", "conclusion"
    )

    fun retrievePassages(
        query: String,
        allChunks: List<DocumentChunk>,
        maxResults: Int = 4
    ): List<DocumentChunk> {
        val cleanQuery = query.lowercase(Locale.ROOT)
        val rawTokens = cleanQuery
            .split(Regex("[^a-zA-Z0-9]+"))
            .filter { it.length > 2 && !stopWords.contains(it) }

        val queryTokens = rawTokens.filter { !queryMetaWords.contains(it) }.ifEmpty { rawTokens }
        if (queryTokens.isEmpty()) return emptyList()

        val queryVec = EmbeddingEngine.embedText(query)

        val scoredChunks = allChunks.map { chunk ->
            val lexical = calculateRelevanceScore(queryTokens, cleanQuery, chunk)
            val chunkVec = EmbeddingEngine.embedText(
                text = chunk.text,
                title = "${chunk.sourceTitle} ${chunk.plantScientificName} ${chunk.section}",
                keywords = chunk.keywords
            )
            val semantic = EmbeddingEngine.cosineSimilarity(queryVec, chunkVec)
            val matched = findMatchedTokens(queryTokens, chunk)
            val combined = lexical + (semantic * 6.0)
            ScoredChunk(chunk, combined, semantic, lexical, matched)
        }

        return scoredChunks
            .filter { item ->
                // Require genuine lexical overlap or strong multi-feature botanical match
                (item.lexicalScore >= 3.5 && item.matchedTokens.isNotEmpty()) ||
                    (item.lexicalScore >= 2.0 && item.semanticSimilarity >= 0.25)
            }
            .sortedByDescending { it.combinedScore }
            .take(maxResults)
            .map { it.chunk }
    }

    fun retrieveHybrid(
        query: String,
        candidateChunks: List<DocumentChunk>,
        embeddingsByChunkId: Map<String, FloatArray>,
        selectedSources: List<NotebookSource>,
        includeCoreCorpus: Boolean,
        maxResults: Int = 6
    ): RetrievalAssessment {
        val failedSources = selectedSources.filter { it.hasFailed() }
        val processingSources = selectedSources.filter { it.isProcessing() }

        // Case 5a: Selected documents have failures and no chunks are usable yet
        if (candidateChunks.isEmpty()) {
            if (failedSources.isNotEmpty()) {
                val primaryFailure = failedSources.first()
                val outcome = when (primaryFailure.statusEnum()) {
                    DocumentProcessingStatus.FAILED_EXTRACTION -> RagOutcomeType.FAILED_EXTRACTION
                    DocumentProcessingStatus.FAILED_EMBEDDING -> RagOutcomeType.FAILED_EMBEDDING
                    DocumentProcessingStatus.FAILED_INDEXING -> RagOutcomeType.FAILED_INDEXING
                    else -> RagOutcomeType.FAILED_RETRIEVAL
                }
                val detail = primaryFailure.processingError
                    ?: "Document '${primaryFailure.title}' failed during ${primaryFailure.statusEnum().label.lowercase(Locale.ROOT)}."
                return RetrievalAssessment(
                    retrievedChunks = emptyList(),
                    scoredChunks = emptyList(),
                    outcomeType = outcome,
                    evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                    safetyWarning = null,
                    failedSources = failedSources,
                    recoveryHint = "$detail Open Manage Sources to retry indexing or re-upload a readable file."
                )
            }

            if (processingSources.isNotEmpty()) {
                val names = processingSources.joinToString(", ") { it.title }
                return RetrievalAssessment(
                    retrievedChunks = emptyList(),
                    scoredChunks = emptyList(),
                    outcomeType = RagOutcomeType.FAILED_INDEXING,
                    evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                    safetyWarning = null,
                    failedSources = processingSources,
                    recoveryHint = "Document(s) still processing ($names). Wait for indexing to finish, then run your query again."
                )
            }

            if (!includeCoreCorpus && selectedSources.isEmpty()) {
                return RetrievalAssessment(
                    retrievedChunks = emptyList(),
                    scoredChunks = emptyList(),
                    outcomeType = RagOutcomeType.FAILED_RETRIEVAL,
                    evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                    safetyWarning = null,
                    recoveryHint = "No sources are currently enabled for this scope. Select at least one document in Manage Sources or switch scope to All Sources."
                )
            }

            return RetrievalAssessment(
                retrievedChunks = emptyList(),
                scoredChunks = emptyList(),
                outcomeType = RagOutcomeType.FAILED_RETRIEVAL,
                evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                safetyWarning = null,
                recoveryHint = "No indexed passages could be loaded from the selected sources. Open Manage Sources to verify document indexing or retry."
            )
        }

        val cleanQuery = query.lowercase(Locale.ROOT)
        val rawTokens = EmbeddingEngine.tokenizeNormalized(cleanQuery)
        val contentTokens = rawTokens.filter { !queryMetaWords.contains(it) }
        val effectiveTokens = contentTokens.ifEmpty { rawTokens }
        val isOverviewQuery = overviewTriggerPhrases.any { cleanQuery.contains(it) }

        val queryVec = EmbeddingEngine.embedText(query)

        val scored = candidateChunks.map { chunk ->
            val chunkVec = embeddingsByChunkId[chunk.id] ?: EmbeddingEngine.embedText(
                text = chunk.text,
                title = "${chunk.sourceTitle} ${chunk.plantScientificName} ${chunk.section}",
                keywords = chunk.keywords
            )
            val semantic = EmbeddingEngine.cosineSimilarity(queryVec, chunkVec)
            val lexical = calculateRelevanceScore(effectiveTokens, cleanQuery, chunk)
            val matched = findMatchedTokens(effectiveTokens, chunk)

            // Slight structural priority when summarizing uploaded docs
            val overviewBoost = if (isOverviewQuery && !chunk.isCoreSource()) {
                when {
                    chunk.section.contains("Abstract", ignoreCase = true) -> 4.0
                    chunk.section.contains("Conclusion", ignoreCase = true) -> 3.5
                    chunk.section.contains("Results", ignoreCase = true) -> 2.5
                    chunk.pageStart == 1 -> 2.0
                    else -> 1.0
                }
            } else 0.0

            val combined = lexical + (semantic * 8.0) + overviewBoost
            ScoredChunk(
                chunk = chunk,
                combinedScore = combined,
                semanticSimilarity = semantic,
                lexicalScore = lexical,
                matchedTokens = matched
            )
        }

        val filteredScored = if (isOverviewQuery && selectedSources.isNotEmpty()) {
            // For explicit overview/summary queries when user documents are active, prioritize user docs + strong matches
            val userDocMatches = scored
                .filter { !it.chunk.isCoreSource() || it.combinedScore >= 5.0 }
                .sortedByDescending { it.combinedScore }
                .take(maxResults)
            if (userDocMatches.isNotEmpty()) userDocMatches else scored.sortedByDescending { it.combinedScore }.take(maxResults)
        } else {
            scored
                .filter { item ->
                    when {
                        // Direct token or stem overlap + decent lexical/semantic signal
                        item.matchedTokens.isNotEmpty() && (item.lexicalScore >= 1.5 || item.semanticSimilarity >= 0.16) -> true
                        // Strong conceptual/semantic vector similarity (e.g., "side effects" -> "toxicity", "dosage" -> "mg/kg")
                        item.semanticSimilarity >= 0.27 && !item.chunk.isCoreSource() -> true
                        item.semanticSimilarity >= 0.34 -> true
                        else -> false
                    }
                }
                .sortedByDescending { it.combinedScore }
                .take(maxResults)
        }

        // Deduplicate nearly identical overlapping chunks while preserving best-ranked pages
        val retrieved = filteredScored.map { it.chunk }

        if (retrieved.isEmpty()) {
            if (failedSources.isNotEmpty() && selectedSources.all { it.hasFailed() }) {
                val primaryFailure = failedSources.first()
                val outcome = when (primaryFailure.statusEnum()) {
                    DocumentProcessingStatus.FAILED_EXTRACTION -> RagOutcomeType.FAILED_EXTRACTION
                    DocumentProcessingStatus.FAILED_EMBEDDING -> RagOutcomeType.FAILED_EMBEDDING
                    DocumentProcessingStatus.FAILED_INDEXING -> RagOutcomeType.FAILED_INDEXING
                    else -> RagOutcomeType.FAILED_RETRIEVAL
                }
                return RetrievalAssessment(
                    retrievedChunks = emptyList(),
                    scoredChunks = emptyList(),
                    outcomeType = outcome,
                    evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                    safetyWarning = null,
                    failedSources = failedSources,
                    recoveryHint = primaryFailure.processingError
                        ?: "Failed to process '${primaryFailure.title}'. Retry indexing from Manage Sources."
                )
            }
            return RetrievalAssessment(
                retrievedChunks = emptyList(),
                scoredChunks = emptyList(),
                outcomeType = RagOutcomeType.INSUFFICIENT_EVIDENCE,
                evidenceLevel = EvidenceLevel.INSUFFICIENT_OR_CONFLICTING,
                safetyWarning = null,
                failedSources = failedSources
            )
        }

        val conflictSummary = detectConflict(retrieved)
        val missingTopics = detectMissingQueryTopics(contentTokens, filteredScored)
        val evidenceStatus = determineEvidenceStatus(retrieved, hasConflict = conflictSummary != null)
        val safetyWarning = extractSafetyWarning(retrieved)

        val outcomeType = when {
            conflictSummary != null -> RagOutcomeType.CONFLICTING_EVIDENCE
            missingTopics.isNotEmpty() && !isOverviewQuery -> RagOutcomeType.PARTIAL_EVIDENCE
            else -> RagOutcomeType.GROUNDED_DIRECT
        }

        return RetrievalAssessment(
            retrievedChunks = retrieved,
            scoredChunks = filteredScored,
            outcomeType = outcomeType,
            evidenceLevel = evidenceStatus,
            safetyWarning = safetyWarning,
            partialMissingTopics = missingTopics,
            conflictSummary = conflictSummary,
            failedSources = failedSources
        )
    }

    private fun findMatchedTokens(queryTokens: List<String>, chunk: DocumentChunk): Set<String> {
        if (queryTokens.isEmpty()) return emptySet()
        val haystack = "${chunk.text} ${chunk.keywords} ${chunk.sourceTitle} ${chunk.plantScientificName} ${chunk.section} ${chunk.authors}"
            .lowercase(Locale.ROOT)
        val docStems = EmbeddingEngine.tokenizeNormalized(haystack)
            .map { EmbeddingEngine.stemToken(it) }
            .toHashSet()

        val matched = mutableSetOf<String>()
        for (token in queryTokens) {
            val stem = EmbeddingEngine.stemToken(token)
            if (haystack.contains(token) || docStems.contains(stem) || (stem.length >= 4 && haystack.contains(stem))) {
                matched.add(token)
            }
        }
        return matched
    }

    private fun calculateRelevanceScore(
        queryTokens: List<String>,
        fullQuery: String,
        chunk: DocumentChunk
    ): Double {
        var score = 0.0

        val chunkTextLower = chunk.text.lowercase(Locale.ROOT)
        val keywordsLower = chunk.keywords.lowercase(Locale.ROOT)
        val plantNameLower = chunk.plantScientificName.lowercase(Locale.ROOT)
        val sectionLower = chunk.section.lowercase(Locale.ROOT)
        val titleLower = chunk.sourceTitle.lowercase(Locale.ROOT)
        val authorsLower = chunk.authors.lowercase(Locale.ROOT)

        // 1. Plant / document title matching
        val plantTokens = plantNameLower.split(Regex("[^a-z0-9]+")).filter { it.length > 3 }
        for (pt in plantTokens) {
            if (fullQuery.contains(pt)) {
                score += 6.5
            }
        }

        if (fullQuery.contains("wormwood") || fullQuery.contains("umhlonyane") || fullQuery.contains("lengana")) {
            if (chunk.plantId == "PLANT-001" || chunkTextLower.contains("artemisia")) score += 10.0
        }
        if (fullQuery.contains("moringa") || fullQuery.contains("zogale") || fullQuery.contains("drumstick")) {
            if (chunk.plantId == "PLANT-002" || chunkTextLower.contains("moringa")) score += 10.0
        }
        if (fullQuery.contains("bitter leaf") || fullQuery.contains("ewuro") || fullQuery.contains("onugbu") || fullQuery.contains("shuwaka") || fullQuery.contains("vernonia")) {
            if (chunk.plantId == "PLANT-003" || chunkTextLower.contains("vernonia")) score += 10.0
        }
        if (fullQuery.contains("devil's claw") || fullQuery.contains("devils claw") || fullQuery.contains("sengaparile") || fullQuery.contains("duiwelsklou") || fullQuery.contains("harpagophytum")) {
            if (chunk.plantId == "PLANT-004" || chunkTextLower.contains("harpagophytum")) score += 10.0
        }
        if (fullQuery.contains("periwinkle") || fullQuery.contains("catharanthus") || fullQuery.contains("vinca") || fullQuery.contains("vinblastine") || fullQuery.contains("vincristine")) {
            if (chunk.plantId == "PLANT-005" || chunkTextLower.contains("catharanthus")) score += 10.0
        }

        // 2. Intent & section boosting
        val isSafetyQuery = fullQuery.contains("safe") || fullQuery.contains("danger") ||
            fullQuery.contains("toxic") || fullQuery.contains("pregnant") || fullQuery.contains("pregnancy") ||
            fullQuery.contains("child") || fullQuery.contains("adverse") || fullQuery.contains("contraindicat") ||
            fullQuery.contains("poison") || fullQuery.contains("abortion")

        if (isSafetyQuery && (sectionLower.contains("safe") || sectionLower.contains("toxici") || chunkTextLower.contains("contraindicated") || chunkTextLower.contains("warning") || chunkTextLower.contains("adverse") || chunkTextLower.contains("toxicity"))) {
            score += 9.0
        }

        val isPhytochemQuery = fullQuery.contains("phytochem") || fullQuery.contains("compound") ||
            fullQuery.contains("chemical") || fullQuery.contains("alkaloid") || fullQuery.contains("flavonoid") ||
            fullQuery.contains("active ingredient") || fullQuery.contains("isolate")

        if (isPhytochemQuery && (sectionLower.contains("phytochem") || chunkTextLower.contains("alkaloid") || chunkTextLower.contains("flavonoid") || chunkTextLower.contains("terpen"))) {
            score += 7.0
        }

        val isTraditionalQuery = fullQuery.contains("tradition") || fullQuery.contains("folk") ||
            fullQuery.contains("prepare") || fullQuery.contains("steam") || fullQuery.contains("boil") ||
            fullQuery.contains("tea") || fullQuery.contains("soup") || fullQuery.contains("indigenous")

        if (isTraditionalQuery && (sectionLower.contains("tradition") || chunkTextLower.contains("decoction") || chunkTextLower.contains("infusion"))) {
            score += 6.0
        }

        val isClinicalQuery = fullQuery.contains("clinical") || fullQuery.contains("trial") ||
            fullQuery.contains("human") || fullQuery.contains("cochrane") || fullQuery.contains("evidence") ||
            fullQuery.contains("proven") || fullQuery.contains("osteoarthritis") || fullQuery.contains("malaria") ||
            fullQuery.contains("dosage") || fullQuery.contains("dose")

        if (isClinicalQuery && (sectionLower.contains("clinical") || sectionLower.contains("pharmacology") || chunkTextLower.contains("clinical") || chunkTextLower.contains("randomized") || chunkTextLower.contains("patient"))) {
            score += 6.0
        }

        // 3. Token, stem, and exact-phrase matching
        val chunkStems = EmbeddingEngine.tokenizeNormalized(chunkTextLower)
            .map { EmbeddingEngine.stemToken(it) }
            .toHashSet()

        for (token in queryTokens) {
            val stem = EmbeddingEngine.stemToken(token)
            if (keywordsLower.contains(token)) score += 3.0
            if (titleLower.contains(token) || authorsLower.contains(token)) score += 2.5
            if (chunkTextLower.contains(token)) {
                score += 2.2
            } else if (chunkStems.contains(stem) || (stem.length >= 4 && chunkTextLower.contains(stem))) {
                score += 1.6
            }
        }

        // Adjacent 2-word phrase bonus
        for (i in 0 until queryTokens.size - 1) {
            val phrase = "${queryTokens[i]} ${queryTokens[i + 1]}"
            if (chunkTextLower.contains(phrase)) {
                score += 3.5
            }
        }

        return score
    }

    private fun detectConflict(chunks: List<DocumentChunk>): String? {
        if (chunks.size < 2) return null

        val positiveMarkers = listOf(
            "significant improvement", "significantly reduced", "clinically effective",
            "superior to placebo", "well tolerated", "safe at therapeutic", "demonstrated efficacy",
            "effective treatment", "positive outcome"
        )
        val negativeOrMixedMarkers = listOf(
            "no significant difference", "failed to demonstrate", "not superior to placebo",
            "inconclusive", "conflicting evidence", "mixed results", "contradicts",
            "contrary to", "no clinical efficacy", "failed in human trials", "hepatotoxic",
            "contraindicated", "severe toxicity"
        )

        val positiveSources = mutableSetOf<String>()
        val negativeSources = mutableSetOf<String>()

        for (chunk in chunks) {
            val lower = chunk.text.lowercase(Locale.ROOT)
            val hasPos = positiveMarkers.any { lower.contains(it) }
            val hasNeg = negativeOrMixedMarkers.any { lower.contains(it) }
            if (hasPos) positiveSources.add(chunk.sourceTitle)
            if (hasNeg) negativeSources.add(chunk.sourceTitle)
        }

        val distinctConflictSources = (positiveSources + negativeSources).distinct()
        return if (positiveSources.isNotEmpty() && negativeSources.isNotEmpty() && distinctConflictSources.size >= 2) {
            "Sources report differing findings across ${distinctConflictSources.joinToString(" vs. ")}."
        } else if (chunks.any {
                val lower = it.text.lowercase(Locale.ROOT)
                lower.contains("conflicting findings") || lower.contains("contradictory results") || lower.contains("disagreement")
            }
        ) {
            "The retrieved literature explicitly documents conflicting results across studies."
        } else {
            null
        }
    }

    private fun detectMissingQueryTopics(
        contentTokens: List<String>,
        scored: List<ScoredChunk>
    ): List<String> {
        // Only flag partial evidence when a multi-part question has specific domain terms not found in any retrieved chunk
        if (contentTokens.size < 3 || scored.isEmpty()) return emptyList()
        val genericQuestionTerms = setOf(
            "study", "studies", "effect", "effects", "result", "results", "finding", "findings",
            "information", "details", "evidence", "research", "benefit", "benefits", "property",
            "properties", "active", "level", "compare", "comparison", "difference",
            "found", "find", "contain", "contains", "contained", "include", "includes", "including",
            "report", "reports", "reported", "mention", "mentioned", "describe", "described",
            "show", "shows", "shown", "demonstrate", "demonstrated", "indicate", "indicated",
            "related", "associated", "present", "occur", "occurs", "available", "known", "main", "key"
        )
        val allMatchedStems = scored.flatMap { s ->
            s.matchedTokens.map { EmbeddingEngine.stemToken(it) }
        }.toHashSet()
        val combinedText = scored.joinToString(" ") {
            "${it.chunk.text} ${it.chunk.keywords} ${it.chunk.sourceTitle}".lowercase(Locale.ROOT)
        }

        val missing = mutableListOf<String>()
        for (token in contentTokens.distinct()) {
            if (token.length < 4 || genericQuestionTerms.contains(token)) continue
            val stem = EmbeddingEngine.stemToken(token)
            val covered = allMatchedStems.contains(stem) ||
                combinedText.contains(token) ||
                (stem.length >= 4 && combinedText.contains(stem))
            if (!covered) {
                missing.add(token)
            }
        }
        // Only treat as partial if at least one topic matched AND <= half or clear sub-topic is missing
        return if (missing.isNotEmpty() && missing.size < contentTokens.size) {
            missing.take(3)
        } else {
            emptyList()
        }
    }

    fun determineEvidenceStatus(
        retrievedChunks: List<DocumentChunk>,
        hasConflict: Boolean = false
    ): EvidenceLevel {
        if (retrievedChunks.isEmpty() || hasConflict) return EvidenceLevel.INSUFFICIENT_OR_CONFLICTING

        val hasHuman = retrievedChunks.any { it.evidenceTier == EvidenceLevel.HUMAN_RESEARCH_AVAILABLE }
        val hasAnimal = retrievedChunks.any { it.evidenceTier == EvidenceLevel.ANIMAL_RESEARCH }
        val hasLab = retrievedChunks.any { it.evidenceTier == EvidenceLevel.LABORATORY_EVIDENCE }
        val hasTraditional = retrievedChunks.any { it.evidenceTier == EvidenceLevel.TRADITIONAL_USE_REPORTED }

        return when {
            hasHuman -> EvidenceLevel.HUMAN_RESEARCH_AVAILABLE
            hasAnimal -> EvidenceLevel.ANIMAL_RESEARCH
            hasLab -> EvidenceLevel.LABORATORY_EVIDENCE
            hasTraditional -> EvidenceLevel.TRADITIONAL_USE_REPORTED
            else -> EvidenceLevel.INSUFFICIENT_OR_CONFLICTING
        }
    }

    fun extractSafetyWarning(retrievedChunks: List<DocumentChunk>): String? {
        val safetyChunk = retrievedChunks.firstOrNull {
            it.section.contains("Safety", ignoreCase = true) ||
                it.section.contains("Toxicity", ignoreCase = true) ||
                it.text.contains("WARNING", ignoreCase = true) ||
                it.text.contains("CONTRAINDICATED", ignoreCase = true)
        } ?: return null

        val text = safetyChunk.text
        return when {
            text.contains("CONTRAINDICATED IN PREGNANCY", ignoreCase = true) ->
                "CRITICAL WARNING: Strictly contraindicated during pregnancy. Documented oxytocic or abortifacient actions."
            text.contains("MUST NEVER BE CONSUMED", ignoreCase = true) ->
                "LETHAL TOXICITY WARNING: Severe cytotoxin. Ingestion of raw plant material causes bone marrow aplasia and neurotoxicity."
            text.contains("thujone", ignoreCase = true) ->
                "CAUTION: Contains neurotoxic thujone; contraindicated in pregnancy and seizure disorders."
            text.contains("stomach ulcer", ignoreCase = true) || text.contains("peptic ulcer", ignoreCase = true) ->
                "CONTRAINDICATION: Bitter iridoids stimulate gastric acid; avoid in active peptic ulcer disease."
            else -> "SAFETY ALERT: Review detailed contraindications documented in the cited source before clinical application."
        }
    }
}
