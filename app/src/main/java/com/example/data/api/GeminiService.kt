package com.example.data.api

import com.example.BuildConfig
import com.example.data.model.DocumentChunk
import com.example.data.model.EvidenceLevel
import com.example.data.model.QueryCorpusScope
import com.example.data.model.RagOutcomeType
import com.example.domain.EmbeddingEngine
import com.example.domain.RetrievalAssessment
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

class GeminiService {

    private val client = OkHttpClient.Builder()
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(60, TimeUnit.SECONDS)
        .writeTimeout(60, TimeUnit.SECONDS)
        .build()

    companion object {
        private const val MODEL_NAME = "gemini-3.5-flash"
        private const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models/$MODEL_NAME:generateContent"
    }

    suspend fun generateGroundedAnswer(
        question: String,
        retrievedChunks: List<DocumentChunk>
    ): GroundedAiResult {
        val fallbackAssessment = RetrievalAssessment(
            retrievedChunks = retrievedChunks,
            scoredChunks = emptyList(),
            outcomeType = if (retrievedChunks.isEmpty()) RagOutcomeType.INSUFFICIENT_EVIDENCE else RagOutcomeType.GROUNDED_DIRECT,
            evidenceLevel = if (retrievedChunks.isEmpty()) EvidenceLevel.INSUFFICIENT_OR_CONFLICTING else retrievedChunks.first().evidenceTier,
            safetyWarning = null
        )
        return generateGroundedAnswer(question, fallbackAssessment, QueryCorpusScope.ALL_ACTIVE)
    }

    suspend fun generateGroundedAnswer(
        question: String,
        assessment: RetrievalAssessment,
        scope: QueryCorpusScope = QueryCorpusScope.ALL_ACTIVE
    ): GroundedAiResult = withContext(Dispatchers.IO) {
        // Case 5: Technical failures must be reported clearly as technical issues, NEVER as
        // "Insufficient or conflicting evidence" or passed to live LLM to speculate.
        if (assessment.outcomeType.isTechnicalFailure) {
            return@withContext buildTechnicalFailureResponse(assessment)
        }

        val retrievedChunks = assessment.retrievedChunks
        if (retrievedChunks.isEmpty()) {
            return@withContext generateLocalGroundedResponse(question, assessment, scope)
        }

        val apiKey = BuildConfig.GEMINI_API_KEY
        val hasValidKey = apiKey.isNotBlank() &&
            apiKey != "MY_GEMINI_API_KEY" &&
            !apiKey.startsWith("YOUR_")

        if (!hasValidKey) {
            return@withContext generateLocalGroundedResponse(question, assessment, scope)
        }

        val systemPrompt = """
            You are Green AI, an academic botanical and scientific research assistant for African Traditional Medicine and user-uploaded research documents.

            Follow this academic response workflow:
            1. Answer the research question directly first using ONLY the provided RETRIEVED SOURCES.
            2. Explain the supporting evidence clearly, distinguishing traditional/ethnobotanical use, laboratory/phytochemical assays, animal studies, and human clinical trials where present.
            3. Cite every claim inline using bracketed markers [1], [2], etc. Include the document title and page number ONLY when an explicit page number is provided in the source metadata; NEVER invent or guess page numbers.
            4. If the retrieved sources provide only partial coverage, answer what is supported and clearly identify what the sources do not establish.
            5. If the retrieved sources present conflicting findings, present both positions, cite their respective sources, and explain the disagreement without arbitrarily picking one.
            6. If the retrieved sources do not contain relevant evidence, state clearly that the available documents do not establish an answer.
            7. Highlight documented safety warnings or contraindications concisely when relevant. Avoid repetitive boilerplate disclaimers.
        """.trimIndent()

        val sourcesList = retrievedChunks.mapIndexed { index, chunk ->
            val pageInfo = chunk.formattedPageRange()?.let { " | Page: $it" } ?: ""
            """
            [${index + 1}] Title: ${chunk.sourceTitle} | Authors/Origin: ${chunk.authors} (${chunk.year})$pageInfo
            Section: ${chunk.section} | Evidence Tier: ${chunk.evidenceTier.label}
            Passage:
            ${chunk.text}
            """.trimIndent()
        }.joinToString("\n\n---\n\n")

        val extraContext = buildString {
            if (assessment.partialMissingTopics.isNotEmpty()) {
                append("\nSub-topics not clearly found in retrieved passages: ${assessment.partialMissingTopics.joinToString(", ")}")
            }
            if (!assessment.conflictSummary.isNullOrBlank()) {
                append("\nConflict signal detected: ${assessment.conflictSummary}")
            }
        }

        val sourcesPrompt = """
            QUERY SCOPE: ${scope.label} (${scope.subtitle})
            RETRIEVED SOURCES:
            $sourcesList
            $extraContext

            USER RESEARCH QUESTION:
            $question
        """.trimIndent()

        try {
            val rootJson = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", sourcesPrompt) })
                        })
                    })
                })
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", systemPrompt) })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.2)
                    put("topP", 0.9)
                })
            }

            val requestBody = rootJson.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$BASE_URL?key=$apiKey")
                .post(requestBody)
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (!response.isSuccessful || responseBody == null) {
                return@withContext generateLocalGroundedResponse(
                    question = question,
                    assessment = assessment,
                    scope = scope,
                    notice = "Answered from local retrieved passages (cloud synthesis unavailable: HTTP ${response.code})."
                )
            }

            val responseJson = JSONObject(responseBody)
            val text = responseJson.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")

            if (!text.isNullOrBlank()) {
                val finalAnswer = if (assessment.failedSources.isNotEmpty()) {
                    val skipped = assessment.failedSources.joinToString(", ") { it.title }
                    "$text\n\n**Skipped Unindexed Document(s):** $skipped failed processing and could not be searched. Open Manage Sources to retry."
                } else {
                    text
                }
                GroundedAiResult(
                    answerText = finalAnswer,
                    isLiveApi = true,
                    externalNotice = "Synthesized from ${retrievedChunks.size} retrieved passage(s) in ${scope.label}."
                )
            } else {
                generateLocalGroundedResponse(question, assessment, scope)
            }
        } catch (e: Exception) {
            generateLocalGroundedResponse(
                question = question,
                assessment = assessment,
                scope = scope,
                notice = "Answered offline from ${retrievedChunks.size} local passage(s)."
            )
        }
    }

    private fun buildTechnicalFailureResponse(assessment: RetrievalAssessment): GroundedAiResult {
        val heading = when (assessment.outcomeType) {
            RagOutcomeType.FAILED_EXTRACTION -> "### Document Text Extraction Error"
            RagOutcomeType.FAILED_EMBEDDING -> "### Document Embedding Error"
            RagOutcomeType.FAILED_INDEXING -> "### Document Indexing Incomplete"
            else -> "### Document Retrieval Unavailable"
        }

        val sb = StringBuilder()
        sb.append("$heading\n\n")
        if (assessment.failedSources.isNotEmpty()) {
            sb.append("Your question could not be evaluated because the selected document(s) did not complete local processing:\n\n")
            for (src in assessment.failedSources) {
                val reason = src.processingError ?: src.statusEnum().label
                sb.append("• **${src.title}** (${src.statusEnum().label}): $reason\n")
            }
            sb.append("\n")
        } else {
            sb.append("${assessment.recoveryHint ?: "No active indexed passages are currently selected for retrieval."}\n\n")
        }

        sb.append("**Recovery Action:** ")
        sb.append(assessment.recoveryHint ?: "Open Manage Sources to check source selection, retry indexing, or upload a readable PDF/text document.")

        return GroundedAiResult(
            answerText = sb.toString(),
            isLiveApi = false,
            externalNotice = "Technical processing/retrieval notice — not a lack of scientific evidence."
        )
    }

    internal fun generateLocalGroundedResponse(
        question: String,
        assessment: RetrievalAssessment,
        scope: QueryCorpusScope = QueryCorpusScope.ALL_ACTIVE,
        notice: String? = null
    ): GroundedAiResult {
        val retrievedChunks = assessment.retrievedChunks

        if (retrievedChunks.isEmpty()) {
            val scopeNote = when (scope) {
                QueryCorpusScope.NOTEBOOK_ONLY -> "your currently selected Notebook documents"
                QueryCorpusScope.CURATED_LIBRARY -> "Green AI Core Sources and your Personal Curated Sources"
                QueryCorpusScope.ALL_ACTIVE -> "the active Green AI Core, Notebook, and Personal Curated sources"
            }
            val failedNote = if (assessment.failedSources.isNotEmpty()) {
                val names = assessment.failedSources.joinToString(", ") { "${it.title} (${it.statusEnum().label})" }
                "\n\n**Note on Unindexed Sources:** $names failed processing and could not be searched. Open Manage Sources to retry."
            } else ""

            return GroundedAiResult(
                answerText = "### No Relevant Evidence Found in Active Sources\n\n" +
                    "The searched documents in $scopeNote do not contain sufficient information to answer: *\"$question\"*.\n\n" +
                    "**Suggestions:** Rephrase using key botanical or topic terms, enable additional documents in **Manage Sources**, or switch query scope if searching Notebook Only.$failedNote",
                isLiveApi = false,
                externalNotice = notice ?: "Searched ${scope.label}; no matching passages found."
            )
        }

        val queryTokens = EmbeddingEngine.tokenizeNormalized(question)
        val sb = StringBuilder()

        // Title summarizing distinct documents or primary botanical subject
        val distinctTitles = retrievedChunks.map { it.sourceTitle }.distinct()
        val headerTitle = if (distinctTitles.size == 1) {
            distinctTitles.first()
        } else {
            val plantNames = retrievedChunks.map { it.plantScientificName }.distinct()
            if (plantNames.size == 1) plantNames.first() else "Research Findings Across ${distinctTitles.size} Sources"
        }

        sb.append("### $headerTitle\n\n")

        // Direct answer synthesis from top-scoring sentences across the highest-ranked passages
        val topLeadExcerpts = retrievedChunks.take(3).map { chunk ->
            val idx = retrievedChunks.indexOf(chunk) + 1
            val focalSentence = extractBestEvidenceSentences(chunk.text, queryTokens, maxChars = 340)
            val pageRef = chunk.formattedPageRange()?.let { ", $it" } ?: ""
            "$focalSentence [${idx}] (${chunk.sourceTitle}$pageRef)"
        }

        sb.append("**Direct Findings:**\n")
        sb.append(topLeadExcerpts.joinToString(" ") { it })
        sb.append("\n\n")

        // Conflict notice (Case 3)
        if (assessment.outcomeType == RagOutcomeType.CONFLICTING_EVIDENCE) {
            sb.append("**Conflicting Evidence Across Sources:**\n")
            sb.append("${assessment.conflictSummary ?: "Retrieved passages express competing findings."} Review each cited passage below to compare study designs and populations.\n\n")
        }

        // Group Core & Uploaded passages transparently without dropping non-monograph chunks
        val coreChunks = retrievedChunks.filter { it.isCoreSource() }
        val userDocChunks = retrievedChunks.filter { !it.isCoreSource() }

        if (userDocChunks.isNotEmpty()) {
            sb.append("**Supporting Passages from Your Documents:**\n")
            for (chunk in userDocChunks) {
                val idx = retrievedChunks.indexOf(chunk) + 1
                val excerpt = extractBestEvidenceSentences(chunk.text, queryTokens, maxChars = 360)
                val pageTag = chunk.formattedPageRange()?.let { " • **$it**" } ?: ""
                sb.append("• **${chunk.sourceTitle}**$pageTag: $excerpt [$idx]\n\n")
            }
        }

        if (coreChunks.isNotEmpty()) {
            val grouped = linkedMapOf<String, MutableList<DocumentChunk>>()
            for (chunk in coreChunks) {
                val bucket = when {
                    chunk.section.contains("Traditional", ignoreCase = true) -> "Traditionally Reported Knowledge"
                    chunk.section.contains("Phytochem", ignoreCase = true) -> "Phytochemical Findings"
                    chunk.section.contains("Laborat", ignoreCase = true) || chunk.section.contains("Pharmacol", ignoreCase = true) -> "Laboratory & Pharmacological Findings"
                    chunk.section.contains("Clinical", ignoreCase = true) || chunk.section.contains("Cochrane", ignoreCase = true) -> "Human Clinical Evidence"
                    chunk.section.contains("Safety", ignoreCase = true) || chunk.section.contains("Toxici", ignoreCase = true) -> "Documented Safety & Toxicity"
                    else -> "Curated Reference Findings"
                }
                grouped.getOrPut(bucket) { mutableListOf() }.add(chunk)
            }

            for ((sectionHeading, chunksInBucket) in grouped) {
                sb.append("**$sectionHeading:**\n")
                for (chunk in chunksInBucket) {
                    val idx = retrievedChunks.indexOf(chunk) + 1
                    val excerpt = extractBestEvidenceSentences(chunk.text, queryTokens, maxChars = 320)
                    val pageTag = chunk.formattedPageRange()?.let { " ($it)" } ?: ""
                    sb.append("• $excerpt [$idx]$pageTag\n\n")
                }
            }
        }

        // Case 2: Partial evidence explicit boundaries
        if (assessment.outcomeType == RagOutcomeType.PARTIAL_EVIDENCE && assessment.partialMissingTopics.isNotEmpty()) {
            sb.append("**What These Sources Do Not Establish:**\n")
            sb.append(
                "The retrieved passages address parts of your question, but do not provide direct details on: " +
                    "${assessment.partialMissingTopics.joinToString(", ")}.\n\n"
            )
        }

        // Citations summary with honest titles & page numbers where available
        sb.append("**References:**\n")
        retrievedChunks.forEachIndexed { i, chunk ->
            val pageStr = chunk.formattedPageRange()?.let { " — $it" } ?: ""
            sb.append("${i + 1}. *${chunk.sourceTitle}* (${chunk.authors}, ${chunk.year})$pageStr\n")
        }

        if (assessment.failedSources.isNotEmpty()) {
            val skipped = assessment.failedSources.joinToString(", ") { it.title }
            sb.append("\n**Other Selected Documents Not Indexed:** $skipped failed processing and were excluded from retrieval.")
        }

        return GroundedAiResult(
            answerText = sb.toString().trim(),
            isLiveApi = false,
            externalNotice = notice ?: "Grounded in ${retrievedChunks.size} retrieved passage(s) from ${scope.label}."
        )
    }

    private fun extractBestEvidenceSentences(
        passageText: String,
        queryTokens: List<String>,
        maxChars: Int
    ): String {
        val trimmed = passageText.trim()
        if (trimmed.length <= maxChars) return trimmed

        val sentences = trimmed.split(Regex("(?<=[.!?])\\s+"))
            .map { it.trim() }
            .filter { it.isNotEmpty() }

        if (sentences.size <= 1 || queryTokens.isEmpty()) {
            return trimmed.take(maxChars).trimEnd() + "..."
        }

        val queryStems = queryTokens.map { EmbeddingEngine.stemToken(it) }.toHashSet()
        val scoredSentences = sentences.mapIndexed { index, sentence ->
            val lower = sentence.lowercase(Locale.ROOT)
            val stems = EmbeddingEngine.tokenizeNormalized(lower).map { EmbeddingEngine.stemToken(it) }.toHashSet()
            var hits = 0
            for (token in queryTokens) {
                val stem = EmbeddingEngine.stemToken(token)
                if (lower.contains(token) || stems.contains(stem)) hits += 2
            }
            for (qs in queryStems) {
                if (qs.length >= 4 && lower.contains(qs)) hits += 1
            }
            // Mild preference for earlier contextual sentences if tie
            Triple(index, hits, sentence)
        }

        val best = scoredSentences
            .sortedWith(compareByDescending<Triple<Int, Int, String>> { it.second }.thenBy { it.first })
            .take(3)
            .sortedBy { it.first }
            .joinToString(" ") { it.third }

        return if (best.length <= maxChars) {
            best
        } else {
            best.take(maxChars).trimEnd() + "..."
        }
    }

    suspend fun generateDirectInternetAnswer(
        question: String
    ): GroundedAiResult = withContext(Dispatchers.IO) {
        val apiKey = BuildConfig.GEMINI_API_KEY
        val hasValidKey = apiKey.isNotBlank() &&
            apiKey != "MY_GEMINI_API_KEY" &&
            !apiKey.startsWith("YOUR_")

        if (!hasValidKey) {
            return@withContext GroundedAiResult(
                answerText = "### Direct Internet & Live AI Mode\n\n" +
                    "This mode queries live web and pharmacological knowledge beyond your local database.\n\n" +
                    "**To enable live AI queries:**\n" +
                    "1. Open the **Secrets panel in AI Studio**.\n" +
                    "2. Add your **GEMINI_API_KEY**.\n\n" +
                    "In the meantime, switch to **Notebook RAG** above to query your uploaded research documents and Green AI sources completely offline.",
                isLiveApi = false,
                externalNotice = "Direct Internet AI mode requires GEMINI_API_KEY in the Secrets panel."
            )
        }

        val systemPrompt = """
            You are Green AI operating in Direct Internet & Live Research Mode, developed by Team Message ATM (MeNI).
            Provide evidence-aware scientific syntheses on botanical medicine, pharmacognosy, phytochemistry, and African traditional healing systems.
            Distinguish clearly between Traditional History, In vitro Assays, Animal Studies, and Human Clinical Trials, cite established literature, and highlight toxicity or contraindications.
        """.trimIndent()

        try {
            val rootJson = JSONObject().apply {
                put("contents", JSONArray().apply {
                    put(JSONObject().apply {
                        put("parts", JSONArray().apply {
                            put(JSONObject().apply { put("text", question) })
                        })
                    })
                })
                put("systemInstruction", JSONObject().apply {
                    put("parts", JSONArray().apply {
                        put(JSONObject().apply { put("text", systemPrompt) })
                    })
                })
                put("generationConfig", JSONObject().apply {
                    put("temperature", 0.3)
                    put("topP", 0.95)
                })
            }

            val requestBody = rootJson.toString().toRequestBody("application/json".toMediaType())
            val request = Request.Builder()
                .url("$BASE_URL?key=$apiKey")
                .post(requestBody)
                .build()

            val response = client.newCall(request).execute()
            val responseBody = response.body?.string()

            if (!response.isSuccessful || responseBody == null) {
                return@withContext GroundedAiResult(
                    answerText = "Direct internet research request failed (HTTP ${response.code}). Please verify your network connection and API key quota.",
                    isLiveApi = false,
                    externalNotice = "API connection error: HTTP ${response.code}"
                )
            }

            val responseJson = JSONObject(responseBody)
            val text = responseJson.optJSONArray("candidates")
                ?.optJSONObject(0)
                ?.optJSONObject("content")
                ?.optJSONArray("parts")
                ?.optJSONObject(0)
                ?.optString("text")

            if (!text.isNullOrBlank()) {
                GroundedAiResult(
                    answerText = text,
                    isLiveApi = true,
                    externalNotice = "Direct Internet AI synthesis (Live Model: $MODEL_NAME)"
                )
            } else {
                GroundedAiResult(
                    answerText = "The AI service returned an empty response. Please rephrase your query.",
                    isLiveApi = false
                )
            }
        } catch (e: Exception) {
            GroundedAiResult(
                answerText = "Encountered a network error connecting to live AI research: ${e.localizedMessage ?: "Unknown error"}. Check your internet connection.",
                isLiveApi = false,
                externalNotice = "Network error"
            )
        }
    }
}

data class GroundedAiResult(
    val answerText: String,
    val isLiveApi: Boolean,
    val externalNotice: String? = null
)
