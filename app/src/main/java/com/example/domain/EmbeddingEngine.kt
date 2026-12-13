package com.example.domain

import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentEmbedding
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import kotlin.math.sqrt

/**
 * Deterministic, local-first semantic vector embedding engine.
 * Projects cleaned botanical/pharmacological text into a compact 192-dimensional
 * L2-normalized vector combining morphological stems, domain concept anchors,
 * bigrams, and character trigrams. Requires zero network calls and ~768 bytes per chunk.
 */
object EmbeddingEngine {

    const val DIMENSION: Int = 192

    private val stopWords = setOf(
        "a", "an", "the", "is", "are", "was", "were", "in", "on", "at", "to", "for",
        "of", "with", "by", "about", "what", "which", "how", "can", "could", "should",
        "do", "does", "did", "and", "or", "it", "this", "that", "there", "be", "been",
        "tell", "me", "any", "some", "all", "have", "has", "had", "use", "used", "from",
        "into", "than", "then", "also", "more", "most", "such", "their", "they", "them",
        "its", "may", "might", "will", "would", "not", "no", "yes", "as", "but", "if"
    )

    // Domain concept synonym clusters mapped to shared semantic anchors so related
    // botanical & pharmacological phrasing aligns in vector space.
    private val conceptClusters: List<Pair<String, Set<String>>> = listOf(
        "__CONCEPT_DOSAGE__" to setOf("dose", "dosage", "dosing", "mg", "kg", "ic50", "concentration", "amount", "daily", "regimen"),
        "__CONCEPT_SAFETY__" to setOf("safe", "safety", "toxic", "toxicity", "adverse", "side", "hazard", "danger", "contraindicated", "contraindication", "poison", "lethal", "risk", "warning"),
        "__CONCEPT_PREGNANCY__" to setOf("pregnant", "pregnancy", "abortifacient", "uterine", "miscarriage", "lactating", "breastfeeding", "fetal", "oxytocic"),
        "__CONCEPT_PHYTOCHEM__" to setOf("phytochemical", "phytochemistry", "compound", "constituent", "metabolite", "alkaloid", "flavonoid", "terpene", "terpenoid", "saponin", "tannin", "glycoside", "extract", "oil"),
        "__CONCEPT_CLINICAL__" to setOf("clinical", "trial", "randomized", "placebo", "patient", "human", "subject", "cohort", "efficacy", "outcome", "cochrane", "review"),
        "__CONCEPT_LAB__" to setOf("vitro", "vivo", "assay", "inhibition", "cellular", "rat", "mice", "murine", "rodent", "animal", "bacteria", "antimicrobial", "antioxidant", "antibacterial"),
        "__CONCEPT_TRADITIONAL__" to setOf("traditional", "ethnobotanical", "ethnomedicine", "folk", "indigenous", "healer", "decoction", "infusion", "poultice", "prepare", "preparation", "boiled", "steeped"),
        "__CONCEPT_METHOD__" to setOf("method", "methodology", "protocol", "extraction", "solvent", "methanol", "ethanol", "aqueous", "chromatography", "hplc", "spectroscopy", "procedure"),
        "__CONCEPT_CONCLUSION__" to setOf("conclude", "conclusion", "finding", "findings", "result", "results", "summary", "demonstrate", "showed", "revealed", "suggest")
    )

    private val tokenToConcept: Map<String, String> = buildMap {
        for ((conceptKey, words) in conceptClusters) {
            for (word in words) {
                put(word, conceptKey)
            }
        }
    }

    fun embedText(
        text: String,
        title: String = "",
        keywords: String = ""
    ): FloatArray {
        val vec = FloatArray(DIMENSION)
        val bodyTokens = tokenizeNormalized(text)
        val titleTokens = tokenizeNormalized(title)
        val keywordTokens = tokenizeNormalized(keywords)

        // 1. Body unigrams + stems + concepts + trigrams
        for (token in bodyTokens) {
            val stem = stemToken(token)
            addSignedFeature(vec, "u:$token", 1.0f)
            if (stem != token) {
                addSignedFeature(vec, "s:$stem", 0.9f)
            }
            tokenToConcept[token]?.let { concept ->
                addSignedFeature(vec, concept, 0.85f)
            } ?: tokenToConcept[stem]?.let { concept ->
                addSignedFeature(vec, concept, 0.75f)
            }
            if (token.length >= 5) {
                addCharTrigrams(vec, token, 0.25f)
            }
        }

        // 2. Adjacent content bigrams for phrase sensitivity
        for (i in 0 until bodyTokens.size - 1) {
            val b1 = stemToken(bodyTokens[i])
            val b2 = stemToken(bodyTokens[i + 1])
            addSignedFeature(vec, "bg:$b1:$b2", 0.8f)
        }

        // 3. Title & keyword boosts
        for (token in titleTokens) {
            val stem = stemToken(token)
            addSignedFeature(vec, "u:$token", 1.8f)
            addSignedFeature(vec, "s:$stem", 1.4f)
        }
        for (token in keywordTokens) {
            val stem = stemToken(token)
            addSignedFeature(vec, "u:$token", 1.5f)
            addSignedFeature(vec, "s:$stem", 1.2f)
        }

        return normalizeL2(vec)
    }

    fun buildEmbedding(chunk: DocumentChunk): DocumentEmbedding {
        val vector = embedText(
            text = chunk.text,
            title = "${chunk.sourceTitle} ${chunk.plantScientificName} ${chunk.section}",
            keywords = chunk.keywords
        )
        return DocumentEmbedding(
            chunkId = chunk.id,
            sourceId = chunk.sourceId,
            vectorBytes = encodeVector(vector),
            dimension = DIMENSION,
            norm = 1f
        )
    }

    fun encodeVector(vector: FloatArray): ByteArray {
        val buffer = ByteBuffer.allocate(vector.size * 4).order(ByteOrder.LITTLE_ENDIAN)
        for (value in vector) {
            buffer.putFloat(value)
        }
        return buffer.array()
    }

    fun decodeVector(bytes: ByteArray): FloatArray {
        if (bytes.size < 4) return FloatArray(DIMENSION)
        val count = bytes.size / 4
        val buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        val result = FloatArray(count)
        for (i in 0 until count) {
            result[i] = buffer.getFloat()
        }
        return result
    }

    fun cosineSimilarity(a: FloatArray, b: FloatArray): Double {
        val len = minOf(a.size, b.size)
        if (len == 0) return 0.0
        var dot = 0.0
        var normA = 0.0
        var normB = 0.0
        for (i in 0 until len) {
            val va = a[i].toDouble()
            val vb = b[i].toDouble()
            dot += va * vb
            normA += va * va
            normB += vb * vb
        }
        if (normA <= 1e-12 || normB <= 1e-12) return 0.0
        return (dot / (sqrt(normA) * sqrt(normB))).coerceIn(-1.0, 1.0)
    }

    fun tokenizeNormalized(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return raw.lowercase(Locale.ROOT)
            .split(Regex("[^a-z0-9]+"))
            .filter { it.length >= 2 && !stopWords.contains(it) }
    }

    fun stemToken(token: String): String {
        if (token.length <= 4) return token
        val rules = listOf(
            "ations" to "at",
            "ation" to "at",
            "ities" to "ity",
            "ically" to "ic",
            "ments" to "ment",
            "ingly" to "",
            "edly" to "",
            "ness" to "",
            "ment" to "",
            "ical" to "ic",
            "ious" to "",
            "eous" to "",
            "able" to "",
            "ible" to "",
            "ings" to "",
            "ing" to "",
            "ies" to "y",
            "ied" to "y",
            "es" to "",
            "ed" to "",
            "ly" to "",
            "s" to ""
        )
        for ((suffix, replacement) in rules) {
            if (token.endsWith(suffix) && token.length - suffix.length + replacement.length >= 3) {
                return token.dropLast(suffix.length) + replacement
            }
        }
        return token
    }

    private fun addCharTrigrams(vec: FloatArray, token: String, weight: Float) {
        val padded = "<$token>"
        for (i in 0..padded.length - 3) {
            val gram = padded.substring(i, i + 3)
            addSignedFeature(vec, "g:$gram", weight)
        }
    }

    private fun addSignedFeature(vec: FloatArray, feature: String, weight: Float) {
        val h1 = fnv1a32(feature)
        val idx = ((h1.toLong() and 0x7FFFFFFFL) % DIMENSION).toInt()
        val sign = if (((h1 ushr 31) and 1) == 0) 1f else -1f
        vec[idx] += sign * weight
    }

    private fun fnv1a32(input: String): Int {
        var hash = -0x7ee3623b // 0x811c9dc5
        for (i in input.indices) {
            hash = hash xor input[i].code
            hash *= 0x01000193
        }
        return hash
    }

    private fun normalizeL2(vec: FloatArray): FloatArray {
        var sumSq = 0.0
        for (v in vec) {
            sumSq += v * v
        }
        if (sumSq <= 1e-12) return vec
        val invNorm = (1.0 / sqrt(sumSq)).toFloat()
        for (i in vec.indices) {
            vec[i] *= invNorm
        }
        return vec
    }
}
