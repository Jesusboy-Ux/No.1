package com.example

import android.content.Context
import android.graphics.Bitmap
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.api.PlantScannerService
import com.example.data.api.ScanServiceStatus
import com.example.data.local.AppDatabase
import com.example.data.local.ProxyUrlValidation
import com.example.data.local.ScannerPreferences
import com.example.data.model.IdentificationLabel
import com.example.data.model.IdentificationSourceAttribution
import com.example.data.model.PlantOrgan
import com.example.data.model.ScannerFallbackMode
import com.example.data.repository.PlantRepository
import com.example.ui.viewmodel.GreenAiViewModel
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.json.JSONArray
import org.json.JSONObject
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
import java.net.InetSocketAddress
import java.util.concurrent.atomic.AtomicInteger

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class PlantScannerIntegrationTest {

    private lateinit var context: Context
    private lateinit var database: AppDatabase
    private lateinit var repository: PlantRepository
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        context = ApplicationProvider.getApplicationContext()
        database = Room.inMemoryDatabaseBuilder(context, AppDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = PlantRepository(database)
    }

    @After
    fun tearDown() {
        database.close()
        java.io.File(context.filesDir, "scan_records").deleteRecursively()
        Dispatchers.resetMain()
    }

    @Test
    fun `BuildConfig does not contain PLANTNET_API_KEY and URL validator enforces HTTPS for remote hosts`() {
        val hasPlantNetKeyField = BuildConfig::class.java.fields.any { it.name == "PLANTNET_API_KEY" }
        assertFalse("PLANTNET_API_KEY must NEVER be compiled into BuildConfig", hasPlantNetKeyField)

        assertTrue(ScannerPreferences.validateProxyUrl("https://green-ai-proxy.run.app/") is ProxyUrlValidation.Valid)
        assertTrue(ScannerPreferences.validateProxyUrl("http://10.0.2.2:8080") is ProxyUrlValidation.Valid)
        assertTrue(ScannerPreferences.validateProxyUrl("http://insecure-remote.example.com") is ProxyUrlValidation.Invalid)
    }

    @Test
    fun `evaluatePlantNetJson flags empty, low-score, and close-tie responses as insufficient`() {
        val service = PlantScannerService()

        val emptyEval = service.evaluatePlantNetJson(JSONObject().put("results", JSONArray()))
        assertFalse(emptyEval.isSufficient)
        assertEquals("NO_MATCH", emptyEval.code)

        val lowScoreJson = JSONObject().put(
            "results",
            JSONArray().put(
                JSONObject()
                    .put("score", 0.14)
                    .put(
                        "species",
                        JSONObject()
                            .put("scientificNameWithoutAuthor", "Vernonia amygdalina")
                            .put("family", JSONObject().put("scientificNameWithoutAuthor", "Asteraceae"))
                            .put("genus", JSONObject().put("scientificNameWithoutAuthor", "Vernonia"))
                    )
            )
        )
        val lowEval = service.evaluatePlantNetJson(lowScoreJson)
        assertFalse(lowEval.isSufficient)
        assertEquals("LOW_CONFIDENCE", lowEval.code)
        assertNotNull(lowEval.assessment)

        val closeTieJson = JSONObject().put(
            "results",
            JSONArray()
                .put(
                    JSONObject()
                        .put("score", 0.36)
                        .put(
                            "species",
                            JSONObject()
                                .put("scientificNameWithoutAuthor", "Species alpha")
                                .put("family", JSONObject().put("scientificNameWithoutAuthor", "Asteraceae"))
                        )
                )
                .put(
                    JSONObject()
                        .put("score", 0.33)
                        .put(
                            "species",
                            JSONObject()
                                .put("scientificNameWithoutAuthor", "Species beta")
                                .put("family", JSONObject().put("scientificNameWithoutAuthor", "Asteraceae"))
                        )
                )
        )
        val tieEval = service.evaluatePlantNetJson(closeTieJson)
        assertFalse(tieEval.isSufficient)
        assertEquals("AMBIGUOUS_TIE", tieEval.code)
    }

    @Test
    fun `researcher-controlled mode pauses for decision and keeps differing Pl@ntNet and Gemini results separate`() = runTest {
        val plantNetCalls = AtomicInteger(0)
        val geminiCalls = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/plantnet/identify") { exchange ->
            plantNetCalls.incrementAndGet()
            val body = JSONObject()
                .put("ok", true)
                .put(
                    "results",
                    JSONArray().put(
                        JSONObject()
                            .put("score", 0.16) // Inconclusive (< 0.25)
                            .put(
                                "species",
                                JSONObject()
                                    .put("scientificNameWithoutAuthor", "Vernonia amygdalina")
                                    .put("genus", JSONObject().put("scientificNameWithoutAuthor", "Vernonia"))
                                    .put("family", JSONObject().put("scientificNameWithoutAuthor", "Asteraceae"))
                                    .put("commonNames", JSONArray().put("Bitter leaf"))
                            )
                    )
                ).toString().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/gemini/identify") { exchange ->
            geminiCalls.incrementAndGet()
            val body = JSONObject()
                .put("ok", true)
                .put("model", "gemini-2.5-flash")
                .put(
                    "candidate",
                    JSONObject()
                        .put("scientificName", "Ocimum gratissimum")
                        .put("genus", "Ocimum")
                        .put("family", "Lamiaceae")
                        .put("commonNames", JSONArray().put("African basil"))
                        .put("morphologicalObservations", "Opposite ovate serrated leaves.")
                        .put("isUncertain", true)
                        .put("uncertaintyReason", "No floral spikes present.")
                        .put("plausibleAlternatives", JSONArray())
                ).toString().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val service = PlantScannerService(baseUrlProvider = { baseUrl })
            val viewModel = GreenAiViewModel(repository, context, service)
            viewModel.setScannerFallbackMode(ScannerFallbackMode.RESEARCHER_CONTROLLED)
            viewModel.addScannedPhoto(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), PlantOrgan.LEAF)

            viewModel.submitPlantForIdentification()
            awaitUntil { viewModel.scannerStatus.value is ScanServiceStatus.AwaitingFallbackDecision }

            assertEquals(1, plantNetCalls.get())
            assertEquals(0, geminiCalls.get())
            assertTrue(viewModel.scannerStatus.value is ScanServiceStatus.AwaitingFallbackDecision)

            // Researcher chooses Gemini Vision fallback
            viewModel.tryGeminiVisionFallback()
            awaitUntil { viewModel.scannerStatus.value is ScanServiceStatus.Success }

            assertEquals(1, plantNetCalls.get())
            assertEquals(1, geminiCalls.get())

            val success = viewModel.scannerStatus.value as ScanServiceStatus.Success
            val result = success.result
            assertEquals(IdentificationSourceAttribution.PLANTNET_SUPPLEMENTED_BY_GEMINI, result.sourceAttribution)
            assertEquals("Pl@ntNet result supplemented by Gemini Vision", result.sourceAttributionLabel)
            assertNull(result.automaticFallbackNotice)
            assertNotNull(result.plantNetAssessment)
            assertNotNull(result.geminiVisionAssessment)
            assertEquals("Vernonia amygdalina", result.plantNetAssessment!!.scientificName)
            assertEquals("Ocimum gratissimum", result.geminiVisionAssessment!!.scientificName)
            assertTrue(result.disagreement?.hasDisagreement == true)
            assertEquals(IdentificationLabel.UNCERTAIN_IDENTIFICATION, result.primaryLabel)
            assertTrue(result.preservedSpecimenPaths.isNotEmpty())

            // Save bookmark and verify image + source attribution preserved
            viewModel.bookmarkScanResult(result)
            advanceUntilIdle()
            val bookmarks = repository.getAllBookmarks().first { list -> list.any { it.itemType == "PLANT_SCAN" } }
            val scanBm = bookmarks.first { it.itemType == "PLANT_SCAN" }
            assertEquals("Pl@ntNet result supplemented by Gemini Vision", scanBm.subtitle)
            assertTrue(scanBm.targetId.endsWith(".jpg"))
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `automatic fallback mode invokes Gemini once with explicit notification when Pl@ntNet has no match`() = runTest {
        val plantNetCalls = AtomicInteger(0)
        val geminiCalls = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/plantnet/identify") { exchange ->
            plantNetCalls.incrementAndGet()
            val body = JSONObject()
                .put("ok", true)
                .put("matched", false)
                .put("results", JSONArray())
                .toString().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/gemini/identify") { exchange ->
            geminiCalls.incrementAndGet()
            val body = JSONObject()
                .put("ok", true)
                .put("model", "gemini-2.5-flash")
                .put(
                    "candidate",
                    JSONObject()
                        .put("scientificName", "Artemisia afra")
                        .put("genus", "Artemisia")
                        .put("family", "Asteraceae")
                        .put("commonNames", JSONArray().put("African wormwood"))
                        .put("morphologicalObservations", "Pinnately divided aromatic leaves.")
                        .put("isUncertain", false)
                        .put("uncertaintyReason", "")
                        .put("plausibleAlternatives", JSONArray())
                ).toString().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val service = PlantScannerService(baseUrlProvider = { baseUrl })
            val viewModel = GreenAiViewModel(repository, context, service)
            viewModel.setScannerFallbackMode(ScannerFallbackMode.AUTOMATIC_FALLBACK)
            viewModel.addScannedPhoto(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), PlantOrgan.LEAF)

            viewModel.submitPlantForIdentification()
            awaitUntil { viewModel.scannerStatus.value is ScanServiceStatus.Success }

            assertEquals(1, plantNetCalls.get())
            assertEquals(1, geminiCalls.get())

            val result = (viewModel.scannerStatus.value as ScanServiceStatus.Success).result
            assertEquals(IdentificationSourceAttribution.GEMINI_VISION_ONLY, result.sourceAttribution)
            assertEquals("AI-assisted identification using Gemini Vision", result.sourceAttributionLabel)
            assertNotNull(result.automaticFallbackNotice)
            assertTrue(result.automaticFallbackNotice!!.contains("Gemini Vision"))
            assertNull(result.plantNetAssessment)
            assertNotNull(result.geminiVisionAssessment)
        } finally {
            server.stop(0)
        }
    }

    @Test
    fun `continue without further identification keeps partial Pl@ntNet result without invoking Gemini`() = runTest {
        val geminiCalls = AtomicInteger(0)

        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/api/v1/plantnet/identify") { exchange ->
            val body = JSONObject()
                .put("ok", true)
                .put(
                    "results",
                    JSONArray().put(
                        JSONObject()
                            .put("score", 0.19)
                            .put(
                                "species",
                                JSONObject()
                                    .put("scientificNameWithoutAuthor", "Moringa oleifera")
                                    .put("genus", JSONObject().put("scientificNameWithoutAuthor", "Moringa"))
                                    .put("family", JSONObject().put("scientificNameWithoutAuthor", "Moringaceae"))
                            )
                    )
                ).toString().toByteArray()
            exchange.sendResponseHeaders(200, body.size.toLong())
            exchange.responseBody.use { it.write(body) }
        }
        server.createContext("/api/v1/gemini/identify") { exchange ->
            geminiCalls.incrementAndGet()
            exchange.sendResponseHeaders(500, 0)
            exchange.responseBody.close()
        }
        server.start()

        try {
            val baseUrl = "http://127.0.0.1:${server.address.port}"
            val service = PlantScannerService(baseUrlProvider = { baseUrl })
            val viewModel = GreenAiViewModel(repository, context, service)
            viewModel.setScannerFallbackMode(ScannerFallbackMode.RESEARCHER_CONTROLLED)
            viewModel.addScannedPhoto(Bitmap.createBitmap(32, 32, Bitmap.Config.ARGB_8888), PlantOrgan.LEAF)

            viewModel.submitPlantForIdentification()
            awaitUntil { viewModel.scannerStatus.value is ScanServiceStatus.AwaitingFallbackDecision }

            viewModel.continueWithoutFurtherIdentification()
            awaitUntil { viewModel.scannerStatus.value is ScanServiceStatus.Success }

            assertEquals(0, geminiCalls.get())
            val result = (viewModel.scannerStatus.value as ScanServiceStatus.Success).result
            assertEquals("Identified using Pl@ntNet", result.sourceAttributionLabel)
            assertEquals("Moringa oleifera", result.primaryScientificName)
            assertEquals(IdentificationLabel.UNCERTAIN_IDENTIFICATION, result.primaryLabel)
        } finally {
            server.stop(0)
        }
    }

    private suspend fun awaitUntil(timeoutMs: Long = 10_000, predicate: () -> Boolean) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!predicate() && System.currentTimeMillis() < deadline) {
            testDispatcher.scheduler.advanceUntilIdle()
            Thread.sleep(25)
        }
        testDispatcher.scheduler.advanceUntilIdle()
    }
}
