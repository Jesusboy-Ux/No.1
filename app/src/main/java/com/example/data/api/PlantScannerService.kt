package com.example.data.api

import android.graphics.Bitmap
import com.example.data.CuratedKnowledgeBase
import com.example.data.local.ProxyUrlValidation
import com.example.data.local.ScannerPreferences
import com.example.data.model.AlternativeSpeciesCandidate
import com.example.data.model.GeminiVisionCandidateAssessment
import com.example.data.model.IdentificationLabel
import com.example.data.model.IdentificationSourceAttribution
import com.example.data.model.MedicinalPlant
import com.example.data.model.PlantNetCandidateAssessment
import com.example.data.model.PlantOrgan
import com.example.data.model.PlantScanResult
import com.example.data.model.ScannerDisagreement
import com.example.data.model.TaxonomicCrossReference
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.net.SocketTimeoutException
import java.net.URLEncoder
import java.net.UnknownHostException
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit

sealed class ScanServiceStatus {
    object Idle : ScanServiceStatus()
    data class Analyzing(val stepMessage: String) : ScanServiceStatus()
    data class AwaitingFallbackDecision(
        val reasonTitle: String,
        val reasonMessage: String,
        val errorCode: String,
        val partialPlantNetAssessment: PlantNetCandidateAssessment? = null,
        val preservedSpecimenPaths: List<String> = emptyList(),
        val canRetryPlantNet: Boolean = true
    ) : ScanServiceStatus()
    data class Success(val result: PlantScanResult) : ScanServiceStatus()
    data class MissingConfiguration(
        val message: String,
        val availableExternalPortals: List<ExternalBotanicalPortal>
    ) : ScanServiceStatus()
    data class Error(
        val message: String,
        val suggestion: String? = null,
        val canRetry: Boolean = true,
        val partialPlantNetResult: PlantScanResult? = null
    ) : ScanServiceStatus()
}

data class BackendHealthStatus(
    val isChecking: Boolean = false,
    val isReachable: Boolean = false,
    val plantnetConfigured: Boolean = false,
    val geminiVisionConfigured: Boolean = false,
    val statusMessage: String = "Backend proxy status has not been checked."
)

sealed class PlantNetOutcome {
    data class Sufficient(val result: PlantScanResult) : PlantNetOutcome()
    data class Inconclusive(
        val reasonTitle: String,
        val reasonMessage: String,
        val code: String,
        val partialAssessment: PlantNetCandidateAssessment? = null
    ) : PlantNetOutcome()
    data class Failed(
        val errorCode: String,
        val reasonTitle: String,
        val userMessage: String,
        val canRetry: Boolean
    ) : PlantNetOutcome()
}

sealed class GeminiVisionOutcome {
    data class Success(val result: PlantScanResult) : GeminiVisionOutcome()
    data class Failed(
        val errorCode: String,
        val userMessage: String,
        val canRetry: Boolean
    ) : GeminiVisionOutcome()
}

data class ExternalBotanicalPortal(
    val name: String,
    val description: String,
    val url: String,
    val requiresAccount: Boolean = false
)

class PlantScannerService(
    private val client: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .writeTimeout(45, TimeUnit.SECONDS)
        .build(),
    private val baseUrlProvider: () -> String = { "" }
) {

    companion object {
        const val MIN_SUFFICIENT_CONFIDENCE = 0.25
        const val AMBIGUOUS_TIE_CEILING = 0.45
        const val AMBIGUOUS_TIE_GAP = 0.08
        private const val MAX_UPLOAD_DIMENSION_PX = 1600
    }

    val externalPortals = listOf(
        ExternalBotanicalPortal(
            name = "Kew Gardens: Plants of the World Online (POWO)",
            description = "Authoritative global resource on plant taxonomy, native distribution, and botanical synonymy.",
            url = "https://powo.science.kew.org/"
        ),
        ExternalBotanicalPortal(
            name = "Pl@ntNet Citizen Science Portal",
            description = "Global botanical identification project based on herbarium collections and crowdsourced flora.",
            url = "https://identify.plantnet.org/"
        ),
        ExternalBotanicalPortal(
            name = "World Flora Online (WFO)",
            description = "Open-access consortium database mapping all known vascular plant species.",
            url = "https://www.worldfloraonline.org/"
        ),
        ExternalBotanicalPortal(
            name = "GBIF (Global Biodiversity Information Facility)",
            description = "Open access taxonomic backbone and biodiversity occurrence records.",
            url = "https://www.gbif.org/"
        )
    )

    fun hasConfiguredBackendUrl(): Boolean {
        val raw = baseUrlProvider().trim()
        return raw.isNotEmpty() && ScannerPreferences.validateProxyUrl(raw) is ProxyUrlValidation.Valid
    }

    suspend fun checkBackendHealth(overrideUrl: String? = null): BackendHealthStatus = withContext(Dispatchers.IO) {
        val candidateUrl = (overrideUrl ?: baseUrlProvider()).trim()
        val validation = ScannerPreferences.validateProxyUrl(candidateUrl)
        if (validation is ProxyUrlValidation.Invalid) {
            return@withContext BackendHealthStatus(
                isReachable = false,
                statusMessage = validation.reason
            )
        }
        val baseUrl = (validation as ProxyUrlValidation.Valid).normalizedUrl
        val request = Request.Builder()
            .url("$baseUrl/health")
            .header("Accept", "application/json")
            .get()
            .build()

        try {
            client.newCall(request).execute().use { response ->
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    return@withContext BackendHealthStatus(
                        isReachable = false,
                        statusMessage = "Backend responded with HTTP ${response.code}. Verify the deployed service URL."
                    )
                }
                val json = JSONObject(body)
                val providers = json.optJSONObject("providers")
                val pnReady = providers?.optBoolean("plantnetConfigured", false) ?: false
                val geminiReady = providers?.optBoolean("geminiVisionConfigured", false) ?: false

                val statusText = buildString {
                    append("Connected. ")
                    append(if (pnReady) "Pl@ntNet ready" else "Pl@ntNet key missing on server")
                    append(" • ")
                    append(if (geminiReady) "Gemini Vision fallback ready" else "Gemini Vision fallback not configured")
                }
                BackendHealthStatus(
                    isReachable = true,
                    plantnetConfigured = pnReady,
                    geminiVisionConfigured = geminiReady,
                    statusMessage = statusText
                )
            }
        } catch (e: Exception) {
            BackendHealthStatus(
                isReachable = false,
                statusMessage = mapConnectionFailureMessage(e)
            )
        }
    }

    suspend fun identifyWithPlantNetProxy(
        photos: List<Pair<Bitmap, PlantOrgan>>,
        preservedPaths: List<String> = emptyList(),
        lang: String = "en",
        project: String = "all",
        onProgress: ((String) -> Unit)? = null
    ): PlantNetOutcome = withContext(Dispatchers.IO) {
        if (photos.isEmpty()) {
            return@withContext PlantNetOutcome.Failed(
                errorCode = "NO_PHOTOS",
                reasonTitle = "No Specimen Photograph Provided",
                userMessage = "Add at least one clear plant photograph before starting identification.",
                canRetry = false
            )
        }

        val validation = ScannerPreferences.validateProxyUrl(baseUrlProvider())
        if (validation is ProxyUrlValidation.Invalid) {
            return@withContext PlantNetOutcome.Failed(
                errorCode = "PROXY_URL_MISSING",
                reasonTitle = "Backend Proxy URL Required",
                userMessage = validation.reason,
                canRetry = false
            )
        }
        val baseUrl = (validation as ProxyUrlValidation.Valid).normalizedUrl

        onProgress?.invoke("Preparing specimen photographs for secure upload...")
        val multipartBody = buildMultipartImageBody(photos)

        onProgress?.invoke("Submitting specimen to Green AI Pl@ntNet proxy...")
        val endpoint = "$baseUrl/api/v1/plantnet/identify?lang=${URLEncoder.encode(lang, "UTF-8")}&project=${URLEncoder.encode(project, "UTF-8")}"
        val request = Request.Builder()
            .url(endpoint)
            .header("Accept", "application/json")
            .post(multipartBody)
            .build()

        val responseCode: Int
        val responseBody: String
        try {
            client.newCall(request).execute().use { response ->
                responseCode = response.code
                responseBody = response.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            return@withContext PlantNetOutcome.Failed(
                errorCode = if (e is SocketTimeoutException) "NETWORK_TIMEOUT" else "NETWORK_ERROR",
                reasonTitle = "Pl@ntNet Service Unreachable",
                userMessage = mapConnectionFailureMessage(e),
                canRetry = true
            )
        }

        if (responseCode !in 200..299) {
            val errorJson = tryParseJson(responseBody)
            val code = errorJson?.optString("errorCode", "HTTP_$responseCode").orEmpty()
            val message = sanitizeBackendErrorMessage(
                rawCode = code,
                rawMessage = errorJson?.optString("message", "").orEmpty(),
                statusCode = responseCode,
                providerLabel = "Pl@ntNet"
            )
            val retryable = errorJson?.optBoolean("retryable", responseCode in setOf(429, 502, 503, 504))
                ?: (responseCode in setOf(429, 502, 503, 504))
            return@withContext PlantNetOutcome.Failed(
                errorCode = code.ifBlank { "HTTP_$responseCode" },
                reasonTitle = when (code) {
                    "PLANTNET_NOT_CONFIGURED" -> "Pl@ntNet Server Key Missing"
                    "RATE_LIMITED", "UPSTREAM_QUOTA_OR_FORBIDDEN" -> "Pl@ntNet Quota or Rate Limit Reached"
                    "UPSTREAM_TIMEOUT" -> "Pl@ntNet Request Timed Out"
                    else -> "Pl@ntNet Identification Unavailable"
                },
                userMessage = message,
                canRetry = retryable
            )
        }

        val json = tryParseJson(responseBody) ?: return@withContext PlantNetOutcome.Failed(
            errorCode = "INVALID_RESPONSE",
            reasonTitle = "Unexpected Backend Response",
            userMessage = "Green AI received an unreadable response from the Pl@ntNet proxy.",
            canRetry = true
        )

        val evaluation = evaluatePlantNetJson(json, photos)
        if (evaluation.isSufficient && evaluation.assessment != null) {
            onProgress?.invoke("Cross-checking Pl@ntNet match with Kew POWO & GBIF...")
            val taxRef = crossCheckTaxonomy(evaluation.assessment.scientificName)
            val curatedMatch = findCuratedMatch(evaluation.assessment.scientificName)
            val result = buildPlantNetOnlyResult(
                assessment = evaluation.assessment,
                photos = photos,
                preservedPaths = preservedPaths,
                taxonomicRef = taxRef,
                curatedMatch = curatedMatch,
                isUncertainOverride = false
            )
            return@withContext PlantNetOutcome.Sufficient(result)
        }

        return@withContext PlantNetOutcome.Inconclusive(
            reasonTitle = evaluation.reasonTitle ?: "Pl@ntNet Result Inconclusive",
            reasonMessage = evaluation.reasonMessage ?: "Pl@ntNet could not return a sufficiently reliable species identification.",
            code = evaluation.code,
            partialAssessment = evaluation.assessment
        )
    }

    suspend fun identifyWithGeminiVisionProxy(
        photos: List<Pair<Bitmap, PlantOrgan>>,
        priorPlantNetAssessment: PlantNetCandidateAssessment? = null,
        preservedPaths: List<String> = emptyList(),
        wasAutomaticFallback: Boolean = false,
        automaticFallbackReason: String? = null,
        onProgress: ((String) -> Unit)? = null
    ): GeminiVisionOutcome = withContext(Dispatchers.IO) {
        val validation = ScannerPreferences.validateProxyUrl(baseUrlProvider())
        if (validation is ProxyUrlValidation.Invalid) {
            return@withContext GeminiVisionOutcome.Failed(
                errorCode = "PROXY_URL_MISSING",
                userMessage = validation.reason,
                canRetry = false
            )
        }
        val baseUrl = (validation as ProxyUrlValidation.Valid).normalizedUrl

        onProgress?.invoke("Preparing specimen images for Gemini Vision morphological analysis...")
        val multipartBody = buildMultipartImageBody(photos)

        onProgress?.invoke("Running single-pass AI visual morphology analysis (Gemini Vision)...")
        val request = Request.Builder()
            .url("$baseUrl/api/v1/gemini/identify")
            .header("Accept", "application/json")
            .post(multipartBody)
            .build()

        val responseCode: Int
        val responseBody: String
        try {
            client.newCall(request).execute().use { response ->
                responseCode = response.code
                responseBody = response.body?.string().orEmpty()
            }
        } catch (e: Exception) {
            return@withContext GeminiVisionOutcome.Failed(
                errorCode = if (e is SocketTimeoutException) "NETWORK_TIMEOUT" else "NETWORK_ERROR",
                userMessage = mapConnectionFailureMessage(e),
                canRetry = true
            )
        }

        if (responseCode !in 200..299) {
            val errorJson = tryParseJson(responseBody)
            val code = errorJson?.optString("errorCode", "HTTP_$responseCode").orEmpty()
            val message = sanitizeBackendErrorMessage(
                rawCode = code,
                rawMessage = errorJson?.optString("message", "").orEmpty(),
                statusCode = responseCode,
                providerLabel = "Gemini Vision"
            )
            val retryable = errorJson?.optBoolean("retryable", responseCode in setOf(429, 502, 503, 504))
                ?: (responseCode in setOf(429, 502, 503, 504))
            return@withContext GeminiVisionOutcome.Failed(
                errorCode = code.ifBlank { "HTTP_$responseCode" },
                userMessage = message,
                canRetry = retryable
            )
        }

        val json = tryParseJson(responseBody) ?: return@withContext GeminiVisionOutcome.Failed(
            errorCode = "INVALID_RESPONSE",
            userMessage = "Received an unreadable response from the Gemini Vision proxy.",
            canRetry = true
        )

        val candidateObj = json.optJSONObject("candidate") ?: return@withContext GeminiVisionOutcome.Failed(
            errorCode = "INVALID_RESPONSE",
            userMessage = "Gemini Vision did not return structured candidate data.",
            canRetry = true
        )

        val modelName = json.optString("model", "Gemini Vision")
        val geminiAssessment = parseGeminiCandidate(candidateObj, modelName)

        // Cross-check taxonomy for the primary display species (never claiming confirmation)
        val lookupSpecies = when {
            !isUnknownSpecies(geminiAssessment.scientificName) -> geminiAssessment.scientificName
            priorPlantNetAssessment != null && !isUnknownSpecies(priorPlantNetAssessment.scientificName) ->
                priorPlantNetAssessment.scientificName
            else -> ""
        }

        onProgress?.invoke("Cross-checking candidate name against Kew POWO & GBIF...")
        val taxRef = if (lookupSpecies.isNotBlank()) crossCheckTaxonomy(lookupSpecies) else null
        val curatedMatch = if (lookupSpecies.isNotBlank()) findCuratedMatch(lookupSpecies) else null

        val hasPriorPlantNet = priorPlantNetAssessment != null &&
            !isUnknownSpecies(priorPlantNetAssessment.scientificName)

        val attribution = if (hasPriorPlantNet) {
            IdentificationSourceAttribution.PLANTNET_SUPPLEMENTED_BY_GEMINI
        } else {
            IdentificationSourceAttribution.GEMINI_VISION_ONLY
        }

        val disagreement = if (hasPriorPlantNet && !isUnknownSpecies(geminiAssessment.scientificName)) {
            detectDisagreement(
                plantNetName = priorPlantNetAssessment!!.scientificName,
                geminiName = geminiAssessment.scientificName
            )
        } else {
            null
        }

        val primaryLabel = when {
            disagreement?.hasDisagreement == true -> IdentificationLabel.UNCERTAIN_IDENTIFICATION
            geminiAssessment.isUncertain || isUnknownSpecies(geminiAssessment.scientificName) ->
                IdentificationLabel.UNCERTAIN_IDENTIFICATION
            taxRef != null -> IdentificationLabel.CROSS_REFERENCE_FOUND
            else -> IdentificationLabel.IDENTIFICATION_SUGGESTED
        }

        val fallbackNotice = if (wasAutomaticFallback) {
            val why = automaticFallbackReason?.takeIf { it.isNotBlank() }
                ?: "Pl@ntNet did not return a sufficiently reliable match."
            "Automatic fallback activated: $why Gemini Vision was automatically queried as a secondary visual aid. Outputs remain unmerged and require verification."
        } else {
            null
        }

        val displayScientificName = when {
            !isUnknownSpecies(geminiAssessment.scientificName) -> geminiAssessment.scientificName
            hasPriorPlantNet -> priorPlantNetAssessment!!.scientificName
            else -> "Unknown Specimen"
        }

        val displayFamily = geminiAssessment.family.ifBlank {
            priorPlantNetAssessment?.family?.ifBlank { "Unidentified" } ?: "Unidentified"
        }
        val displayGenus = geminiAssessment.genus.ifBlank {
            priorPlantNetAssessment?.genus.orEmpty()
        }

        val result = PlantScanResult(
            id = UUID.randomUUID().toString(),
            primaryScientificName = displayScientificName,
            authorship = geminiAssessment.authorship ?: priorPlantNetAssessment?.authorship,
            family = displayFamily,
            genus = displayGenus,
            commonNames = geminiAssessment.commonNames.ifEmpty {
                priorPlantNetAssessment?.commonNames.orEmpty()
            },
            observedOrgans = photos.map { it.second },
            identificationService = attribution.displayText,
            sourceAttribution = attribution,
            sourceAttributionLabel = attribution.displayText,
            automaticFallbackNotice = fallbackNotice,
            confidenceScore = priorPlantNetAssessment?.confidenceScore,
            confidenceDocumentation = priorPlantNetAssessment?.confidenceDocumentation,
            primaryLabel = primaryLabel,
            morphologicalObservations = geminiAssessment.morphologicalObservations,
            taxonomicReference = taxRef,
            alternatives = geminiAssessment.alternatives,
            plantNetAssessment = priorPlantNetAssessment,
            geminiVisionAssessment = geminiAssessment,
            disagreement = disagreement,
            preservedSpecimenPaths = preservedPaths,
            curatedMonographMatch = curatedMatch
        )

        return@withContext GeminiVisionOutcome.Success(result)
    }

    suspend fun buildPartialPlantNetResult(
        assessment: PlantNetCandidateAssessment,
        photos: List<Pair<Bitmap, PlantOrgan>>,
        preservedPaths: List<String> = emptyList()
    ): PlantScanResult = withContext(Dispatchers.IO) {
        val taxRef = if (!isUnknownSpecies(assessment.scientificName)) {
            crossCheckTaxonomy(assessment.scientificName)
        } else null
        val curatedMatch = if (!isUnknownSpecies(assessment.scientificName)) {
            findCuratedMatch(assessment.scientificName)
        } else null
        buildPlantNetOnlyResult(
            assessment = assessment,
            photos = photos,
            preservedPaths = preservedPaths,
            taxonomicRef = taxRef,
            curatedMatch = curatedMatch,
            isUncertainOverride = !assessment.isSufficient
        )
    }

    internal data class PlantNetEvaluation(
        val isSufficient: Boolean,
        val code: String,
        val reasonTitle: String? = null,
        val reasonMessage: String? = null,
        val assessment: PlantNetCandidateAssessment? = null
    )

    internal fun evaluatePlantNetJson(
        json: JSONObject,
        photos: List<Pair<Bitmap, PlantOrgan>> = emptyList()
    ): PlantNetEvaluation {
        val resultsArray = json.optJSONArray("results")
        val remainingQuota = if (json.has("remainingIdentificationRequests") && !json.isNull("remainingIdentificationRequests")) {
            json.optInt("remainingIdentificationRequests")
        } else {
            null
        }

        if (resultsArray == null || resultsArray.length() == 0) {
            return PlantNetEvaluation(
                isSufficient = false,
                code = "NO_MATCH",
                reasonTitle = "No Matching Species Found by Pl@ntNet",
                reasonMessage = "Pl@ntNet returned no matching species for the submitted specimen photograph(s). Lighting, blur, background clutter, or missing flowers/fruits can prevent a match.",
                assessment = null
            )
        }

        val topMatch = resultsArray.getJSONObject(0)
        val topScore = topMatch.optDouble("score", 0.0)
        val topSpecies = topMatch.optJSONObject("species") ?: JSONObject()
        val scientificNameWithAuthor = topSpecies.optString("scientificName", "")
        val scientificNameWithoutAuthor = topSpecies
            .optString("scientificNameWithoutAuthor", scientificNameWithAuthor)
            .trim()
        val authorship = topSpecies.optString("scientificNameAuthorship", "").trim().ifBlank { null }
        val familyName = extractTaxonName(topSpecies, "family")
        val genusName = extractTaxonName(topSpecies, "genus")

        val commonNames = mutableListOf<String>()
        val cnArray = topSpecies.optJSONArray("commonNames")
        if (cnArray != null) {
            for (i in 0 until cnArray.length()) {
                val name = cnArray.optString(i, "").trim()
                if (name.isNotBlank()) commonNames.add(name)
            }
        }

        val alternatives = mutableListOf<AlternativeSpeciesCandidate>()
        var secondScore: Double? = null
        for (i in 1 until minOf(resultsArray.length(), 4)) {
            val altObj = resultsArray.optJSONObject(i) ?: continue
            val altScore = altObj.optDouble("score", 0.0)
            if (i == 1) secondScore = altScore
            val altSpecies = altObj.optJSONObject("species") ?: continue
            val altName = altSpecies.optString("scientificNameWithoutAuthor", altSpecies.optString("scientificName", "")).trim()
            val altFamily = extractTaxonName(altSpecies, "family")
            val altCommon = mutableListOf<String>()
            val altCnArray = altSpecies.optJSONArray("commonNames")
            if (altCnArray != null) {
                for (j in 0 until altCnArray.length()) {
                    val cn = altCnArray.optString(j, "").trim()
                    if (cn.isNotBlank()) altCommon.add(cn)
                }
            }
            if (altName.isNotBlank()) {
                alternatives.add(
                    AlternativeSpeciesCandidate(
                        scientificName = altName,
                        commonNames = altCommon,
                        family = altFamily,
                        scorePercentage = altScore * 100.0,
                        scoreMeaning = "Pl@ntNet visual similarity score: ${(altScore * 100).toInt()}%",
                        reasoning = "Alternative candidate returned by Pl@ntNet."
                    )
                )
            }
        }

        val missingSpecies = scientificNameWithoutAuthor.isBlank() || isUnknownSpecies(scientificNameWithoutAuthor)
        val missingTaxonomy = familyName.isBlank() && genusName.isBlank()
        val isLowConfidence = topScore < MIN_SUFFICIENT_CONFIDENCE
        val isCloseTie = topScore < AMBIGUOUS_TIE_CEILING &&
            secondScore != null &&
            (topScore - secondScore) < AMBIGUOUS_TIE_GAP

        val insufficiency: Triple<String, String, String>? = when {
            missingSpecies -> Triple(
                "INCOMPLETE_TAXONOMY",
                "Pl@ntNet Taxonomic Name Missing",
                "Pl@ntNet returned a response without a usable scientific species name."
            )
            isLowConfidence -> Triple(
                "LOW_CONFIDENCE",
                "Low Pl@ntNet Similarity Score (${(topScore * 100).toInt()}%)",
                "Pl@ntNet's top candidate ($scientificNameWithoutAuthor) scored only ${(topScore * 100).toInt()}%, below the ${(MIN_SUFFICIENT_CONFIDENCE * 100).toInt()}% threshold for reliable botanical narrowing."
            )
            isCloseTie -> Triple(
                "AMBIGUOUS_TIE",
                "Ambiguous Pl@ntNet Candidates",
                "Pl@ntNet returned closely tied scores between $scientificNameWithoutAuthor (${(topScore * 100).toInt()}%) and ${alternatives.firstOrNull()?.scientificName ?: "a lookalike"} (${((secondScore ?: 0.0) * 100).toInt()}%)."
            )
            missingTaxonomy -> Triple(
                "INCOMPLETE_TAXONOMY",
                "Incomplete Pl@ntNet Taxonomic Metadata",
                "Pl@ntNet proposed '$scientificNameWithoutAuthor' (${(topScore * 100).toInt()}%), but family and genus metadata were missing."
            )
            else -> null
        }

        val confidenceDoc = "Pl@ntNet visual similarity score: ${(topScore * 100).toInt()}% across ${photos.size.coerceAtLeast(1)} photo(s). Visual similarity reflects morphological likeness in reference images, not definitive taxonomic proof."

        val assessment = PlantNetCandidateAssessment(
            scientificName = scientificNameWithoutAuthor.ifBlank { "Unknown Species" },
            authorship = authorship,
            family = familyName.ifBlank { "Unspecified" },
            genus = genusName,
            commonNames = commonNames,
            confidenceScore = topScore,
            confidenceDocumentation = confidenceDoc,
            alternatives = alternatives,
            isSufficient = insufficiency == null,
            insufficiencyReason = insufficiency?.third,
            remainingDailyQuota = remainingQuota
        )

        return if (insufficiency == null) {
            PlantNetEvaluation(
                isSufficient = true,
                code = "SUFFICIENT",
                assessment = assessment
            )
        } else {
            PlantNetEvaluation(
                isSufficient = false,
                code = insufficiency.first,
                reasonTitle = insufficiency.second,
                reasonMessage = insufficiency.third,
                assessment = assessment
            )
        }
    }

    internal fun detectDisagreement(plantNetName: String, geminiName: String): ScannerDisagreement {
        val normPn = normalizeBinomial(plantNetName)
        val normGem = normalizeBinomial(geminiName)
        val differs = normPn.isNotBlank() && normGem.isNotBlank() && normPn != normGem
        return ScannerDisagreement(
            hasDisagreement = differs,
            plantNetScientificName = plantNetName,
            geminiScientificName = geminiName,
            explanation = if (differs) {
                "Pl@ntNet suggested '$plantNetName' whereas Gemini Vision suggested '$geminiName'. Neither output should be assumed correct without checking Kew POWO, GBIF, or physical voucher traits."
            } else {
                ""
            }
        )
    }

    private fun buildPlantNetOnlyResult(
        assessment: PlantNetCandidateAssessment,
        photos: List<Pair<Bitmap, PlantOrgan>>,
        preservedPaths: List<String>,
        taxonomicRef: TaxonomicCrossReference?,
        curatedMatch: MedicinalPlant?,
        isUncertainOverride: Boolean
    ): PlantScanResult {
        val label = when {
            isUncertainOverride || !assessment.isSufficient -> IdentificationLabel.UNCERTAIN_IDENTIFICATION
            taxonomicRef != null -> IdentificationLabel.CROSS_REFERENCE_FOUND
            else -> IdentificationLabel.IDENTIFICATION_SUGGESTED
        }
        val attribution = IdentificationSourceAttribution.PLANTNET_ONLY
        val obsText = buildString {
            append("Identified via Pl@ntNet optical specimen analysis across ${photos.size} tagged photograph(s)")
            if (photos.isNotEmpty()) {
                append(" (${photos.joinToString { it.second.label }})")
            }
            append(".")
            assessment.insufficiencyReason?.let {
                append("\n\nPl@ntNet Assessment Note: $it")
            }
        }
        return PlantScanResult(
            id = UUID.randomUUID().toString(),
            primaryScientificName = assessment.scientificName,
            authorship = assessment.authorship,
            family = assessment.family,
            genus = assessment.genus,
            commonNames = assessment.commonNames,
            observedOrgans = photos.map { it.second },
            identificationService = attribution.displayText,
            sourceAttribution = attribution,
            sourceAttributionLabel = attribution.displayText,
            confidenceScore = assessment.confidenceScore,
            confidenceDocumentation = assessment.confidenceDocumentation,
            primaryLabel = label,
            morphologicalObservations = obsText,
            taxonomicReference = taxonomicRef,
            alternatives = assessment.alternatives,
            plantNetAssessment = assessment,
            geminiVisionAssessment = null,
            disagreement = null,
            preservedSpecimenPaths = preservedPaths,
            curatedMonographMatch = curatedMatch
        )
    }

    private fun parseGeminiCandidate(
        candidateObj: JSONObject,
        modelName: String
    ): GeminiVisionCandidateAssessment {
        val scientificName = candidateObj.optString("scientificName", "Unknown Specimen").trim()
        val authorship = candidateObj.optString("authorship", "").trim().ifBlank { null }
        val genus = candidateObj.optString("genus", "").trim()
        val family = candidateObj.optString("family", "").trim().ifBlank { "Unspecified" }
        val observations = candidateObj.optString(
            "morphologicalObservations",
            "Visible botanical morphology analyzed."
        ).trim()
        val isUncertain = candidateObj.optBoolean("isUncertain", true)
        val uncertaintyReason = candidateObj.optString("uncertaintyReason", "").trim()

        val commonNames = mutableListOf<String>()
        val cnArray = candidateObj.optJSONArray("commonNames")
        if (cnArray != null) {
            for (i in 0 until cnArray.length()) {
                val cn = cnArray.optString(i, "").trim()
                if (cn.isNotBlank()) commonNames.add(cn)
            }
        }

        val alternatives = mutableListOf<AlternativeSpeciesCandidate>()
        val altArray = candidateObj.optJSONArray("plausibleAlternatives")
        if (altArray != null) {
            for (i in 0 until altArray.length()) {
                val item = altArray.optJSONObject(i) ?: continue
                val altName = item.optString("scientificName", "").trim()
                if (altName.isBlank()) continue
                val altCn = mutableListOf<String>()
                val altCnArr = item.optJSONArray("commonNames")
                if (altCnArr != null) {
                    for (j in 0 until altCnArr.length()) {
                        val s = altCnArr.optString(j, "").trim()
                        if (s.isNotBlank()) altCn.add(s)
                    }
                }
                alternatives.add(
                    AlternativeSpeciesCandidate(
                        scientificName = altName,
                        commonNames = altCn,
                        family = item.optString("family", "").trim(),
                        reasoning = item.optString("reasoning", "").trim()
                    )
                )
            }
        }

        return GeminiVisionCandidateAssessment(
            scientificName = scientificName,
            authorship = authorship,
            family = family,
            genus = genus,
            commonNames = commonNames,
            morphologicalObservations = observations,
            isUncertain = isUncertain,
            uncertaintyReason = uncertaintyReason,
            modelName = modelName,
            alternatives = alternatives
        )
    }

    private fun buildMultipartImageBody(photos: List<Pair<Bitmap, PlantOrgan>>): MultipartBody {
        val builder = MultipartBody.Builder().setType(MultipartBody.FORM)
        photos.forEachIndexed { idx, (bitmap, organ) ->
            val scaled = scaleBitmapIfNeeded(bitmap)
            val bos = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 85, bos)
            val bytes = bos.toByteArray()
            builder.addFormDataPart(
                "images",
                "specimen_${idx + 1}.jpg",
                bytes.toRequestBody("image/jpeg".toMediaType())
            )
            builder.addFormDataPart("organs", organ.apiValue)
        }
        return builder.build()
    }

    private fun scaleBitmapIfNeeded(bitmap: Bitmap): Bitmap {
        val maxDim = maxOf(bitmap.width, bitmap.height)
        if (maxDim <= MAX_UPLOAD_DIMENSION_PX) return bitmap
        val ratio = MAX_UPLOAD_DIMENSION_PX.toFloat() / maxDim.toFloat()
        return Bitmap.createScaledBitmap(
            bitmap,
            (bitmap.width * ratio).toInt().coerceAtLeast(1),
            (bitmap.height * ratio).toInt().coerceAtLeast(1),
            true
        )
    }

    private fun extractTaxonName(speciesObj: JSONObject, key: String): String {
        val obj = speciesObj.optJSONObject(key)
        if (obj != null) {
            return obj.optString("scientificNameWithoutAuthor", obj.optString("scientificName", "")).trim()
        }
        return speciesObj.optString(key, "").trim()
    }

    private fun normalizeBinomial(name: String): String {
        val parts = name.lowercase(Locale.ROOT)
            .replace(Regex("[^a-z\\s-]"), " ")
            .trim()
            .split(Regex("\\s+"))
            .filter { it.isNotBlank() }
        return if (parts.size >= 2) "${parts[0]} ${parts[1]}" else parts.firstOrNull().orEmpty()
    }

    private fun isUnknownSpecies(name: String): Boolean {
        val lower = name.trim().lowercase(Locale.ROOT)
        return lower.isBlank() ||
            lower.contains("unknown") ||
            lower.contains("unidentified") ||
            lower == "none"
    }

    private fun tryParseJson(raw: String): JSONObject? {
        if (raw.isBlank()) return null
        return try {
            JSONObject(raw)
        } catch (_: Exception) {
            null
        }
    }

    private fun sanitizeBackendErrorMessage(
        rawCode: String,
        rawMessage: String,
        statusCode: Int,
        providerLabel: String
    ): String {
        return when (rawCode) {
            "PLANTNET_NOT_CONFIGURED" ->
                "Pl@ntNet identification is not configured on the backend server yet. Add PLANTNET_API_KEY in your backend hosting environment."
            "GEMINI_NOT_CONFIGURED" ->
                "Gemini Vision fallback is not configured on the backend server. Add GEMINI_API_KEY in your backend hosting environment to enable it."
            "UPSTREAM_AUTH_ERROR" ->
                "The backend server's $providerLabel API credentials were rejected. Verify the server environment configuration."
            "UPSTREAM_QUOTA_OR_FORBIDDEN" ->
                "$providerLabel API quota or permission limit has been reached for the configured backend service."
            "RATE_LIMITED" ->
                "Rate limit reached ($providerLabel). Please wait briefly before submitting another request."
            "PAYLOAD_TOO_LARGE" ->
                "Specimen image upload exceeded the size limit. Try fewer or smaller photographs."
            "UNSUPPORTED_MEDIA_TYPE" ->
                "One or more uploaded files could not be validated as JPEG or PNG images."
            "UPSTREAM_TIMEOUT" ->
                "The $providerLabel service timed out while analyzing your specimen. You can retry manually."
            else -> when {
                rawMessage.isNotBlank() && !rawMessage.contains("api-key", ignoreCase = true) && !rawMessage.contains("key=", ignoreCase = true) ->
                    rawMessage
                statusCode == 503 ->
                    "$providerLabel backend service is temporarily unavailable or unconfigured."
                else ->
                    "$providerLabel identification failed (HTTP $statusCode). Please check your connection or try manual taxonomic lookup."
            }
        }
    }

    private fun mapConnectionFailureMessage(e: Exception): String {
        return when (e) {
            is SocketTimeoutException ->
                "Connection to the Green AI backend proxy timed out. Verify the server is awake and check your network."
            is UnknownHostException ->
                "Could not resolve the backend proxy host address. Check the configured URL and your internet connection."
            is IOException ->
                "Network interruption while communicating with the Green AI backend proxy. Please check your connection."
            else ->
                "Unable to reach the Green AI backend proxy. Please verify the URL and network connection."
        }
    }

    suspend fun crossCheckTaxonomy(scientificName: String): TaxonomicCrossReference? = withContext(Dispatchers.IO) {
        if (isUnknownSpecies(scientificName)) return@withContext null

        try {
            val encoded = URLEncoder.encode(scientificName, "UTF-8")
            val url = "https://api.gbif.org/v1/species/match?name=$encoded"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", "GreenAI-BotanicalResearch/1.0")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return@withContext null
                val body = response.body?.string() ?: return@withContext null
                val json = JSONObject(body)

                val matchType = json.optString("matchType", "NONE")
                if (matchType == "NONE") return@withContext null

                val usageKey = json.optInt("usageKey", 0)
                val matchedScientific = json.optString("scientificName", scientificName)
                val canonicalName = json.optString("canonicalName", scientificName)
                val status = json.optString("status", "ACCEPTED")
                val rank = json.optString("rank", "SPECIES")
                val family = json.optString("family", "")
                val genus = json.optString("genus", "")
                val confidence = json.optInt("confidence", 90)

                val queryEnc = URLEncoder.encode(canonicalName, "UTF-8")

                TaxonomicCrossReference(
                    matchedScientificName = matchedScientific,
                    canonicalName = canonicalName,
                    taxonomicStatus = status,
                    rank = rank,
                    family = family,
                    genus = genus,
                    sourceName = "GBIF Backbone Taxonomy & Kew POWO",
                    powoUrl = "https://powo.science.kew.org/results?q=$queryEnc",
                    worldFloraOnlineUrl = "https://www.worldfloraonline.org/search?query=$queryEnc",
                    gbifUrl = if (usageKey > 0) "https://www.gbif.org/species/$usageKey" else "https://www.gbif.org/species/search?q=$queryEnc",
                    matchType = matchType,
                    confidence = confidence
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun findCuratedMatch(scientificName: String): MedicinalPlant? {
        val clean = scientificName.lowercase(Locale.ROOT).trim()
        if (clean.isBlank()) return null
        return CuratedKnowledgeBase.curatedPlants.firstOrNull {
            it.scientificName.lowercase(Locale.ROOT).contains(clean) ||
                clean.contains(it.scientificName.lowercase(Locale.ROOT)) ||
                it.commonNames.any { cn: String -> clean.contains(cn.lowercase(Locale.ROOT)) }
        }
    }
}
