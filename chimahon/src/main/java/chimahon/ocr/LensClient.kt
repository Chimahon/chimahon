@file:OptIn(ExperimentalSerializationApi::class)

package chimahon.ocr

import android.graphics.Bitmap
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.protobuf.ProtoBuf
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.random.Random

data class LensResult(
    val fullText: String,
    val paragraphs: List<Paragraph>,
    val translation: String?,
)

data class Paragraph(
    val text: String,
    val lines: List<Line>,
    val geometry: GeometryData?,
)

data class Line(
    val text: String,
    val words: List<Word>,
    val geometry: GeometryData?,
)

data class Word(
    val text: String,
    val separator: String,
    val geometry: GeometryData?,
)

data class GeometryData(
    val centerX: Float,
    val centerY: Float,
    val width: Float,
    val height: Float,
    val rotationZ: Float,
    val angleDeg: Float,
)

class LensClient(
    httpClient: OkHttpClient = OkHttpClient(),
    private val apiKey: String = DEFAULT_API_KEY,
) {
    private val client = httpClient.newBuilder()
        .callTimeout(60, TimeUnit.SECONDS)
        .build()

    suspend fun processImageBytes(bytes: ByteArray, lang: String? = null): LensResult =
        withContext(Dispatchers.IO) {
            val processed = processImageFromBytes(bytes)
            sendRequest(processed, lang)
        }

    suspend fun processImageBytes(bitmap: Bitmap, lang: String? = null): LensResult =
        withContext(Dispatchers.IO) {
            val processed = processImageInternal(bitmap)
            sendRequest(processed, lang)
        }

    /**
     * decode → Lens API → flatten paragraphs→lines → filter + merge → normalize 0..1
     */
    suspend fun processAndMerge(
        bytes: ByteArray,
        language: OcrLanguage = OcrLanguage.JAPANESE,
        addSpaceOnMerge: Boolean? = null,
    ): List<OcrResult> = withContext(Dispatchers.IO) {
        getDebugOcrData(bytes, language, addSpaceOnMerge).mergedResults
    }

    suspend fun getRawOcrData(
        bytes: ByteArray,
        language: OcrLanguage = OcrLanguage.JAPANESE,
    ): List<RawChunk> = withContext(Dispatchers.IO) {
        retryOcr {
            getRawOcrDataInternal(bytes, language)
        }
    }

    suspend fun getRawOcrData(
        bitmap: Bitmap,
        language: OcrLanguage = OcrLanguage.JAPANESE,
    ): List<RawChunk> = withContext(Dispatchers.IO) {
        retryOcr {
            getRawOcrDataInternal(bitmap, language)
        }
    }

    enum class MergerType { LEGACY, OWOCR }

    suspend fun getDebugOcrData(
        bytes: ByteArray,
        language: OcrLanguage = OcrLanguage.JAPANESE,
        addSpaceOnMerge: Boolean? = null,
        merger: MergerType = MergerType.OWOCR,
    ): OcrDebugResult = withContext(Dispatchers.IO) {
        retryOcr {
            val rawChunks = getRawOcrDataInternal(bytes, language)
            val config = MergeConfig(
                language = language,
                addSpaceOnMerge = addSpaceOnMerge,
                imageWidth = rawChunks.firstOrNull()?.fullWidth?.toDouble(),
                imageHeight = rawChunks.firstOrNull()?.fullHeight?.toDouble(),
            )
            val mergedResults = when (merger) {
                MergerType.LEGACY -> rawChunks.flatMap { chunk ->
                    LensMerger.autoMerge(chunk.lines, chunk.width, chunk.height, config).map { result ->
                        result.normalizeFromChunk(chunk)
                    }
                }
                MergerType.OWOCR -> {
                    val allEngineLines = rawChunks.flatMap { chunk ->
                        chunk.lines.map { it.toEngineLine(chunk, language) }
                    }.distinctBy { it.text + it.bbox.toString() }
                    OwOCRMerger.merge(allEngineLines, config)
                }
            }
            val dedupedResults = if (rawChunks.size > 1) {
                dedupeChunkBoundaryResults(mergedResults)
            } else {
                mergedResults
            }

            OcrDebugResult(
                rawChunks = rawChunks,
                mergedResults = dedupedResults,
            )
        }
    }

    suspend fun getDebugOcrData(
        bitmap: Bitmap,
        language: OcrLanguage = OcrLanguage.JAPANESE,
        addSpaceOnMerge: Boolean? = null,
        merger: MergerType = MergerType.OWOCR,
    ): OcrDebugResult = withContext(Dispatchers.IO) {
        retryOcr {
            val rawChunks = getRawOcrDataInternal(bitmap, language)
            val config = MergeConfig(
                language = language,
                addSpaceOnMerge = addSpaceOnMerge,
                imageWidth = rawChunks.firstOrNull()?.fullWidth?.toDouble(),
                imageHeight = rawChunks.firstOrNull()?.fullHeight?.toDouble(),
            )
            val mergedResults = when (merger) {
                MergerType.LEGACY -> rawChunks.flatMap { chunk ->
                    LensMerger.autoMerge(chunk.lines, chunk.width, chunk.height, config).map { result ->
                        result.normalizeFromChunk(chunk)
                    }
                }
                MergerType.OWOCR -> {
                    val allEngineLines = rawChunks.flatMap { chunk ->
                        chunk.lines.map { it.toEngineLine(chunk, language) }
                    }.distinctBy { it.text + it.bbox.toString() }
                    OwOCRMerger.merge(allEngineLines, config)
                }
            }
            val dedupedResults = if (rawChunks.size > 1) {
                dedupeChunkBoundaryResults(mergedResults)
            } else {
                mergedResults
            }

            OcrDebugResult(
                rawChunks = rawChunks,
                mergedResults = dedupedResults,
            )
        }
    }

    private suspend fun getRawOcrDataInternal(
        bytes: ByteArray,
        language: OcrLanguage,
    ): List<RawChunk> {
        val chunks = prepareForOcr(bytes)
        return chunks.map { chunk ->
            try {
                val lensResult = processImageBytes(chunk.bitmap, language.bcp47)
                val flatLines = LensMerger.flattenToPixelLines(lensResult, chunk.width, chunk.height, language)
                RawChunk(
                    lines = flatLines,
                    width = chunk.width,
                    height = chunk.height,
                    globalY = chunk.globalY,
                    fullWidth = chunk.fullWidth,
                    fullHeight = chunk.fullHeight,
                )
            } finally {
                chunk.bitmap.recycle()
            }
        }
    }

    private suspend fun getRawOcrDataInternal(
        bitmap: Bitmap,
        language: OcrLanguage,
    ): List<RawChunk> {
        val chunks = prepareForOcr(bitmap)
        return chunks.map { chunk ->
            try {
                val lensResult = processImageBytes(chunk.bitmap, language.bcp47)
                val flatLines = LensMerger.flattenToPixelLines(lensResult, chunk.width, chunk.height, language)
                RawChunk(
                    lines = flatLines,
                    width = chunk.width,
                    height = chunk.height,
                    globalY = chunk.globalY,
                    fullWidth = chunk.fullWidth,
                    fullHeight = chunk.fullHeight,
                )
            } finally {
                if (chunk.bitmap !== bitmap) {
                    chunk.bitmap.recycle()
                }
            }
        }
    }

    private suspend fun <T> retryOcr(block: suspend () -> T): T {
        var lastError: Throwable? = null
        for (attempt in 1..MAX_RETRIES) {
            try {
                return block()
            } catch (error: Throwable) {
                lastError = error
                if (attempt == MAX_RETRIES) {
                    break
                }
                delay(attempt * RETRY_DELAY_MS)
            }
        }
        throw IOException("OCR pipeline failed after $MAX_RETRIES attempts", lastError)
    }

    private fun sendRequest(image: ProcessedImage, lang: String?): LensResult {
        val request = LensOverlayServerRequest(
            objectsRequest = LensOverlayObjectsRequest(
                requestContext = LensOverlayRequestContext(
                    requestId = LensOverlayRequestId(
                        uuid = Random.nextLong() and Long.MAX_VALUE, // uint64: keep non-negative
                        sequenceId = 1,
                        imageSequenceId = 1,
                    ),
                    clientContext = LensOverlayClientContext(
                        platform = PLATFORM_WEB,
                        surface = SURFACE_CHROMIUM,
                        localeContext = LocaleContext(
                            language = lang?.ifBlank { null } ?: DEFAULT_LANGUAGE,
                            region = DEFAULT_CLIENT_REGION,
                            timeZone = DEFAULT_CLIENT_TIME_ZONE,
                        ),
                    ),
                ),
                imageData = ImageData(
                    payload = ImagePayload(imageBytes = image.bytes),
                    imageMetadata = ImageMetadata(width = image.width, height = image.height),
                ),
            ),
        )

        val payloadBytes = ProtoBuf.encodeToByteArray(LensOverlayServerRequest.serializer(), request)
        val respBytes = callApi(payloadBytes)
        val response = ProtoBuf.decodeFromByteArray(LensOverlayServerResponse.serializer(), respBytes)
        return parseResponse(response)
    }

    private fun callApi(requestBytes: ByteArray): ByteArray {
        val httpRequest = Request.Builder()
            .url(LENS_CRUPLOAD_ENDPOINT)
            .header("Content-Type", "application/x-protobuf")
            .header("X-Goog-Api-Key", apiKey)
            .header("User-Agent", DEFAULT_USER_AGENT)
            .post(requestBytes.toRequestBody(PROTOBUF_MEDIA_TYPE))
            .build()

        client.newCall(httpRequest).execute().use { response ->
            if (!response.isSuccessful) {
                throw IOException("Glens API error ${response.code}: ${response.body.string()}")
            }
            return response.body.bytes()
        }
    }

    private fun parseResponse(response: LensOverlayServerResponse): LensResult {
        val paragraphList = mutableListOf<Paragraph>()
        val fullTextBuf = StringBuilder()

        response.objectsResponse?.text?.textLayout?.paragraphs?.forEach { p ->
            val parsed = parseParagraph(p)
            fullTextBuf.append(parsed.text).append('\n')
            paragraphList.add(parsed)
        }

        return LensResult(
            fullText = fullTextBuf.trim().toString(),
            paragraphs = paragraphList,
            translation = extractTranslation(response),
        )
    }

    private fun parseParagraph(p: TextLayoutParagraph): Paragraph {
        val lines = p.lines.map { parseLine(it) }
        return Paragraph(
            text = lines.joinToString("\n") { it.text },
            lines = lines,
            geometry = p.geometry?.boundingBox?.let { toGeometryData(it) },
        )
    }

    private fun parseLine(l: TextLayoutLine): Line {
        val words = l.words.map { parseWord(it) }
        return Line(
            text = words.joinToString("") { it.text + it.separator }.trim(),
            words = words,
            geometry = l.geometry?.boundingBox?.let { toGeometryData(it) },
        )
    }

    private fun parseWord(w: TextLayoutWord): Word = Word(
        text = w.plainText,
        separator = w.textSeparator ?: "",
        geometry = w.geometry?.boundingBox?.let { toGeometryData(it) },
    )

    private fun toGeometryData(box: CenterRotatedBox): GeometryData = GeometryData(
        centerX = box.centerX,
        centerY = box.centerY,
        width = box.width,
        height = box.height,
        rotationZ = box.rotationZ,
        angleDeg = Math.toDegrees(box.rotationZ.toDouble()).toFloat(),
    )

    private fun extractTranslation(response: LensOverlayServerResponse): String? {
        val parts = response.objectsResponse?.deepGleams
            ?.mapNotNull { gleam ->
                val t = gleam.translation ?: return@mapNotNull null
                if (t.status?.code == TRANSLATION_SUCCESS && t.translation.isNotEmpty()) {
                    t.translation
                } else {
                    null
                }
            }
            ?.takeIf { it.isNotEmpty() }
            ?: return null
        return parts.joinToString("\n")
    }

    private fun OcrResult.normalizeFromChunk(chunk: RawChunk): OcrResult {
        val box = tightBoundingBox
        val globalPixelY = box.y + chunk.globalY.toDouble()
        val normalizedBBox = box.copy(
            x = box.x / chunk.fullWidth.toDouble(),
            y = globalPixelY / chunk.fullHeight.toDouble(),
            width = box.width / chunk.fullWidth.toDouble(),
            height = box.height / chunk.fullHeight.toDouble(),
        )

        val normalizedConstituents = constituentBoxes?.map { c ->
            val cgY = c.y + chunk.globalY.toDouble()
            c.copy(
                x = c.x / chunk.fullWidth.toDouble(),
                y = cgY / chunk.fullHeight.toDouble(),
                width = c.width / chunk.fullWidth.toDouble(),
                height = c.height / chunk.fullHeight.toDouble(),
            )
        }

        return copy(
            tightBoundingBox = normalizedBBox,
            constituentBoxes = normalizedConstituents,
        )
    }

    private fun OcrResult.toEngineLine(chunk: RawChunk, language: OcrLanguage): EngineLine {
        val box = tightBoundingBox
        val normBox = NormalizedBBox(
            left = box.x / chunk.fullWidth.toDouble(),
            top = (box.y + chunk.globalY.toDouble()) / chunk.fullHeight.toDouble(),
            right = (box.x + box.width) / chunk.fullWidth.toDouble(),
            bottom = (box.y + box.height + chunk.globalY.toDouble()) / chunk.fullHeight.toDouble(),
            rotation = Math.toRadians(box.rotation ?: 0.0),
        )
        val direction = when (forcedOrientation) {
            "vertical" -> WritingDirection.TTB
            else -> WritingDirection.LTR
        }
        return EngineLine(
            text = text,
            bbox = normBox,
            writingDirection = direction,
            language = language,
            charSpans = box.charSpans,
        )
    }

    companion object {
        private val PROTOBUF_MEDIA_TYPE = "application/x-protobuf".toMediaType()
        private const val DEFAULT_LANGUAGE = "en"
        private const val PLATFORM_WEB = 3
        private const val SURFACE_CHROMIUM = 4
        private const val TRANSLATION_SUCCESS = 1
        private const val MAX_RETRIES = 3
        private const val RETRY_DELAY_MS = 1_000L
    }
}
