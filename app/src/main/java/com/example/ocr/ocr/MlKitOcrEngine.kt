package com.example.ocr.ocr

import android.graphics.Bitmap
import android.util.Log
import com.example.ocr.yemimi.ocrtool.model.OcrBlock
import com.example.ocr.yemimi.ocrtool.model.OcrElement
import com.example.ocr.yemimi.ocrtool.model.OcrEngineId
import com.example.ocr.yemimi.ocrtool.model.OcrLine
import com.example.ocr.yemimi.ocrtool.model.OcrResult
import com.google.android.gms.tasks.Tasks
import com.google.mlkit.vision.common.InputImage
import com.google.mlkit.vision.text.Text
import com.google.mlkit.vision.text.TextRecognition
import com.google.mlkit.vision.text.TextRecognizer
import com.google.mlkit.vision.text.chinese.ChineseTextRecognizerOptions
import com.google.mlkit.vision.text.latin.TextRecognizerOptions
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.concurrent.TimeUnit

/**
 * 使用 Google ML Kit 的 OCR 引擎实现
 * 支持多种语言，包括中文、英文、日文、韩文和梵文
 */
class MlKitOcrEngine : OcrEngine {

    override val engineName: String = "Google ML Kit OCR (ZH + Latin)"
    private var initialized = false
    private var chineseRecognizer: TextRecognizer? = null
    private var latinRecognizer: TextRecognizer? = null

    override suspend fun isSupported(): Boolean {
        return true // Google ML Kit is supported on most Android devices
    }

    override suspend fun initialize(): Boolean {
        chineseRecognizer = TextRecognition.getClient(ChineseTextRecognizerOptions.Builder().build())
        latinRecognizer = TextRecognition.getClient(TextRecognizerOptions.DEFAULT_OPTIONS)
        initialized = true
        return true
    }

    override suspend fun recognizeBitmap(bitmap: Bitmap): OcrResult {
        if (!initialized) {
            throw IllegalStateException("OCR engine not initialized")
        }

        return withContext(Dispatchers.IO) {
            val startTime = System.currentTimeMillis()
            var scaledBitmap: Bitmap? = null
            val candidateBitmaps = buildList {
                add(bitmap)
                if (bitmap.width < 1800 || bitmap.height < 1800) {
                    scaledBitmap = Bitmap.createScaledBitmap(bitmap, bitmap.width * 2, bitmap.height * 2, true)
                    scaledBitmap?.let(::add)
                }
            }

            var bestResult: Text? = null
            var bestTextLength = -1
            var bestAttemptLabel = "none"
            var lastError: Exception? = null

            try {
                val recognizers = buildList<Pair<String, TextRecognizer>> {
                    chineseRecognizer?.let { add("zh" to it) }
                    latinRecognizer?.let { add("latin" to it) }
                }

                for ((recognizerLabel, recognizer) in recognizers) {
                    for ((index, candidateBitmap) in candidateBitmaps.withIndex()) {
                        val scaleLabel = if (index == 0) "1x" else "2x"
                        try {
                            val image = InputImage.fromBitmap(candidateBitmap, 0)
                            val text = Tasks.await(
                                recognizer.process(image),
                                30,
                                TimeUnit.SECONDS
                            )
                            val textLength = text.text.trim().length
                            Log.d(
                                TAG,
                                "recognizeBitmap ${recognizerLabel}/${scaleLabel} size=${candidateBitmap.width}x${candidateBitmap.height} textLength=$textLength"
                            )
                            if (textLength > bestTextLength) {
                                bestResult = text
                                bestTextLength = textLength
                                bestAttemptLabel = "${recognizerLabel}/${scaleLabel}"
                            }
                            if (textLength > 0) {
                                break
                            }
                        } catch (e: Exception) {
                            lastError = e
                            Log.w(
                                TAG,
                                "recognizeBitmap ${recognizerLabel}/${scaleLabel} failed",
                                e
                            )
                        }
                    }
                    if (!bestResult?.text.isNullOrBlank()) {
                        break
                    }
                }
            } finally {
                candidateBitmaps
                    .filter { it !== bitmap }
                    .forEach(Bitmap::recycle)
            }

            if (bestResult == null && lastError != null) {
                throw lastError
            }

            val durationMs = System.currentTimeMillis() - startTime
            Log.d(
                TAG,
                "recognizeBitmap bestAttempt=$bestAttemptLabel durationMs=$durationMs textLength=${bestResult?.text?.trim()?.length ?: 0}"
            )
            buildOcrResult(
                text = bestResult,
                bitmap = bitmap,
                durationMs = durationMs
            )
        }
    }

    override fun release() {
        chineseRecognizer?.close()
        chineseRecognizer = null
        latinRecognizer?.close()
        latinRecognizer = null
        initialized = false
    }

    private fun buildOcrResult(
        text: Text?,
        bitmap: Bitmap,
        durationMs: Long,
    ): OcrResult {
        return OcrResult(
            fullText = text?.text ?: "",
            blocks = text?.textBlocks?.map { block: Text.TextBlock ->
                OcrBlock(
                    text = block.text,
                    boundingBox = com.example.ocr.yemimi.ocrtool.model.FloatRect(
                        block.boundingBox?.left?.toFloat() ?: 0f,
                        block.boundingBox?.top?.toFloat() ?: 0f,
                        block.boundingBox?.right?.toFloat() ?: 0f,
                        block.boundingBox?.bottom?.toFloat() ?: 0f
                    ),
                    lines = block.lines.map { line: Text.Line ->
                        OcrLine(
                            text = line.text,
                            boundingBox = com.example.ocr.yemimi.ocrtool.model.FloatRect(
                                line.boundingBox?.left?.toFloat() ?: 0f,
                                line.boundingBox?.top?.toFloat() ?: 0f,
                                line.boundingBox?.right?.toFloat() ?: 0f,
                                line.boundingBox?.bottom?.toFloat() ?: 0f
                            ),
                            elements = line.elements.map { element: Text.Element ->
                                OcrElement(
                                    text = element.text,
                                    boundingBox = com.example.ocr.yemimi.ocrtool.model.FloatRect(
                                        element.boundingBox?.left?.toFloat() ?: 0f,
                                        element.boundingBox?.top?.toFloat() ?: 0f,
                                        element.boundingBox?.right?.toFloat() ?: 0f,
                                        element.boundingBox?.bottom?.toFloat() ?: 0f
                                    )
                                )
                            }
                        )
                    },
                    confidence = null
                )
            } ?: emptyList(),
            durationMs = durationMs,
            sourceImageSize = com.example.ocr.yemimi.ocrtool.model.IntSize(bitmap.width, bitmap.height),
            engineId = OcrEngineId.ML_KIT
        )
    }

    companion object {
        private const val TAG = "MlKitOcrEngine"
    }
}
