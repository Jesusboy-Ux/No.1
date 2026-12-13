package com.example.domain

import android.content.Context
import android.net.Uri
import android.os.StatFs
import android.provider.OpenableColumns
import com.example.data.model.DocumentChunk
import com.example.data.model.DocumentEmbedding
import com.example.data.model.DocumentProcessingStatus
import com.example.data.model.NotebookSource
import com.tom_roush.pdfbox.android.PDFBoxResourceLoader
import com.tom_roush.pdfbox.io.MemoryUsageSetting
import com.tom_roush.pdfbox.pdmodel.PDDocument
import com.tom_roush.pdfbox.text.PDFTextStripper
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.BufferedReader
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.security.MessageDigest
import java.util.Calendar
import java.util.Locale
import kotlin.coroutines.coroutineContext

enum class DocumentFormat(val label: String, val extensions: Set<String>, val mimeTypes: Set<String>) {
    PDF("PDF", setOf("pdf"), setOf("application/pdf")),
    TXT("TXT", setOf("txt", "log", "text"), setOf("text/plain")),
    MD("MD", setOf("md", "markdown"), setOf("text/markdown", "text/x-markdown")),
    CSV("CSV", setOf("csv", "tsv"), setOf("text/csv", "text/comma-separated-values", "application/csv", "text/tab-separated-values")),
    JSON("JSON", setOf("json", "jsonl"), setOf("application/json", "text/json"))
}

data class DocumentIngestionProgress(
    val sourceId: String = "",
    val fileName: String,
    val fileSizeBytes: Long,
    val progressFraction: Float?, // 0f..1f or null if indeterminate
    val stage: DocumentProcessingStatus = DocumentProcessingStatus.EXTRACTING,
    val statusMessage: String
)

class DocumentTooLargeException(message: String) : IllegalArgumentException(message)
class UnsupportedDocumentFormatException(message: String) : IllegalArgumentException(message)
class EmptyDocumentTextException(message: String) : IllegalStateException(message)
class DocumentExtractionException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
class DocumentEmbeddingException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)
class DocumentIndexingException(message: String, cause: Throwable? = null) : IllegalStateException(message, cause)

object DocumentIngestionEngine {

    const val MAX_UPLOAD_BYTES: Long = 100L * 1024L * 1024L // 100 MB
    private const val MIN_REQUIRED_FREE_BYTES: Long = 32L * 1024L * 1024L // 32 MB safety cushion
    private const val TEXT_READ_BUFFER_CHARS = 16 * 1024
    private const val DOCS_FOLDER = "research_docs"

    @Volatile
    private var pdfBoxInitialized = false

    fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "Unknown size"
        val kb = 1024.0
        val mb = kb * 1024.0
        return when {
            bytes >= mb -> String.format(Locale.US, "%.1f MB", bytes / mb)
            bytes >= kb -> String.format(Locale.US, "%.0f KB", bytes / kb)
            else -> "$bytes B"
        }
    }

    fun detectFormat(fileName: String, mimeType: String?): DocumentFormat {
        val ext = fileName.substringAfterLast('.', "").lowercase(Locale.ROOT)
        val cleanMime = mimeType?.lowercase(Locale.ROOT)?.substringBefore(';')?.trim().orEmpty()

        DocumentFormat.entries.firstOrNull { ext in it.extensions }?.let { return it }
        DocumentFormat.entries.firstOrNull { cleanMime in it.mimeTypes }?.let { return it }

        if (cleanMime.startsWith("text/")) return DocumentFormat.TXT

        throw UnsupportedDocumentFormatException(
            "Unsupported file format for '$fileName'. Supported formats: TXT, MD, CSV, JSON, and PDF."
        )
    }

    fun validateSizeAndStorage(fileSizeBytes: Long, availableDiskBytes: Long) {
        if (fileSizeBytes > MAX_UPLOAD_BYTES) {
            throw DocumentTooLargeException(
                "File is ${formatBytes(fileSizeBytes)}, exceeding the 100 MB upload limit."
            )
        }
        val requiredBytes = if (fileSizeBytes > 0L) {
            maxOf(fileSizeBytes * 2L, MIN_REQUIRED_FREE_BYTES)
        } else {
            MIN_REQUIRED_FREE_BYTES
        }
        if (availableDiskBytes < requiredBytes) {
            throw IllegalStateException(
                "Insufficient device storage. Need ~${formatBytes(requiredBytes)} free, but only ${formatBytes(availableDiskBytes)} available."
            )
        }
    }

    fun deleteStoredFile(localFilePath: String?) {
        if (localFilePath.isNullOrBlank()) return
        runCatching {
            val file = File(localFilePath)
            if (file.exists()) {
                file.delete()
            }
        }
    }

    private fun ensurePdfBoxInitialized(context: Context) {
        if (!pdfBoxInitialized) {
            synchronized(this) {
                if (!pdfBoxInitialized) {
                    PDFBoxResourceLoader.init(context.applicationContext)
                    pdfBoxInitialized = true
                }
            }
        }
    }

    private fun getPersistentDocFile(context: Context, sourceId: String, format: DocumentFormat): File {
        val dir = File(context.filesDir, DOCS_FOLDER)
        if (!dir.exists()) {
            dir.mkdirs()
        }
        val ext = format.extensions.first()
        return File(dir, "${sourceId}.$ext")
    }

    suspend fun ingestUri(
        context: Context,
        uri: Uri,
        sourceId: String,
        onBatchFlush: suspend (List<DocumentChunk>, List<DocumentEmbedding>) -> Unit,
        onProgress: (DocumentIngestionProgress) -> Unit
    ): NotebookSource = withContext(Dispatchers.IO) {
        val contentResolver = context.contentResolver
        var fileName = uri.lastPathSegment
            ?.substringAfterLast('/')
            ?.takeIf { it.isNotBlank() }
            ?: "Imported Document"
        var reportedSize = -1L

        if (uri.scheme == "file" && uri.path != null) {
            val f = File(uri.path!!)
            if (f.name.isNotBlank()) fileName = f.name
            if (f.exists()) reportedSize = f.length()
        } else {
            runCatching {
                contentResolver.query(uri, null, null, null, null)?.use { cursor ->
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (cursor.moveToFirst()) {
                        if (nameIdx != -1) {
                            cursor.getString(nameIdx)?.takeIf { it.isNotBlank() }?.let { fileName = it }
                        }
                        if (sizeIdx != -1 && !cursor.isNull(sizeIdx)) {
                            reportedSize = cursor.getLong(sizeIdx)
                        }
                    }
                }
            }
        }

        val mimeType = contentResolver.getType(uri)
        val format = detectFormat(fileName, mimeType)

        val statFs = StatFs(context.filesDir.absolutePath)
        val availableBytes = if (statFs.totalBytes > 0L) statFs.availableBytes else context.filesDir.usableSpace
        validateSizeAndStorage(reportedSize, availableBytes)

        onProgress(
            DocumentIngestionProgress(
                sourceId = sourceId,
                fileName = fileName,
                fileSizeBytes = reportedSize.coerceAtLeast(0L),
                progressFraction = if (reportedSize > 0) 0.03f else null,
                stage = DocumentProcessingStatus.EXTRACTING,
                statusMessage = "Saving local ${format.label} copy (${formatBytes(reportedSize)})..."
            )
        )

        val storedFile = getPersistentDocFile(context, sourceId, format)
        val rawStream = contentResolver.openInputStream(uri)
            ?: throw DocumentExtractionException("Unable to open '$fileName' from device storage.")

        val (bytesCopied, sha256) = try {
            copyStreamWithHash(
                rawStream = rawStream,
                targetFile = storedFile,
                fileName = fileName,
                reportedSize = reportedSize,
                sourceId = sourceId,
                onProgress = onProgress
            )
        } catch (ce: CancellationException) {
            deleteStoredFile(storedFile.absolutePath)
            throw ce
        } catch (e: Exception) {
            deleteStoredFile(storedFile.absolutePath)
            if (e is DocumentTooLargeException) throw e
            throw DocumentExtractionException("Failed to read '$fileName': ${e.localizedMessage ?: "I/O error"}", e)
        }

        try {
            processStoredFile(
                context = context,
                storedFile = storedFile,
                sourceId = sourceId,
                originalFileName = fileName,
                format = format,
                fileSizeBytes = if (reportedSize > 0L) reportedSize else bytesCopied,
                contentHashSha256 = sha256,
                onBatchFlush = onBatchFlush,
                onProgress = onProgress
            )
        } catch (ce: CancellationException) {
            deleteStoredFile(storedFile.absolutePath)
            throw ce
        }
    }

    suspend fun ingestStoredFile(
        context: Context,
        existingSource: NotebookSource,
        onBatchFlush: suspend (List<DocumentChunk>, List<DocumentEmbedding>) -> Unit,
        onProgress: (DocumentIngestionProgress) -> Unit
    ): NotebookSource = withContext(Dispatchers.IO) {
        val localPath = existingSource.localFilePath
            ?: throw DocumentExtractionException("Original document file is no longer stored locally. Please re-upload '${existingSource.title}'.")
        val storedFile = File(localPath)
        if (!storedFile.exists() || storedFile.length() == 0L) {
            throw DocumentExtractionException("Stored file for '${existingSource.title}' is missing or empty. Please re-upload it.")
        }
        val format = DocumentFormat.entries.firstOrNull {
            it.label.equals(existingSource.formatLabel, ignoreCase = true)
        } ?: detectFormat(existingSource.title, null)

        processStoredFile(
            context = context,
            storedFile = storedFile,
            sourceId = existingSource.id,
            originalFileName = existingSource.title,
            format = format,
            fileSizeBytes = storedFile.length(),
            contentHashSha256 = existingSource.contentHashSha256,
            existingSource = existingSource,
            onBatchFlush = onBatchFlush,
            onProgress = onProgress
        )
    }

    private suspend fun processStoredFile(
        context: Context,
        storedFile: File,
        sourceId: String,
        originalFileName: String,
        format: DocumentFormat,
        fileSizeBytes: Long,
        contentHashSha256: String,
        existingSource: NotebookSource? = null,
        onBatchFlush: suspend (List<DocumentChunk>, List<DocumentEmbedding>) -> Unit,
        onProgress: (DocumentIngestionProgress) -> Unit
    ): NotebookSource {
        var resolvedTitle = originalFileName
        var resolvedAuthor = existingSource?.authorOrOrigin?.takeIf {
            it.isNotBlank() && !it.startsWith("${format.label}:")
        } ?: "Student Upload (${format.label})"
        var resolvedYear: Int? = existingSource?.publicationYear
        var pageCount = 0

        if (format == DocumentFormat.PDF) {
            ensurePdfBoxInitialized(context)
            onProgress(
                DocumentIngestionProgress(
                    sourceId = sourceId,
                    fileName = resolvedTitle,
                    fileSizeBytes = fileSizeBytes,
                    progressFraction = 0.24f,
                    stage = DocumentProcessingStatus.EXTRACTING,
                    statusMessage = "Inspecting PDF structure & metadata..."
                )
            )

            val memSetting = MemoryUsageSetting.setupTempFileOnly().setTempDir(context.cacheDir)
            try {
                PDDocument.load(storedFile, memSetting).use { pdDocument ->
                    if (pdDocument.isEncrypted) {
                        throw DocumentExtractionException(
                            "'$originalFileName' is password-protected or encrypted and cannot be extracted."
                        )
                    }

                    pageCount = pdDocument.numberOfPages
                    if (pageCount <= 0) {
                        throw EmptyDocumentTextException("PDF '$originalFileName' contains no readable pages.")
                    }

                    val info = pdDocument.documentInformation
                    val metaTitle = info?.title?.trim().orEmpty()
                    if (metaTitle.length in 4..140 &&
                        !metaTitle.startsWith("Microsoft Word", ignoreCase = true) &&
                        !metaTitle.equals("untitled", ignoreCase = true)
                    ) {
                        resolvedTitle = metaTitle
                    } else {
                        resolvedTitle = originalFileName.substringBeforeLast('.').ifBlank { originalFileName }
                    }

                    val metaAuthor = info?.author?.trim().orEmpty()
                    if (metaAuthor.length in 2..120) {
                        resolvedAuthor = metaAuthor
                    }

                    val metaYear = info?.creationDate?.get(Calendar.YEAR)
                    if (metaYear != null && metaYear in 1900..2100) {
                        resolvedYear = metaYear
                    }

                    val accumulator = DocumentChunker.StreamingChunkAccumulator(
                        sourceId = sourceId,
                        sourceTitle = resolvedTitle,
                        authorOrOrigin = resolvedAuthor,
                        publicationYear = resolvedYear,
                        onBatchWithEmbeddingsReady = { chunkBatch, embeddingBatch ->
                            onProgress(
                                DocumentIngestionProgress(
                                    sourceId = sourceId,
                                    fileName = resolvedTitle,
                                    fileSizeBytes = fileSizeBytes,
                                    progressFraction = null,
                                    stage = DocumentProcessingStatus.EMBEDDING,
                                    statusMessage = "Indexing & embedding batch (${chunkBatch.size} chunks)..."
                                )
                            )
                            try {
                                onBatchFlush(chunkBatch, embeddingBatch)
                            } catch (e: Exception) {
                                throw DocumentIndexingException(
                                    "Failed saving extracted chunks/embeddings to local index: ${e.localizedMessage}",
                                    e
                                )
                            }
                        }
                    )

                    val stripper = PDFTextStripper().apply {
                        sortByPosition = true
                    }

                    for (page in 1..pageCount) {
                        coroutineContext.ensureActive()
                        stripper.startPage = page
                        stripper.endPage = page

                        val rawPageText = try {
                            stripper.getText(pdDocument)
                        } catch (e: Exception) {
                            throw DocumentExtractionException(
                                "PDF text extraction failed on page $page of $pageCount: ${e.localizedMessage}",
                                e
                            )
                        }

                        val cleanedPage = DocumentChunker.cleanExtractedText(rawPageText.orEmpty())
                        if (cleanedPage.isNotBlank()) {
                            accumulator.appendPageText(cleanedPage, pageNumber = page)
                        }

                        if (page == 1 || page % 3 == 0 || page == pageCount) {
                            val progress = 0.25f + (page.toFloat() / pageCount.toFloat()) * 0.68f
                            onProgress(
                                DocumentIngestionProgress(
                                    sourceId = sourceId,
                                    fileName = resolvedTitle,
                                    fileSizeBytes = fileSizeBytes,
                                    progressFraction = progress.coerceIn(0.25f, 0.94f),
                                    stage = DocumentProcessingStatus.CHUNKING,
                                    statusMessage = "Extracting & cleaning page $page of $pageCount (${accumulator.totalChunks} chunks)..."
                                )
                            )
                        }
                    }

                    coroutineContext.ensureActive()
                    onProgress(
                        DocumentIngestionProgress(
                            sourceId = sourceId,
                            fileName = resolvedTitle,
                            fileSizeBytes = fileSizeBytes,
                            progressFraction = 0.96f,
                            stage = DocumentProcessingStatus.EMBEDDING,
                            statusMessage = "Finalizing semantic embeddings & search index..."
                        )
                    )
                    accumulator.finish()

                    if (accumulator.totalWords == 0 || accumulator.totalChunks == 0) {
                        throw EmptyDocumentTextException(
                            "No extractable text was found in '$originalFileName' ($pageCount pages). This PDF appears to be scanned image-only pages without embedded text."
                        )
                    }

                    return NotebookSource(
                        id = sourceId,
                        title = resolvedTitle,
                        authorOrOrigin = resolvedAuthor,
                        sourceType = "FILE_UPLOAD",
                        rawContent = accumulator.getPreviewExcerpt(),
                        chunkCount = accumulator.totalChunks,
                        wordCount = accumulator.totalWords,
                        fileSizeBytes = fileSizeBytes,
                        formatLabel = format.label,
                        isActive = existingSource?.isActive ?: true,
                        timestamp = existingSource?.timestamp ?: System.currentTimeMillis(),
                        inNotebook = existingSource?.inNotebook ?: true,
                        inPersonalCurated = existingSource?.inPersonalCurated ?: false,
                        promotedAt = existingSource?.promotedAt,
                        localFilePath = storedFile.absolutePath,
                        contentHashSha256 = contentHashSha256,
                        publicationYear = resolvedYear,
                        pageCount = pageCount,
                        embeddingCount = accumulator.totalEmbeddings,
                        processingStatus = DocumentProcessingStatus.INDEXED.name,
                        processingError = null,
                        isActiveInCurated = existingSource?.isActiveInCurated ?: true
                    )
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (e: EmptyDocumentTextException) {
                throw e
            } catch (e: DocumentExtractionException) {
                throw e
            } catch (e: DocumentIndexingException) {
                throw e
            } catch (e: DocumentEmbeddingException) {
                throw e
            } catch (e: Exception) {
                throw DocumentExtractionException(
                    "Unable to parse PDF '$originalFileName': ${e.localizedMessage ?: "Corrupt or unsupported PDF structure."}",
                    e
                )
            }
        } else {
            resolvedTitle = originalFileName.substringBeforeLast('.').ifBlank { originalFileName }
            val accumulator = DocumentChunker.StreamingChunkAccumulator(
                sourceId = sourceId,
                sourceTitle = resolvedTitle,
                authorOrOrigin = resolvedAuthor,
                publicationYear = resolvedYear,
                onBatchWithEmbeddingsReady = { chunkBatch, embeddingBatch ->
                    onProgress(
                        DocumentIngestionProgress(
                            sourceId = sourceId,
                            fileName = resolvedTitle,
                            fileSizeBytes = fileSizeBytes,
                            progressFraction = null,
                            stage = DocumentProcessingStatus.EMBEDDING,
                            statusMessage = "Generating embeddings (${chunkBatch.size} chunks)..."
                        )
                    )
                    try {
                        onBatchFlush(chunkBatch, embeddingBatch)
                    } catch (e: Exception) {
                        throw DocumentIndexingException(
                            "Failed writing chunks/embeddings to database: ${e.localizedMessage}",
                            e
                        )
                    }
                }
            )

            FileInputStream(storedFile).use { fis ->
                BufferedReader(InputStreamReader(fis, Charsets.UTF_8)).use { reader ->
                    val buffer = CharArray(TEXT_READ_BUFFER_CHARS)
                    var charsProcessed = 0L
                    var lastReport = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val read = reader.read(buffer)
                        if (read == -1) break
                        val cleanedSlice = DocumentChunker.cleanExtractedText(String(buffer, 0, read))
                        if (cleanedSlice.isNotEmpty()) {
                            accumulator.appendPageText(cleanedSlice, pageNumber = null)
                        }
                        charsProcessed += read
                        if (charsProcessed - lastReport >= 128 * 1024L) {
                            lastReport = charsProcessed
                            val approxFraction = if (fileSizeBytes > 0L) {
                                0.25f + (charsProcessed.toFloat() / fileSizeBytes.toFloat()).coerceIn(0f, 1f) * 0.65f
                            } else null
                            onProgress(
                                DocumentIngestionProgress(
                                    sourceId = sourceId,
                                    fileName = resolvedTitle,
                                    fileSizeBytes = fileSizeBytes,
                                    progressFraction = approxFraction,
                                    stage = DocumentProcessingStatus.CHUNKING,
                                    statusMessage = "Cleaning & chunking ${format.label} (${accumulator.totalChunks} chunks)..."
                                )
                            )
                        }
                    }
                }
            }

            coroutineContext.ensureActive()
            accumulator.finish()

            if (accumulator.totalWords == 0 || accumulator.totalChunks == 0) {
                throw EmptyDocumentTextException("No readable text content found in '$originalFileName'.")
            }

            return NotebookSource(
                id = sourceId,
                title = resolvedTitle,
                authorOrOrigin = resolvedAuthor,
                sourceType = "FILE_UPLOAD",
                rawContent = accumulator.getPreviewExcerpt(),
                chunkCount = accumulator.totalChunks,
                wordCount = accumulator.totalWords,
                fileSizeBytes = fileSizeBytes,
                formatLabel = format.label,
                isActive = existingSource?.isActive ?: true,
                timestamp = existingSource?.timestamp ?: System.currentTimeMillis(),
                inNotebook = existingSource?.inNotebook ?: true,
                inPersonalCurated = existingSource?.inPersonalCurated ?: false,
                promotedAt = existingSource?.promotedAt,
                localFilePath = storedFile.absolutePath,
                contentHashSha256 = contentHashSha256,
                publicationYear = resolvedYear,
                pageCount = 0,
                embeddingCount = accumulator.totalEmbeddings,
                processingStatus = DocumentProcessingStatus.INDEXED.name,
                processingError = null,
                isActiveInCurated = existingSource?.isActiveInCurated ?: true
            )
        }
    }

    private suspend fun copyStreamWithHash(
        rawStream: InputStream,
        targetFile: File,
        fileName: String,
        reportedSize: Long,
        sourceId: String,
        onProgress: (DocumentIngestionProgress) -> Unit
    ): Pair<Long, String> {
        val digest = MessageDigest.getInstance("SHA-256")
        val countingStream = LimitAwareCountingInputStream(rawStream, MAX_UPLOAD_BYTES)
        var bytesCopied = 0L

        countingStream.use { input ->
            FileOutputStream(targetFile).use { output ->
                val copyBuf = ByteArray(64 * 1024)
                var lastNotified = 0L
                while (true) {
                    coroutineContext.ensureActive()
                    val read = input.read(copyBuf)
                    if (read == -1) break
                    output.write(copyBuf, 0, read)
                    digest.update(copyBuf, 0, read)
                    bytesCopied = input.bytesRead

                    if (bytesCopied - lastNotified >= 512 * 1024L) {
                        lastNotified = bytesCopied
                        val copyFraction = if (reportedSize > 0L) {
                            (bytesCopied.toFloat() / reportedSize.toFloat() * 0.22f).coerceIn(0.02f, 0.22f)
                        } else null
                        onProgress(
                            DocumentIngestionProgress(
                                sourceId = sourceId,
                                fileName = fileName,
                                fileSizeBytes = reportedSize.coerceAtLeast(bytesCopied),
                                progressFraction = copyFraction,
                                stage = DocumentProcessingStatus.EXTRACTING,
                                statusMessage = "Buffering local copy (${formatBytes(bytesCopied)})..."
                            )
                        )
                    }
                }
            }
        }
        val hashHex = digest.digest().joinToString("") { "%02x".format(it) }
        return bytesCopied to hashHex
    }

    private class LimitAwareCountingInputStream(
        input: InputStream,
        private val maxBytes: Long
    ) : FilterInputStream(input) {
        var bytesRead: Long = 0L
            private set

        override fun read(): Int {
            val b = super.read()
            if (b != -1) {
                incrementAndCheck(1)
            }
            return b
        }

        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val count = super.read(b, off, len)
            if (count > 0) {
                incrementAndCheck(count.toLong())
            }
            return count
        }

        private fun incrementAndCheck(delta: Long) {
            bytesRead += delta
            if (bytesRead > maxBytes) {
                throw DocumentTooLargeException(
                    "Document stream exceeded the 100 MB maximum file size limit."
                )
            }
        }
    }
}
