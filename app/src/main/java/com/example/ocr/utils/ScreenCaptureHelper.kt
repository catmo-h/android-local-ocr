package com.example.ocr.utils

import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.Image
import android.media.ImageReader
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.os.Handler
import android.os.Looper
import android.util.Log
import kotlinx.coroutines.suspendCancellableCoroutine
import java.io.File
import java.io.FileOutputStream
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

class ScreenCaptureHelper(
    private val context: Context
) {
    companion object {
        private const val TAG = "ScreenCaptureHelper"
        private const val MAX_SCREENSHOT_DIMENSION = 1080  // 优化：限制最大尺寸为 1080p
    }

    private var mediaProjection: MediaProjection? = null
    private var mediaProjectionCallback: MediaProjection.Callback? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    @SuppressLint("WrongConstant")
    suspend fun captureScreen(resultCode: Int, data: Intent): Bitmap =
        suspendCancellableCoroutine { continuation ->
            val mediaProjectionManager =
                context.getSystemService(Context.MEDIA_PROJECTION_SERVICE) as MediaProjectionManager
            val projection = mediaProjectionManager.getMediaProjection(resultCode, data)
            if (projection == null) {
                continuation.resumeWithException(
                    IllegalStateException("Failed to obtain MediaProjection instance")
                )
                return@suspendCancellableCoroutine
            }

            mediaProjection = projection
            continuation.invokeOnCancellation { release() }

            var hasCompleted = false
            fun completeOnce(onComplete: () -> Unit) {
                if (hasCompleted || !continuation.isActive) {
                    return
                }
                hasCompleted = true
                onComplete()
            }

            mediaProjectionCallback = object : MediaProjection.Callback() {
                override fun onStop() {
                    Log.d(TAG, "MediaProjection stopped")
                    completeOnce {
                        continuation.resumeWithException(
                            IllegalStateException("Screen capture was stopped before an image was captured")
                        )
                    }
                    release(stopProjection = false)
                }
            }
            projection.registerCallback(mediaProjectionCallback!!, mainHandler)

            val metrics = context.resources.displayMetrics

            // 优化：计算合适的截图尺寸，避免过大位图
            val (captureWidth, captureHeight) = calculateOptimalCaptureSize(
                metrics.widthPixels,
                metrics.heightPixels
            )

            imageReader = ImageReader.newInstance(
                captureWidth,
                captureHeight,
                PixelFormat.RGBA_8888,
                1
            )

            virtualDisplay = mediaProjection?.createVirtualDisplay(
                "ScreenCapture",
                metrics.widthPixels,
                metrics.heightPixels,
                metrics.densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                imageReader?.surface,
                object : VirtualDisplay.Callback() {
                    override fun onPaused() {
                        Log.d(TAG, "Virtual display paused")
                    }

                    override fun onResumed() {
                        Log.d(TAG, "Virtual display resumed")
                    }

                    override fun onStopped() {
                        Log.d(TAG, "Virtual display stopped")
                    }
                },
                mainHandler
            )
            if (virtualDisplay == null) {
                completeOnce {
                    continuation.resumeWithException(
                        IllegalStateException("Failed to create virtual display")
                    )
                }
                release()
                return@suspendCancellableCoroutine
            }

            imageReader?.setOnImageAvailableListener({ reader ->
                try {
                    val image = reader.acquireLatestImage()
                    if (image != null) {
                        val bitmap = try {
                            image.toBitmap()
                        } finally {
                            image.close()
                        }
                        completeOnce { continuation.resume(bitmap) }
                        release()
                    }
                } catch (e: Exception) {
                    completeOnce { continuation.resumeWithException(e) }
                    release()
                }
            }, mainHandler)
        }

    private fun calculateOptimalCaptureSize(originalWidth: Int, originalHeight: Int): Pair<Int, Int> {
        // 如果已经小于等于最大尺寸，直接返回原始尺寸
        if (originalWidth <= MAX_SCREENSHOT_DIMENSION && originalHeight <= MAX_SCREENSHOT_DIMENSION) {
            return Pair(originalWidth, originalHeight)
        }

        // 计算缩放比例，保持宽高比
        val scaleRatio = if (originalWidth > originalHeight) {
            MAX_SCREENSHOT_DIMENSION.toFloat() / originalWidth
        } else {
            MAX_SCREENSHOT_DIMENSION.toFloat() / originalHeight
        }

        val scaledWidth = (originalWidth * scaleRatio).toInt()
        val scaledHeight = (originalHeight * scaleRatio).toInt()

        return Pair(scaledWidth, scaledHeight)
    }

    private fun Image.toBitmap(): Bitmap {
        val planes = this.planes
        val buffer = planes[0].buffer
        val pixelStride = planes[0].pixelStride
        val rowStride = planes[0].rowStride
        val rowPadding = rowStride - pixelStride * this.width
        val bitmap = Bitmap.createBitmap(
            this.width + rowPadding / pixelStride,
            this.height,
            Bitmap.Config.ARGB_8888
        )
        bitmap.copyPixelsFromBuffer(buffer)
        return Bitmap.createBitmap(
            bitmap,
            0,
            0,
            this.width,
            this.height
        )
    }

    fun saveBitmapToFile(bitmap: Bitmap, fileName: String): File? {
        return try {
            val file = File(context.cacheDir, fileName)
            val outputStream = FileOutputStream(file)
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, outputStream)
            outputStream.flush()
            outputStream.close()
            file
        } catch (e: Exception) {
            Log.e(TAG, "Error saving bitmap to file", e)
            null
        }
    }

    fun release() {
        release(stopProjection = true)
    }

    private fun release(stopProjection: Boolean) {
        try {
            imageReader?.setOnImageAvailableListener(null, null)
            imageReader?.close()
            imageReader = null
            virtualDisplay?.release()
            virtualDisplay = null
            val projection = mediaProjection
            val callback = mediaProjectionCallback
            if (projection != null && callback != null) {
                projection.unregisterCallback(callback)
            }
            mediaProjectionCallback = null
            if (stopProjection) {
                projection?.stop()
            }
            mediaProjection = null
        } catch (e: Exception) {
            Log.e(TAG, "Error releasing resources", e)
        }
    }
}
