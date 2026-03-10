package com.example.ocr.yemimi.ocrtool.model

enum class OcrEngineId {
    ML_KIT,
    PADDLE,
}

data class OcrElement(
    val text: String,
    val boundingBox: FloatRect? = null,
)

data class OcrLine(
    val text: String,
    val boundingBox: FloatRect? = null,
    val elements: List<OcrElement> = emptyList(),
)

data class OcrBlock(
    val text: String,
    val boundingBox: FloatRect? = null,
    val lines: List<OcrLine> = emptyList(),
    val confidence: Float? = null,
)

data class OcrResult(
    val fullText: String,
    val blocks: List<OcrBlock>,
    val durationMs: Long,
    val sourceImageSize: IntSize,
    val engineId: OcrEngineId,
)

