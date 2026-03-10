package com.example.ocr.ocr

import android.graphics.Bitmap
import com.example.ocr.yemimi.ocrtool.model.OcrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 通用OCR引擎接口，用于统一不同OCR引擎的调用方式
 * 支持后续切换OCR引擎（如Tesseract、ML Kit、PaddleOCR等）
 */
interface OcrEngine {
    /**
     * OCR引擎名称
     */
    val engineName: String

    /**
     * 是否支持在设备上运行（检查依赖项、资源等）
     */
    suspend fun isSupported(): Boolean

    /**
     * 初始化OCR引擎（如加载模型、配置参数等）
     */
    suspend fun initialize(): Boolean

    /**
     * 对给定的位图执行OCR识别
     * @param bitmap 需要识别的位图
     * @return 识别结果
     */
    suspend fun recognizeBitmap(bitmap: Bitmap): OcrResult

    /**
     * 释放资源
     */
    fun release()
}

/**
 * 默认OCR引擎实现（模拟实现，用于测试）
 */
class DefaultOcrEngine : OcrEngine {
    override val engineName: String = "DefaultOcrEngine"
    private var initialized = false

    override suspend fun isSupported(): Boolean = true

    override suspend fun initialize(): Boolean {
        initialized = true
        return true
    }

    override suspend fun recognizeBitmap(bitmap: Bitmap): OcrResult {
        if (!initialized) {
            throw IllegalStateException("OCR engine not initialized")
        }
        
        return withContext(Dispatchers.IO) {
            // 模拟OCR识别延迟
            kotlinx.coroutines.delay(1000)
            
            OcrResult(
                fullText = "这是一个OCR识别的测试结果。\n包含多行文本和不同的字体。\n识别结果包括中文和英文。",
                blocks = emptyList(),
                durationMs = 1000,
                sourceImageSize = com.example.ocr.yemimi.ocrtool.model.IntSize(bitmap.width, bitmap.height),
                engineId = com.example.ocr.yemimi.ocrtool.model.OcrEngineId.ML_KIT
            )
        }
    }

    override fun release() {
        initialized = false
    }
}

/**
 * OCR引擎工厂类，用于创建OCR引擎实例
 */
object OcrEngineFactory {
    fun createOcrEngine(): OcrEngine {
        return MlKitOcrEngine()
    }
}
