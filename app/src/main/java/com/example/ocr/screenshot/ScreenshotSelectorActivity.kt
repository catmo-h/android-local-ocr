package com.example.ocr.screenshot

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.projection.MediaProjectionManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Parcelable
import android.util.Log
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.ocr.notification.OcrResultNotificationHelper
import com.example.ocr.ocr.OcrEngineFactory
import com.example.ocr.service.MediaProjectionForegroundService
import com.example.ocr.ui.OcrResultActivity
import com.example.ocr.utils.CacheCleaner
import com.example.ocr.utils.ScreenCaptureHelper
import com.example.ocr.yemimi.ocrtool.model.FloatRect
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class ScreenshotSelectorActivity : ComponentActivity() {

    companion object {
        private const val TAG = "ScreenshotSelector"
        private const val MIN_OCR_INPUT_SIZE = 32
        const val EXTRA_SCREENSHOT_PATH = "extra_screenshot_path"
        const val EXTRA_IMAGE_URI = "extra_image_uri"
        const val EXTRA_REGION_LEFT = "extra_region_left"
        const val EXTRA_REGION_TOP = "extra_region_top"
        const val EXTRA_REGION_RIGHT = "extra_region_right"
        const val EXTRA_REGION_BOTTOM = "extra_region_bottom"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_DATA = "extra_data"
        private const val EXTRA_RESULT_NOTIFICATION_ONLY = "extra_result_notification_only"

        fun newIntent(
            context: Context,
            resultCode: Int,
            data: Intent,
            resultNotificationOnly: Boolean = false,
        ): Intent {
            return Intent(context, ScreenshotSelectorActivity::class.java).apply {
                putExtra(EXTRA_RESULT_CODE, resultCode)
                putExtra(EXTRA_DATA, data)
                putExtra(EXTRA_RESULT_NOTIFICATION_ONLY, resultNotificationOnly)
            }
        }

        fun newQuickTileIntent(context: Context): Intent {
            return Intent(context, ScreenshotSelectorActivity::class.java).apply {
                putExtra(EXTRA_RESULT_NOTIFICATION_ONLY, true)
            }
        }

        fun newImagePathIntent(
            context: Context,
            imagePath: String,
            resultNotificationOnly: Boolean = false,
        ): Intent {
            return Intent(context, ScreenshotSelectorActivity::class.java).apply {
                putExtra(EXTRA_SCREENSHOT_PATH, imagePath)
                putExtra(EXTRA_RESULT_NOTIFICATION_ONLY, resultNotificationOnly)
            }
        }

        fun newImageUriIntent(
            context: Context,
            imageUri: Uri,
            resultNotificationOnly: Boolean = false,
        ): Intent {
            return Intent(context, ScreenshotSelectorActivity::class.java).apply {
                putExtra(EXTRA_IMAGE_URI, imageUri.toString())
                putExtra(EXTRA_RESULT_NOTIFICATION_ONLY, resultNotificationOnly)
            }
        }
    }

    private lateinit var screenCaptureHelper: ScreenCaptureHelper
    private var capturedBitmap: Bitmap? = null
    private var screenshotPath: String? = null
    private var imageUri: Uri? = null
    private val resultNotificationOnly: Boolean by lazy {
        intent.getBooleanExtra(EXTRA_RESULT_NOTIFICATION_ONLY, false)
    }

    private val notificationPermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { isGranted ->
            if (!isGranted) {
                Log.d(TAG, "Notification permission denied, tile flow will fall back to result page")
            }
        }

    private val mediaProjectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == RESULT_OK && result.data != null) {
                handleScreenCapture(result.resultCode, result.data!!)
            } else {
                Log.w(TAG, "User denied screen capture permission")
                stopMediaProjectionService()
                Toast.makeText(this, "需要屏幕录制权限以截图", Toast.LENGTH_SHORT).show()
                finish()
            }
        }

    private val regionSelectionLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            Log.d(TAG, "regionSelectionLauncher resultCode=${result.resultCode} hasData=${result.data != null}")
            if (result.resultCode == RESULT_OK && result.data != null) {
                val rect = result.data?.let(::readRegionRect)
                val bitmap = capturedBitmap
                    ?: screenshotPath?.let(::loadBitmapFromPath)
                    ?: imageUri?.let(::loadBitmapFromUri)
                Log.d(TAG, "regionSelectionLauncher bitmap=${bitmap != null} rect=${rect != null}")
                if (bitmap != null && rect != null) {
                    startOcrProcess(bitmap, rect)
                    return@registerForActivityResult
                }
            }
            Log.d(TAG, "regionSelectionLauncher finish without OCR")
            clearCapturedScreenshot()
            screenCaptureHelper.release()
            stopMediaProjectionService()
            finish()
        }

    // 新增：接收 OcrResultActivity 的返回结果
    private val ocrResultLauncher =
        registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
            if (result.resultCode == com.example.ocr.ui.OcrResultActivity.RESULT_CODE_RESELECT) {
                // 用户点击了"重选"，重新显示区域选择页
                Log.d(TAG, "Received reselect request, launching region selection")
                launchRegionSelection()
            } else if (result.resultCode == Activity.RESULT_OK) {
                // 其他情况直接结束
                finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 启动时清理缓存
        lifecycleScope.launch {
            CacheCleaner.cleanCacheIfNeeded(applicationContext)
        }
        screenCaptureHelper = ScreenCaptureHelper(this)
        maybeRequestNotificationPermission()

        val providedImagePath = intent.getStringExtra(EXTRA_SCREENSHOT_PATH)
        val providedImageUri = intent.getStringExtra(EXTRA_IMAGE_URI)
        if (providedImagePath != null || providedImageUri != null) {
            screenshotPath = providedImagePath
            imageUri = providedImageUri?.let(Uri::parse)
            Log.d(TAG, "onCreate using provided image path=${screenshotPath != null} uri=${imageUri != null}")
            launchRegionSelection()
            return
        }

        val resultCode = intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val projectionData = intent.getParcelableExtraCompat<Intent>(EXTRA_DATA)
        Log.d(TAG, "onCreate resultCode=$resultCode hasProjectionData=${projectionData != null}")
        if (resultCode == RESULT_OK && projectionData != null) {
            handleScreenCapture(resultCode, projectionData)
        } else {
            Log.d(TAG, "onCreate missing projection data, requesting permission again")
            requestScreenCapturePermission()
        }
    }

    private fun maybeRequestNotificationPermission() {
        if (!resultNotificationOnly) {
            return
        }
        if (android.os.Build.VERSION.SDK_INT < android.os.Build.VERSION_CODES.TIRAMISU) {
            return
        }
        if (
            ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
        ) {
            return
        }
        notificationPermissionLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
    }

    private fun requestScreenCapturePermission() {
        MediaProjectionForegroundService.start(this)
        val mediaProjectionManager =
            getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
        mediaProjectionLauncher.launch(mediaProjectionManager.createScreenCaptureIntent())
    }

    private fun handleScreenCapture(resultCode: Int, data: Intent) {
        Log.d(TAG, "Screen capture permission granted resultCode=$resultCode")
        Toast.makeText(this, "正在截图...", Toast.LENGTH_SHORT).show()
        captureScreenAndShowSelection(resultCode, data)
    }

    private fun captureScreenAndShowSelection(resultCode: Int, data: Intent) {
        lifecycleScope.launch {
            try {
                Log.d(TAG, "captureScreenAndShowSelection begin")
                val bitmap = screenCaptureHelper.captureScreen(resultCode, data)
                Log.d(TAG, "captureScreenAndShowSelection bitmap=${bitmap.width}x${bitmap.height}")
                capturedBitmap = bitmap
                val screenshotFile = screenCaptureHelper.saveBitmapToFile(
                    bitmap,
                    "screenshot_${System.currentTimeMillis()}.png"
                ) ?: throw IllegalStateException("无法保存截图缓存文件")
                screenshotPath = screenshotFile.absolutePath
                stopMediaProjectionService()
                launchRegionSelection()
            } catch (e: Exception) {
                Log.e(TAG, "Screen capture failed", e)
                Toast.makeText(this@ScreenshotSelectorActivity, "截图失败: ${e.message}", Toast.LENGTH_SHORT).show()
                clearCapturedScreenshot()
                screenCaptureHelper.release()
                stopMediaProjectionService()
                finish()
            }
        }
    }

    private fun startOcrProcess(bitmap: Bitmap, rect: FloatRect) {
        lifecycleScope.launch {
            try {
                val boundedRect = rect.clamp(
                    FloatRect(
                        left = 0f,
                        top = 0f,
                        right = bitmap.width.toFloat(),
                        bottom = bitmap.height.toFloat()
                    )
                )
                if (boundedRect.isEmpty) {
                    Toast.makeText(this@ScreenshotSelectorActivity, "选区无效，请重新选择", Toast.LENGTH_SHORT).show()
                    return@launch
                }
                if (boundedRect.width < MIN_OCR_INPUT_SIZE || boundedRect.height < MIN_OCR_INPUT_SIZE) {
                    Toast.makeText(
                        this@ScreenshotSelectorActivity,
                        "选区过小，请至少框选 32x32 像素区域",
                        Toast.LENGTH_SHORT
                    ).show()
                    return@launch
                }

                val croppedBitmap = Bitmap.createBitmap(
                    bitmap,
                    boundedRect.left.toInt(),
                    boundedRect.top.toInt(),
                    boundedRect.width.toInt(),
                    boundedRect.height.toInt()
                )

                var ocrEngineName = ""
                val ocrResult = withContext(Dispatchers.Default) {
                    val ocrEngine = OcrEngineFactory.createOcrEngine()
                    try {
                        ocrEngineName = ocrEngine.engineName
                        if (!ocrEngine.isSupported() || !ocrEngine.initialize()) {
                            return@withContext null
                        }
                        ocrEngine.recognizeBitmap(croppedBitmap)
                    } finally {
                        ocrEngine.release()
                    }
                }

                if (ocrResult != null) {
                    if (ocrResult.fullText.isBlank()) {
                        Toast.makeText(
                            this@ScreenshotSelectorActivity,
                            "未识别到文字，请扩大选区或换个区域",
                            Toast.LENGTH_SHORT
                        ).show()
                        return@launch
                    }
                    if (resultNotificationOnly) {
                        val posted = OcrResultNotificationHelper.showRecognitionResult(
                            context = this@ScreenshotSelectorActivity,
                            text = ocrResult.fullText,
                            engineName = ocrEngineName,
                        )
                        if (posted) {
                            Toast.makeText(
                                this@ScreenshotSelectorActivity,
                                "识别完成，结果已显示在通知栏",
                                Toast.LENGTH_SHORT
                            ).show()
                        } else {
                            Toast.makeText(
                                this@ScreenshotSelectorActivity,
                                "通知不可用，已打开结果详情页",
                                Toast.LENGTH_SHORT
                            ).show()
                            ocrResultLauncher.launch(
                                OcrResultActivity.createIntent(
                                    context = this@ScreenshotSelectorActivity,
                                    text = ocrResult.fullText,
                                    engineName = ocrEngineName,
                                    sourceImagePath = screenshotPath,
                                    sourceImageUri = imageUri,
                                )
                            )
                        }
                    } else {
                        ocrResultLauncher.launch(
                            OcrResultActivity.createIntent(
                                context = this@ScreenshotSelectorActivity,
                                text = ocrResult.fullText,
                                engineName = ocrEngineName,
                                sourceImagePath = screenshotPath,
                                sourceImageUri = imageUri,
                            )
                        )
                    }
                } else {
                    Toast.makeText(this@ScreenshotSelectorActivity, "OCR引擎不支持或初始化失败", Toast.LENGTH_SHORT).show()
                }
            } catch (e: Exception) {
                Log.e(TAG, "OCR recognition failed", e)
                Toast.makeText(this@ScreenshotSelectorActivity, "OCR识别失败: ${e.message}", Toast.LENGTH_SHORT).show()
            } finally {
                clearCapturedScreenshot()
                screenCaptureHelper.release()
                finish()
            }
        }
    }

    override fun onDestroy() {
        Log.d(TAG, "onDestroy")
        stopMediaProjectionService()
        super.onDestroy()
    }

    private fun readRegionRect(intent: Intent): FloatRect? {
        val hasAllRegionExtras = intent.hasExtra(EXTRA_REGION_LEFT) &&
            intent.hasExtra(EXTRA_REGION_TOP) &&
            intent.hasExtra(EXTRA_REGION_RIGHT) &&
            intent.hasExtra(EXTRA_REGION_BOTTOM)
        if (!hasAllRegionExtras) {
            return null
        }

        val left = intent.getFloatExtra(EXTRA_REGION_LEFT, 0f)
        val top = intent.getFloatExtra(EXTRA_REGION_TOP, 0f)
        val right = intent.getFloatExtra(EXTRA_REGION_RIGHT, 0f)
        val bottom = intent.getFloatExtra(EXTRA_REGION_BOTTOM, 0f)
        return FloatRect.normalized(left, top, right, bottom)
    }

    private fun stopMediaProjectionService() {
        MediaProjectionForegroundService.stop(this)
    }

    private fun launchRegionSelection() {
        val intent = Intent(this, RegionSelectionActivity::class.java).apply {
            screenshotPath?.let { putExtra(EXTRA_SCREENSHOT_PATH, it) }
            imageUri?.let { putExtra(EXTRA_IMAGE_URI, it.toString()) }
        }
        Log.d(TAG, "Launching RegionSelectionActivity")
        regionSelectionLauncher.launch(intent)
    }

    private fun loadBitmapFromPath(path: String): Bitmap? {
        return BitmapFactory.decodeFile(path)
    }

    private fun loadBitmapFromUri(uri: Uri): Bitmap? {
        return contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
    }

    private fun clearCapturedScreenshot() {
        capturedBitmap?.recycle()
        capturedBitmap = null
        screenshotPath = null
        imageUri = null
    }
}

private inline fun <reified T : Parcelable> Intent.getParcelableExtraCompat(key: String): T? {
    return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getParcelableExtra(key, T::class.java)
    } else {
        @Suppress("DEPRECATION")
        getParcelableExtra(key) as? T
    }
}
