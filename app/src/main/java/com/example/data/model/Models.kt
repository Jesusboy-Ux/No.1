package com.example.data.model

import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

enum class EvidenceLevel(val label: String, val description: String) {
    TRADITIONAL_USE_REPORTED(
        "Traditional Use Reported",
        "Documented community knowledge, ethnobotanical field surveys, and historical medicinal preparations."
    ),
    LABORATORY_EVIDENCE(
        "Laboratory Evidence",
        "In vitro cellular assays, microbial inhibition, and phytochemical isolation studies."
    ),
    ANIMAL_RESEARCH(
        "Animal Research",
        "In vivo pharmacological models demonstrating physiological activity or toxicological parameters."
    ),
    HUMAN_RESEARCH_AVAILABLE(
        "Human Research Available",
        "Randomized controlled trials, human crossover studies, or systematic clinical reviews."
    ),
    INSUFFICIENT_OR_CONFLICTING(
        "Insufficient or Conflicting Evidence",
        "Available literature is inconclusive, conflicting, or lacks rigorous peer-reviewed documentation."
    );

    companion object {
        fun fromString(value: String): EvidenceLevel {
            return entries.firstOrNull {
                it.name.equals(value, ignoreCase = true) || it.label.equals(value, ignoreCase = true)
            } ?: INSUFFICIENT_OR_CONFLICTING
        }
    }
}

data class SourceReference(
    val id: String,
    val title: String,
    val authors: String,
    val year: Int,
    val journal: String,
    val doiOrUrl: String,
    val evidenceType: String
)

enum class DocumentCategory(val label: String, val description: String) {
    CORE_SOURCE(
        "Green AI Core Sources",
        "Curated peer-reviewed botanical literature managed by Green AI"
    ),
    NOTEBOOK_DOCUMENT(
        "Notebook Documents",
        "Research files and notes uploaded into your active Notebook"
    ),
    PERSONAL_CURATED(
        "Personal Curated Sources",
        "Documents you reviewed and saved to your private personal research library"
    )
}

enum class DocumentProcessingStatus(val label: String, val isActive: Boolean, val isFailed: Boolean) {
    QUEUED("Queued", true, false),
    EXTRACTING("Extracting Text", true, false),
    CHUNKING("Cleaning & Chunking", true, false),
    EMBEDDING("Generating Embeddings", true, false),
    INDEXED("Indexed & Ready", false, false),
    FAILED_EXTRACTION("Extraction Failed", false, true),
    FAILED_EMBEDDING("Embedding Failed", false, true),
    FAILED_INDEXING("Indexing Failed", false, true);

    companion object {
        fun fromString(value: String?): DocumentProcessingStatus {
            return entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: INDEXED
        }
    }
}

enum class QueryCorpusScope(val label: String, val subtitle: String) {
    ALL_ACTIVE("All Sources", "Core, Notebook & Personal Curated"),
    NOTEBOOK_ONLY("Notebook Only", "Selected Notebook documents only"),
    CURATED_LIBRARY("Curated Library", "Core & Personal Curated sources")
}

enum class RagOutcomeType {
    GROUNDED_DIRECT,
    PARTIAL_EVIDENCE,
    CONFLICTING_EVIDENCE,
    INSUFFICIENT_EVIDENCE,
    FAILED_EXTRACTION,
    FAILED_EMBEDDING,
    FAILED_INDEXING,
    FAILED_RETRIEVAL;

    val isTechnicalFailure: Boolean
        get() = this == FAILED_EXTRACTION ||
            this == FAILED_EMBEDDING ||
            this == FAILED_INDEXING ||
            this == FAILED_RETRIEVAL
}

@Entity(
    tableName = "document_chunks",
    indices = [
        Index(value = ["sourceId"]),
        Index(value = ["plantId"])
    ]
)
data class DocumentChunk(
    @PrimaryKey val id: String,
    val plantId: String,
    val plantScientificName: String,
    val sourceId: String,
    val sourceTitle: String,
    val authors: String,
    val year: Int,
    val citation: String,
    val section: String,
    val text: String,
    val evidenceTier: EvidenceLevel,
    val keywords: String,
    val pageStart: Int? = null,
    val pageEnd: Int? = null
) {
    fun formattedPageRange(): String? {
        val start = pageStart ?: return null
        val end = pageEnd ?: start
        return if (start == end) "p. $start" else "pp. $start–$end"
    }

    fun isCoreSource(): Boolean {
        return plantId.startsWith("PLANT-") && sourceId.startsWith("REF-")
    }
}

@Entity(
    tableName = "document_embeddings",
    indices = [
        Index(value = ["sourceId"])
    ]
)
data class DocumentEmbedding(
    @PrimaryKey val chunkId: String,
    val sourceId: String,
    val vectorBytes: ByteArray,
    val dimension: Int = 192,
    val norm: Float = 1f
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DocumentEmbedding) return false
        return chunkId == other.chunkId &&
            sourceId == other.sourceId &&
            dimension == other.dimension &&
            norm == other.norm &&
            vectorBytes.contentEquals(other.vectorBytes)
    }

    override fun hashCode(): Int {
        var result = chunkId.hashCode()
        result = 31 * result + sourceId.hashCode()
        result = 31 * result + vectorBytes.contentHashCode()
        result = 31 * result + dimension
        result = 31 * result + norm.hashCode()
        return result
    }
}

@Entity(tableName = "medicinal_plants")
data class MedicinalPlant(
    @PrimaryKey val id: String,
    val scientificName: String,
    val commonNamesList: String,
    val family: String,
    val localNamesJson: String,
    val plantPartsList: String,
    val geographicalContext: String,
    val traditionalUsesList: String,
    val preparationMethod: String,
    val phytochemicalsList: String,
    val laboratoryEvidence: String,
    val clinicalEvidence: String,
    val safetyInformation: String,
    val limitations: String,
    val referencesJson: String,
    val reviewStatus: EvidenceLevel,
    val isUserCreated: Boolean = false,
    val imageDrawableName: String = "botanical_hero"
) {
    val commonNames: List<String>
        get() = commonNamesList.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val plantParts: List<String>
        get() = plantPartsList.split(",").map { it.trim() }.filter { it.isNotEmpty() }

    val traditionalUses: List<String>
        get() = traditionalUsesList.split("|").map { it.trim() }.filter { it.isNotEmpty() }

    val phytochemicals: List<String>
        get() = phytochemicalsList.split(",").map { it.trim() }.filter { it.isNotEmpty() }
}

@Entity(tableName = "saved_bookmarks")
data class SavedBookmark(
    @PrimaryKey val id: String,
    val targetId: String,
    val itemType: String, // "PLANT" or "RESEARCH_ANSWER"
    val title: String,
    val subtitle: String,
    val snippet: String,
    val timestamp: Long = System.currentTimeMillis(),
    val evidenceLevel: EvidenceLevel? = null
)

enum class ChatSender {
    USER,
    ASSISTANT
}

enum class ResearchMode(val title: String, val subtitle: String) {
    LOCAL_NOTEBOOK_RAG(
        "Local Notebook RAG",
        "Grounded strictly in your uploaded materials & curated botanical records"
    ),
    DIRECT_INTERNET_AI(
        "Direct Internet AI",
        "Live web knowledge & open exploration without local corpus constraints"
    );

    val displayName: String get() = if (this == DIRECT_INTERNET_AI) "Direct Internet & AI" else title
}

@Entity(tableName = "notebook_sources")
data class NotebookSource(
    @PrimaryKey val id: String,
    val title: String,
    val authorOrOrigin: String = "Personal Research",
    val sourceType: String = "PASTED_NOTE", // "FILE_UPLOAD" or "PASTED_NOTE"
    val rawContent: String, // Bounded preview excerpt (< 2 KB) to stay well below SQLite's 2 MB CursorWindow limit
    val chunkCount: Int,
    val wordCount: Int,
    val fileSizeBytes: Long = 0L,
    val formatLabel: String = "NOTE", // "PDF", "TXT", "MD", "CSV", "JSON", "NOTE"
    val isActive: Boolean = true,
    val timestamp: Long = System.currentTimeMillis(),
    val inNotebook: Boolean = true,
    val inPersonalCurated: Boolean = false,
    val promotedAt: Long? = null,
    val localFilePath: String? = null,
    val contentHashSha256: String = "",
    val publicationYear: Int? = null,
    val pageCount: Int = 0,
    val embeddingCount: Int = 0,
    val processingStatus: String = DocumentProcessingStatus.INDEXED.name,
    val processingError: String? = null,
    val isActiveInCurated: Boolean = true
) {
    fun statusEnum(): DocumentProcessingStatus = DocumentProcessingStatus.fromString(processingStatus)
    fun isProcessing(): Boolean = statusEnum().isActive
    fun hasFailed(): Boolean = statusEnum().isFailed
    fun canPromoteToPersonalCurated(): Boolean =
        statusEnum() == DocumentProcessingStatus.INDEXED && chunkCount > 0 && !inPersonalCurated
}

data class ChatMessage(
    val id: String,
    val sender: ChatSender,
    val text: String,
    val timestamp: Long = System.currentTimeMillis(),
    val retrievedChunks: List<DocumentChunk> = emptyList(),
    val evidenceStatus: EvidenceLevel? = null,
    val safetyWarning: String? = null,
    val isEvidenceGrounded: Boolean = true,
    val externalNotice: String? = null,
    val isBookmarked: Boolean = false,
    val researchMode: ResearchMode = ResearchMode.LOCAL_NOTEBOOK_RAG,
    val outcomeType: RagOutcomeType = RagOutcomeType.GROUNDED_DIRECT,
    val failedSourceIds: List<String> = emptyList(),
    val suggestedRecoveryAction: String? = null
)

enum class PlantOrgan(val label: String, val apiValue: String) {
    LEAF("Leaf", "leaf"),
    FLOWER("Flower", "flower"),
    FRUIT("Fruit", "fruit"),
    BARK("Bark", "bark"),
    HABIT("Whole Plant / Habit", "habit")
}

enum class IdentificationLabel(val title: String, val description: String) {
    IDENTIFICATION_SUGGESTED(
        "Identification suggested",
        "An optical or AI-assisted botanical service has proposed a candidate species identity."
    ),
    CROSS_REFERENCE_FOUND(
        "Cross-reference found",
        "The candidate scientific name matches an external authoritative botanical database record."
    ),
    UNCERTAIN_IDENTIFICATION(
        "Uncertain identification",
        "Confidence is low or results differ; more diagnostic photographs or expert verification are needed."
    )
}

enum class IdentificationSourceAttribution(val displayText: String) {
    PLANTNET_ONLY("Identified using Pl@ntNet"),
    GEMINI_VISION_ONLY("AI-assisted identification using Gemini Vision"),
    PLANTNET_SUPPLEMENTED_BY_GEMINI("Pl@ntNet result supplemented by Gemini Vision"),
    MANUAL_TAXONOMY_CHECK("Taxonomic cross-reference lookup")
}

enum class ScannerFallbackMode(val title: String, val subtitle: String) {
    RESEARCHER_CONTROLLED(
        "Researcher-Controlled (Default)",
        "Ask before trying Gemini Vision if Pl@ntNet is inconclusive or unavailable."
    ),
    AUTOMATIC_FALLBACK(
        "Automatic Fallback",
        "Automatically invoke Gemini Vision once when Pl@ntNet falls short, with clear notification."
    );

    companion object {
        fun fromString(raw: String?): ScannerFallbackMode {
            return entries.firstOrNull { it.name.equals(raw, ignoreCase = true) }
                ?: RESEARCHER_CONTROLLED
        }
    }
}

data class TaxonomicCrossReference(
    val matchedScientificName: String,
    val canonicalName: String,
    val taxonomicStatus: String, // e.g. "ACCEPTED", "SYNONYM", "DOUBTFUL"
    val rank: String, // e.g. "SPECIES"
    val family: String,
    val genus: String,
    val sourceName: String = "GBIF Taxonomic Backbone & Kew POWO",
    val powoUrl: String,
    val worldFloraOnlineUrl: String,
    val gbifUrl: String,
    val matchType: String = "EXACT",
    val confidence: Int = 100
)

data class AlternativeSpeciesCandidate(
    val scientificName: String,
    val commonNames: List<String> = emptyList(),
    val family: String = "",
    val scorePercentage: Double? = null,
    val scoreMeaning: String? = null,
    val reasoning: String = ""
)

data class PlantNetCandidateAssessment(
    val scientificName: String,
    val authorship: String? = null,
    val family: String = "",
    val genus: String = "",
    val commonNames: List<String> = emptyList(),
    val confidenceScore: Double? = null,
    val confidenceDocumentation: String? = null,
    val alternatives: List<AlternativeSpeciesCandidate> = emptyList(),
    val isSufficient: Boolean = true,
    val insufficiencyReason: String? = null,
    val remainingDailyQuota: Int? = null
)

data class GeminiVisionCandidateAssessment(
    val scientificName: String,
    val authorship: String? = null,
    val family: String = "",
    val genus: String = "",
    val commonNames: List<String> = emptyList(),
    val morphologicalObservations: String = "",
    val isUncertain: Boolean = true,
    val uncertaintyReason: String = "",
    val modelName: String = "Gemini Vision",
    val alternatives: List<AlternativeSpeciesCandidate> = emptyList()
)

data class ScannerDisagreement(
    val hasDisagreement: Boolean,
    val plantNetScientificName: String,
    val geminiScientificName: String,
    val explanation: String
)

data class PlantScanResult(
    val id: String,
    val primaryScientificName: String,
    val authorship: String? = null,
    val family: String,
    val genus: String,
    val commonNames: List<String> = emptyList(),
    val observedOrgans: List<PlantOrgan> = emptyList(),
    val identificationService: String,
    val sourceAttribution: IdentificationSourceAttribution = IdentificationSourceAttribution.PLANTNET_ONLY,
    val sourceAttributionLabel: String = sourceAttribution.displayText,
    val automaticFallbackNotice: String? = null,
    val confidenceScore: Double? = null, // only if provided by Pl@ntNet
    val confidenceDocumentation: String? = null,
    val primaryLabel: IdentificationLabel,
    val morphologicalObservations: String,
    val taxonomicReference: TaxonomicCrossReference? = null,
    val alternatives: List<AlternativeSpeciesCandidate> = emptyList(),
    val plantNetAssessment: PlantNetCandidateAssessment? = null,
    val geminiVisionAssessment: GeminiVisionCandidateAssessment? = null,
    val disagreement: ScannerDisagreement? = null,
    val preservedSpecimenPaths: List<String> = emptyList(),
    val safetyDisclaimer: String = "BOTANICAL IDENTIFICATION CAUTION: Visual plant identification and AI-assisted suggestions are NOT confirmed botanical identities. Visual likeness does NOT prove chemical composition, medicinal efficacy, edibility, or safety. Do NOT ingest, prepare, or prescribe any plant based on automated identification. Verify critical specimens against Kew POWO, GBIF, herbarium vouchers, or a qualified botanist.",
    val curatedMonographMatch: MedicinalPlant? = null,
    val timestamp: Long = System.currentTimeMillis()
)


