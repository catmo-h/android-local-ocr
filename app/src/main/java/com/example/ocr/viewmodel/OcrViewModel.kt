package com.example.ocr.viewmodel

import android.app.Application
import android.graphics.Bitmap
import android.graphics.Rect
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LiveData
import androidx.lifecycle.MutableLiveData
import androidx.lifecycle.viewModelScope
import com.example.ocr.ocr.OcrEngineFactory
import com.example.ocr.yemimi.ocrtool.model.OcrResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class OcrViewModel(application: Application) : AndroidViewModel(application) {

    private val _isProcessing = MutableLiveData<Boolean>(false)
    val isProcessing: LiveData<Boolean> = _isProcessing

    private val _ocrResult = MutableLiveData<OcrResult?>()
    val ocrResult: LiveData<OcrResult?> = _ocrResult

    private val _error = MutableLiveData<String?>()
    val error: LiveData<String?> = _error

    private val ocrEngine by lazy {
        OcrEngineFactory.createOcrEngine()
    }

    init {
        initializeOcrEngine()
    }

    private fun initializeOcrEngine() {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                val supported = ocrEngine.isSupported()
                if (supported) {
                    val initialized = ocrEngine.initialize()
                    if (!initialized) {
                        _error.postValue("OCR引擎初始化失败")
                    }
                } else {
                    _error.postValue("OCR引擎不支持当前设备")
                }
            } catch (e: Exception) {
                _error.postValue("初始化OCR引擎失败: ${e.message}")
            }
        }
    }

    fun processScreenshot(bitmap: Bitmap, selectionRect: Rect? = null) {
        _isProcessing.postValue(true)
        _error.postValue(null)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                val result = if (selectionRect != null) {
                    // 裁剪选择的区域
                    val croppedBitmap = Bitmap.createBitmap(
                        bitmap,
                        selectionRect.left,
                        selectionRect.top,
                        selectionRect.width(),
                        selectionRect.height()
                    )
                    ocrEngine.recognizeBitmap(croppedBitmap)
                } else {
                    // 处理整个图片
                    ocrEngine.recognizeBitmap(bitmap)
                }
                
                _ocrResult.postValue(result)
            } catch (e: Exception) {
                _error.postValue("OCR识别失败: ${e.message}")
            } finally {
                _isProcessing.postValue(false)
            }
        }
    }

    fun processRegionSelection(bitmap: Bitmap, selectionRect: com.example.ocr.yemimi.ocrtool.model.FloatRect) {
        _isProcessing.postValue(true)
        _error.postValue(null)

        viewModelScope.launch(Dispatchers.IO) {
            try {
                // 转换坐标
                val bitmapWidth = bitmap.width.toFloat()
                val bitmapHeight = bitmap.height.toFloat()
                val scaledRect = com.example.ocr.yemimi.ocrtool.model.FloatRect(
                    left = selectionRect.left / bitmapWidth * bitmap.width,
                    top = selectionRect.top / bitmapHeight * bitmap.height,
                    right = selectionRect.right / bitmapWidth * bitmap.width,
                    bottom = selectionRect.bottom / bitmapHeight * bitmap.height
                )

                // 裁剪选择的区域
                val croppedBitmap = Bitmap.createBitmap(
                    bitmap,
                    scaledRect.left.toInt(),
                    scaledRect.top.toInt(),
                    scaledRect.width.toInt(),
                    scaledRect.height.toInt()
                )

                val result = ocrEngine.recognizeBitmap(croppedBitmap)
                _ocrResult.postValue(result)
            } catch (e: Exception) {
                _error.postValue("OCR识别失败: ${e.message}")
            } finally {
                _isProcessing.postValue(false)
            }
        }
    }

    fun clearResult() {
        _ocrResult.postValue(null)
        _error.postValue(null)
    }

    override fun onCleared() {
        super.onCleared()
        ocrEngine.release()
    }
}
