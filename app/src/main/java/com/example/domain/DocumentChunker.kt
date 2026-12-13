package com.example.domain

import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentEmbedding
import com.example.data.model.EvidenceLevel
import java.util.Calendar
import java.util.Locale

object DocumentChunker {

    const val DEFAULT_WORDS_PER_CHUNK = 180
    const val DEFAULT_BATCH_FLUSH_SIZE = 250
    const val MAX_PREVIEW_CHARS = 1500

    private val stopWords = setOf(
        "a", "an", "the", "is", "are", "was", "were", "in", "on", "at", "to", "for",
        "of", "with", "by", "about", "what", "which", "how", "can", "could", "should",
        "do", "does", "did", "and", "or", "it", "this", "that", "there", "be", "been",
        "tell", "me", "any", "some", "all", "have", "has", "had", "use", "used", "from"
    )

    private val hyphenLineBreakRegex = Regex("""([A-Za-z]{2,})-\r?\n([a-z]{2,})""")
    private val multiSpaceRegex = Regex("""[ \t\u00A0]+""")
    private val excessNewlinesRegex = Regex("""(\r?\n){3,}""")

    /**
     * Cleans PDF/document extracted text: expands typographic ligatures, rejoins words split
     * by end-of-line hyphens, strips control characters, and normalizes spacing without losing
     * paragraph structure.
     */
    fun cleanExtractedText(raw: String): String {
        if (raw.isEmpty()) return ""
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            when (ch) {
                '\uFB00' -> sb.append("ff")
                '\uFB01' -> sb.append("fi")
                '\uFB02' -> sb.append("fl")
                '\uFB03' -> sb.append("ffi")
                '\uFB04' -> sb.append("ffl")
                '\u2018', '\u2019' -> sb.append('\'')
                '\u201C', '\u201D' -> sb.append('"')
                '\u2013', '\u2014' -> sb.append('-')
                '\r' -> Unit
                '\n', '\t' -> sb.append(ch)
                else -> {
                    if (ch >= ' ' && !Character.isISOControl(ch)) {
                        sb.append(ch)
                    } else if (ch == '\u000C') {
                        sb.append('\n')
                    }
                }
            }
        }
        val dehyphenated = hyphenLineBreakRegex.replace(sb.toString()) { match ->
            "${match.groupValues[1]}${match.groupValues[2]}"
        }
        val normalizedSpaces = multiSpaceRegex.replace(dehyphenated, " ")
        return excessNewlinesRegex.replace(normalizedSpaces, "\n\n").trim()
    }

    fun chunkText(
        sourceId: String,
        sourceTitle: String,
        authorOrOrigin: String,
        rawText: String,
        targetWordsPerChunk: Int = DEFAULT_WORDS_PER_CHUNK,
        publicationYear: Int? = null
    ): List<DocumentChunk> {
        val cleanText = cleanExtractedText(rawText)
        if (cleanText.isBlank()) return emptyList()

        val paragraphs = cleanText.split(Regex("(\r?\n){2,}"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        val chunkTexts = mutableListOf<String>()
        val currentChunkWords = mutableListOf<String>()

        for (paragraph in paragraphs) {
            val wordsInPara = paragraph.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (currentChunkWords.size + wordsInPara.size <= targetWordsPerChunk * 1.4) {
                currentChunkWords.addAll(wordsInPara)
            } else {
                if (currentChunkWords.isNotEmpty()) {
                    chunkTexts.add(currentChunkWords.joinToString(" "))
                    currentChunkWords.clear()
                }
                if (wordsInPara.size > targetWordsPerChunk * 1.5) {
                    var start = 0
                    while (start < wordsInPara.size) {
                        val end = (start + targetWordsPerChunk).coerceAtMost(wordsInPara.size)
                        chunkTexts.add(wordsInPara.subList(start, end).joinToString(" "))
                        start += (targetWordsPerChunk * 0.85).toInt()
                    }
                } else {
                    currentChunkWords.addAll(wordsInPara)
                }
            }
        }

        if (currentChunkWords.isNotEmpty()) {
            chunkTexts.add(currentChunkWords.joinToString(" "))
        }

        val resolvedYear = publicationYear ?: Calendar.getInstance().get(Calendar.YEAR)

        return chunkTexts.mapIndexed { index, text ->
            buildChunk(
                sourceId = sourceId,
                sourceTitle = sourceTitle,
                authorOrOrigin = authorOrOrigin,
                chunkIndex = index + 1,
                text = text,
                year = resolvedYear,
                pageStart = null,
                pageEnd = null
            )
        }
    }

    /**
     * Streaming incremental chunker designed for large documents (up to 100 MB).
     * Tracks PDF page numbers per token across sliding windows and flushes completed
     * chunk batches directly to storage without retaining the full document in RAM.
     */
    class StreamingChunkAccumulator(
        private val sourceId: String,
        private val sourceTitle: String,
        private val authorOrOrigin: String,
        private val publicationYear: Int? = null,
        private val targetWordsPerChunk: Int = DEFAULT_WORDS_PER_CHUNK,
        private val batchFlushSize: Int = DEFAULT_BATCH_FLUSH_SIZE,
        private val onBatchReady: suspend (List<DocumentChunk>) -> Unit = {},
        private val onBatchWithEmbeddingsReady: (suspend (List<DocumentChunk>, List<DocumentEmbedding>) -> Unit)? = null
    ) {
        private val currentWords = ArrayList<String>(targetWordsPerChunk + 32)
        private val currentWordPages = ArrayList<Int?>(targetWordsPerChunk + 32)
        private val pendingBatch = ArrayList<DocumentChunk>(batchFlushSize)
        private val previewBuilder = StringBuilder(MAX_PREVIEW_CHARS)
        private val wordTokenBuilder = StringBuilder(64)
        private val resolvedYear = publicationYear ?: Calendar.getInstance().get(Calendar.YEAR)
        private val overlapWordsCount = (targetWordsPerChunk * 0.15).toInt().coerceAtLeast(15)

        var totalWords: Int = 0
            private set

        var totalChunks: Int = 0
            private set

        var totalEmbeddings: Int = 0
            private set

        fun getPreviewExcerpt(): String = previewBuilder.toString().trim()

        suspend fun appendText(text: String) {
            appendPageText(text, pageNumber = null)
        }

        suspend fun appendPageText(text: String, pageNumber: Int?) {
            if (text.isEmpty()) return

            // Capture compact preview snippet (< 1.5 KB) for SQLite metadata row
            if (previewBuilder.length < MAX_PREVIEW_CHARS) {
                val remaining = MAX_PREVIEW_CHARS - previewBuilder.length
                val slice = if (text.length <= remaining) text else text.substring(0, remaining)
                previewBuilder.append(slice)
                if (previewBuilder.length < MAX_PREVIEW_CHARS && !text.endsWith('\n')) {
                    previewBuilder.append('\n')
                }
            }

            // Stream characters directly into word tokens so huge single lines never OOM Regex
            for (i in text.indices) {
                val ch = text[i]
                if (ch.isWhitespace()) {
                    if (wordTokenBuilder.isNotEmpty()) {
                        pushWord(wordTokenBuilder.toString(), pageNumber)
                        wordTokenBuilder.setLength(0)
                    }
                } else {
                    if (wordTokenBuilder.length < 120) {
                        wordTokenBuilder.append(ch)
                    }
                }
            }
        }

        suspend fun finish() {
            if (wordTokenBuilder.isNotEmpty()) {
                val lastPage = currentWordPages.lastOrNull()
                pushWord(wordTokenBuilder.toString(), lastPage)
                wordTokenBuilder.setLength(0)
            }

            if (currentWords.isNotEmpty()) {
                emitCurrentWindow(keepOverlap = false)
            }

            if (pendingBatch.isNotEmpty()) {
                flushPendingBatch()
            }
        }

        private suspend fun pushWord(word: String, pageNumber: Int?) {
            totalWords++
            currentWords.add(word)
            currentWordPages.add(pageNumber)
            if (currentWords.size >= targetWordsPerChunk) {
                emitCurrentWindow(keepOverlap = true)
            }
        }

        private suspend fun emitCurrentWindow(keepOverlap: Boolean) {
            val chunkText = currentWords.joinToString(" ")
            var minPage: Int? = null
            var maxPage: Int? = null
            for (p in currentWordPages) {
                if (p != null) {
                    minPage = if (minPage == null) p else minOf(minPage, p)
                    maxPage = if (maxPage == null) p else maxOf(maxPage, p)
                }
            }

            totalChunks++
            pendingBatch.add(
                buildChunk(
                    sourceId = sourceId,
                    sourceTitle = sourceTitle,
                    authorOrOrigin = authorOrOrigin,
                    chunkIndex = totalChunks,
                    text = chunkText,
                    year = resolvedYear,
                    pageStart = minPage,
                    pageEnd = maxPage
                )
            )

            if (keepOverlap && currentWords.size > overlapWordsCount) {
                val overlapStart = currentWords.size - overlapWordsCount
                val tailWords = currentWords.subList(overlapStart, currentWords.size).toList()
                val tailPages = currentWordPages.subList(overlapStart, currentWordPages.size).toList()
                currentWords.clear()
                currentWordPages.clear()
                currentWords.addAll(tailWords)
                currentWordPages.addAll(tailPages)
            } else {
                currentWords.clear()
                currentWordPages.clear()
            }

            if (pendingBatch.size >= batchFlushSize) {
                flushPendingBatch()
            }
        }

        private suspend fun flushPendingBatch() {
            val toFlush = pendingBatch.toList()
            pendingBatch.clear()
            if (onBatchWithEmbeddingsReady != null) {
                val embeddings = toFlush.map { EmbeddingEngine.buildEmbedding(it) }
                totalEmbeddings += embeddings.size
                onBatchWithEmbeddingsReady.invoke(toFlush, embeddings)
            } else {
                onBatchReady(toFlush)
            }
        }
    }

    internal fun buildChunk(
        sourceId: String,
        sourceTitle: String,
        authorOrOrigin: String,
        chunkIndex: Int,
        text: String,
        year: Int,
        pageStart: Int? = null,
        pageEnd: Int? = null
    ): DocumentChunk {
        val detectedTier = detectEvidenceTier(text)
        val detectedSection = detectSectionHeading(text, pageStart, pageEnd, chunkIndex)
        val keywords = extractKeywords(text, sourceTitle)
        val cleanAuthor = authorOrOrigin.ifBlank { "Notebook Document" }
        val pageLabel = when {
            pageStart == null -> null
            pageEnd == null || pageStart == pageEnd -> "p. $pageStart"
            else -> "pp. $pageStart–$pageEnd"
        }
        val citation = if (pageLabel != null) {
            "$cleanAuthor ($year) • $sourceTitle • $pageLabel"
        } else {
            "$cleanAuthor ($year) • $sourceTitle"
        }

        return DocumentChunk(
            id = "${sourceId}_CHK_$chunkIndex",
            plantId = sourceId,
            plantScientificName = sourceTitle,
            sourceId = sourceId,
            sourceTitle = sourceTitle,
            authors = cleanAuthor,
            year = year,
            citation = citation,
            section = detectedSection,
            text = text,
            evidenceTier = detectedTier,
            keywords = keywords,
            pageStart = pageStart,
            pageEnd = pageEnd
        )
    }

    private fun detectSectionHeading(
        text: String,
        pageStart: Int?,
        pageEnd: Int?,
        chunkIndex: Int
    ): String {
        val lower = text.take(220).lowercase(Locale.ROOT)
        val label = when {
            lower.contains("abstract") -> "Abstract"
            lower.contains("introduction") || lower.contains("background") -> "Introduction & Background"
            lower.contains("materials and methods") || lower.contains("methodology") || lower.contains("experimental") ->
                "Materials & Methodology"
            lower.contains("phytochem") || lower.contains("secondary metabolite") || lower.contains("hplc") ->
                "Phytochemistry & Compounds"
            lower.contains("clinical trial") || lower.contains("patients") || lower.contains("randomized") ->
                "Clinical Findings"
            lower.contains("toxicity") || lower.contains("adverse") || lower.contains("contraindicat") || lower.contains("safety") ->
                "Safety & Toxicology"
            lower.contains("traditional") || lower.contains("ethnobotanical") ->
                "Traditional & Ethnobotanical Context"
            lower.contains("result") || lower.contains("pharmacolog") ->
                "Results & Pharmacology"
            lower.contains("discussion") -> "Discussion"
            lower.contains("conclusion") -> "Conclusion"
            else -> "Document Passage"
        }
        return when {
            pageStart != null && (pageEnd == null || pageEnd == pageStart) -> "$label (p. $pageStart)"
            pageStart != null -> "$label (pp. $pageStart–$pageEnd)"
            else -> "$label • Excerpt $chunkIndex"
        }
    }

    private fun detectEvidenceTier(text: String): EvidenceLevel {
        val lower = text.lowercase(Locale.ROOT)
        return when {
            lower.contains("clinical trial") || lower.contains("randomized") || lower.contains("human subjects") || lower.contains("cochrane") || lower.contains("placebo-controlled") ->
                EvidenceLevel.HUMAN_RESEARCH_AVAILABLE
            lower.contains("murine") || lower.contains("in vivo") || lower.contains("rats") || lower.contains("mice") || lower.contains("rodent") || lower.contains("wistar") ->
                EvidenceLevel.ANIMAL_RESEARCH
            lower.contains("in vitro") || lower.contains("phytochemical") || lower.contains("assay") || lower.contains("inhibition") || lower.contains("ic50") || lower.contains("antimicrobial") || lower.contains("antioxidant") ->
                EvidenceLevel.LABORATORY_EVIDENCE
            else -> EvidenceLevel.TRADITIONAL_USE_REPORTED
        }
    }

    private fun extractKeywords(text: String, title: String): String {
        val tokens = (title + " " + text).lowercase(Locale.ROOT)
            .split(Regex("[^a-zA-Z0-9]+"))
            .filter { it.length > 3 && !stopWords.contains(it) }

        val frequencyMap = mutableMapOf<String, Int>()
        for (token in tokens) {
            frequencyMap[token] = (frequencyMap[token] ?: 0) + 1
        }

        return frequencyMap.entries
            .sortedByDescending { it.value }
            .take(10)
            .joinToString(", ") { it.key }
    }
}
