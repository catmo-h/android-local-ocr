package com.example.ocr.screenshot

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.graphics.Paint as AndroidPaint
import android.net.Uri
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.ocr.yemimi.ocrtool.model.FloatRect
import com.example.ocr.yemimi.ocrtool.selector.CoordinateMapper
import com.example.ocr.yemimi.ocrtool.selector.DisplayMapping
import com.example.ocr.yemimi.ocrtool.selector.DisplayMappingCalculator

class RegionSelectionActivity : ComponentActivity() {

    private lateinit var originalBitmap: Bitmap
    private lateinit var previewBitmap: Bitmap

    // 预览图最大边长，平衡显示质量和性能
    private val MAX_PREVIEW_SIZE = 1080

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        // 第三优先级优化：确保当前 Activity 启用硬件加速（默认已开启，增加保障）
        window.setFlags(
            android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED,
            android.view.WindowManager.LayoutParams.FLAG_HARDWARE_ACCELERATED
        )

        val screenshotPath = intent.getStringExtra(ScreenshotSelectorActivity.EXTRA_SCREENSHOT_PATH)
        val imageUri = intent.getStringExtra(ScreenshotSelectorActivity.EXTRA_IMAGE_URI)?.let(Uri::parse)
        val bitmapExtra = when {
            imageUri != null -> loadBitmapFromUri(imageUri)
            screenshotPath != null -> BitmapFactory.decodeFile(screenshotPath)
            else -> null
        }
        if (bitmapExtra == null) {
            setResult(Activity.RESULT_CANCELED)
            finish()
            return
        }
        originalBitmap = bitmapExtra
        previewBitmap = createPreviewBitmap(originalBitmap, MAX_PREVIEW_SIZE)

        setContent {
            RegionSelectionScreen(
                originalBitmap = originalBitmap,
                previewBitmap = previewBitmap,
                onCancel = {
                    setResult(Activity.RESULT_CANCELED)
                    finish()
                },
                onConfirm = { rect ->
                    val resultIntent = Intent().apply {
                        putExtra(ScreenshotSelectorActivity.EXTRA_REGION_LEFT, rect.left)
                        putExtra(ScreenshotSelectorActivity.EXTRA_REGION_TOP, rect.top)
                        putExtra(ScreenshotSelectorActivity.EXTRA_REGION_RIGHT, rect.right)
                        putExtra(ScreenshotSelectorActivity.EXTRA_REGION_BOTTOM, rect.bottom)
                    }
                    setResult(Activity.RESULT_OK, resultIntent)
                    finish()
                }
            )
        }
    }

    override fun onDestroy() {
        // 第一优先级：确保位图资源正确释放
        // 即使预览图和原图是独立对象，也分别回收
        if (::originalBitmap.isInitialized && !originalBitmap.isRecycled) {
            originalBitmap.recycle()
        }
        if (::previewBitmap.isInitialized && !previewBitmap.isRecycled) {
            previewBitmap.recycle()
        }
        super.onDestroy()
    }

    private fun loadBitmapFromUri(uri: Uri): Bitmap? {
        return contentResolver.openInputStream(uri)?.use(BitmapFactory::decodeStream)
    }

    private fun createPreviewBitmap(original: Bitmap, maxSize: Int): Bitmap {
        val width = original.width
        val height = original.height

        println("原图尺寸: $width x $height")
        println("预览图尺寸限制: $maxSize x $maxSize")

        // 处理原图尺寸不超过 1080x1080 的情况
        if (width <= maxSize && height <= maxSize) {
            println("原图尺寸合适，创建独立副本")
            // 使用 Bitmap.copy 创建独立副本，避免内存引用相同的问题
            // 确保 config 不为空，使用默认配置 ARGB_8888 作为 fallback
            val config = original.config ?: Bitmap.Config.ARGB_8888
            return original.copy(config, false)  // false 表示只读副本
        }

        println("原图尺寸过大，需要缩小")
        // 计算缩放比例（只缩小，不放大）
        val scaleRatio = if (width > height) {
            maxSize.toFloat() / width
        } else {
            maxSize.toFloat() / height
        }

        val scaledWidth = (width * scaleRatio).toInt()
        val scaledHeight = (height * scaleRatio).toInt()
        println("预览图尺寸: $scaledWidth x $scaledHeight")

        // 创建缩小版的预览图
        return Bitmap.createScaledBitmap(original, scaledWidth, scaledHeight, true)
    }
}

@Composable
fun RegionSelectionScreen(
    originalBitmap: Bitmap,
    previewBitmap: Bitmap,
    onCancel: () -> Unit,
    onConfirm: (FloatRect) -> Unit,
) {
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    var selectionRect by remember { mutableStateOf<FloatRect?>(null) }
    var dragMode by remember { mutableStateOf<SelectionDragMode?>(null) }
    var dragStartState by remember { mutableStateOf<SelectionDragState?>(null) }
    val density = LocalDensity.current
    val edgeTouchTargetPx = with(density) { 20.dp.toPx() }
    val cornerTouchTargetPx = with(density) { 30.dp.toPx() }
    val handleRadiusPx = with(density) { 8.dp.toPx() }
    val minSelectionSizePx = with(density) { 25.dp.toPx() }

    // 计算预览图到 Canvas 的映射
    val displayMapping = remember(canvasSize, previewBitmap.width, previewBitmap.height) {
        if (canvasSize.width == 0 || canvasSize.height == 0) {
            null
        } else {
            DisplayMappingCalculator.calculate(
                sourceWidth = previewBitmap.width,
                sourceHeight = previewBitmap.height,
                containerWidth = canvasSize.width,
                containerHeight = canvasSize.height,
            )
        }
    }

    LaunchedEffect(displayMapping) {
        val mapping = displayMapping ?: return@LaunchedEffect
        if (selectionRect == null) {
            selectionRect = createInitialSelection(mapping.displayRect)
        }
    }

    // 计算原图尺寸与预览图尺寸的缩放比例
    val scaleRatio = remember(originalBitmap, previewBitmap) {
        if (originalBitmap.width == previewBitmap.width && originalBitmap.height == previewBitmap.height) {
            1.0f
        } else {
            originalBitmap.width.toFloat() / previewBitmap.width.toFloat()
        }
    }

    // 坐标映射：预览图坐标 → 原图坐标
    val originalSelection = remember(selectionRect, displayMapping, scaleRatio) {
        mapSelectionToOriginalRect(
            selectionRect = selectionRect,
            displayMapping = displayMapping,
            previewBitmap = previewBitmap,
            originalBitmap = originalBitmap,
            scaleRatio = scaleRatio
        )
    }

    Box(modifier = Modifier.fillMaxSize()) {
        // 优化：缓存 Matrix 和 Paint 对象，避免每帧创建新实例
        val matrix = remember { Matrix() }
        val bitmapPaint = remember {
            AndroidPaint().apply {
                isAntiAlias = true
                isFilterBitmap = true
            }
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { canvasSize = it }
                .pointerInput(displayMapping) {
                    detectDragGestures(
                        onDragStart = { offset ->
                            val mapping = displayMapping ?: return@detectDragGestures
                            val currentSelection = selectionRect ?: createInitialSelection(mapping.displayRect)
                            val mode = resolveDragMode(
                                point = offset,
                                selectionRect = currentSelection,
                                edgeTouchTargetPx = edgeTouchTargetPx,
                                cornerTouchTargetPx = cornerTouchTargetPx,
                            )
                            dragMode = mode
                            dragStartState = SelectionDragState(
                                pointer = offset,
                                rect = currentSelection,
                            )
                            if (mode == SelectionDragMode.Create) {
                                selectionRect = FloatRect(
                                    left = offset.x,
                                    top = offset.y,
                                    right = offset.x,
                                    bottom = offset.y,
                                ).clamp(mapping.displayRect)
                            }
                        },
                        onDrag = { change, _ ->
                            change.consume()
                            val mapping = displayMapping ?: return@detectDragGestures
                            val startState = dragStartState ?: return@detectDragGestures
                            val mode = dragMode ?: return@detectDragGestures
                            selectionRect = updateSelectionRect(
                                startState = startState,
                                currentPointer = change.position,
                                mode = mode,
                                bounds = mapping.displayRect,
                                minSelectionSize = minSelectionSizePx,
                            )
                        },
                        onDragEnd = {
                            dragMode = null
                            dragStartState = null
                        },
                        onDragCancel = {
                            dragMode = null
                            dragStartState = null
                        },
                    )
                }
        ) {
            val mapping = displayMapping
            if (mapping != null) {
                drawIntoCanvas { canvas ->
                    // 复用 matrix 对象，避免反复创建
                    matrix.reset()
                    matrix.postScale(mapping.scale, mapping.scale)
                    matrix.postTranslate(mapping.displayRect.left, mapping.displayRect.top)
                    canvas.nativeCanvas.drawBitmap(
                        previewBitmap,
                        matrix,
                        bitmapPaint,
                    )
                }

                drawRect(
                    color = Color.White.copy(alpha = 0.14f),
                    topLeft = Offset(mapping.displayRect.left, mapping.displayRect.top),
                    size = Size(mapping.displayRect.width, mapping.displayRect.height),
                    style = Stroke(width = 1.5f),
                )
            }

            val currentSelection = selectionRect
            if (mapping != null && currentSelection != null && !currentSelection.isEmpty) {
                val clippedSelection = currentSelection.clamp(mapping.displayRect)

                drawSelectionMask(mapping.displayRect, clippedSelection)

                drawRect(
                    color = Color(0xFFFF8A3D),
                    topLeft = Offset(clippedSelection.left, clippedSelection.top),
                    size = Size(clippedSelection.width, clippedSelection.height),
                    style = Stroke(width = 4f),
                )

                drawSelectionHandles(
                    rect = clippedSelection,
                    radiusPx = handleRadiusPx,
                )
                drawMoveHandle(rect = clippedSelection)
            }
        }

        Text(
            text = "拖动四角或四边调整大小，拖动框内中间可移动位置",
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 20.dp, start = 16.dp, end = 16.dp),
            color = Color.White,
            fontSize = 17.sp,
        )

        Row(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp, vertical = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedButton(
                onClick = onCancel,
                modifier = Modifier.weight(1f),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = Color.Black),
            ) {
                Text(text = "取消", color = Color.Black)
            }

            Button(
                onClick = {
                    val confirmedSelection = originalSelection ?: return@Button
                    onConfirm(confirmedSelection)
                },
                modifier = Modifier.weight(1f),
                enabled = originalSelection != null,
                colors = ButtonDefaults.buttonColors(contentColor = Color.Black),
            ) {
                Text(text = "确认", color = Color.Black)
            }
        }
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelectionMask(
    bounds: FloatRect,
    selection: FloatRect,
) {
    if (selection.top > bounds.top) {
        drawRect(
            color = Color.Black.copy(alpha = 0.44f),
            topLeft = Offset(bounds.left, bounds.top),
            size = Size(bounds.width, selection.top - bounds.top),
        )
    }
    if (selection.left > bounds.left) {
        drawRect(
            color = Color.Black.copy(alpha = 0.44f),
            topLeft = Offset(bounds.left, selection.top),
            size = Size(selection.left - bounds.left, selection.height),
        )
    }
    if (selection.right < bounds.right) {
        drawRect(
            color = Color.Black.copy(alpha = 0.44f),
            topLeft = Offset(selection.right, selection.top),
            size = Size(bounds.right - selection.right, selection.height),
        )
    }
    if (selection.bottom < bounds.bottom) {
        drawRect(
            color = Color.Black.copy(alpha = 0.44f),
            topLeft = Offset(bounds.left, selection.bottom),
            size = Size(bounds.width, bounds.bottom - selection.bottom),
        )
    }
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawSelectionHandles(
    rect: FloatRect,
    radiusPx: Float,
) {
    // 优化：避免每帧创建新的 Offset 列表
    // 直接使用坐标计算，减少临时对象
    // 角手柄
    drawCircle(
        color = Color.White,
        radius = radiusPx,
        center = Offset(rect.left, rect.top),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = radiusPx,
        center = Offset(rect.left, rect.top),
        style = Stroke(width = 2f),
    )
    drawCircle(
        color = Color.White,
        radius = radiusPx,
        center = Offset(rect.right, rect.top),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = radiusPx,
        center = Offset(rect.right, rect.top),
        style = Stroke(width = 2f),
    )
    drawCircle(
        color = Color.White,
        radius = radiusPx,
        center = Offset(rect.left, rect.bottom),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = radiusPx,
        center = Offset(rect.left, rect.bottom),
        style = Stroke(width = 2f),
    )
    drawCircle(
        color = Color.White,
        radius = radiusPx,
        center = Offset(rect.right, rect.bottom),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = radiusPx,
        center = Offset(rect.right, rect.bottom),
        style = Stroke(width = 2f),
    )

    // 边手柄
    val edgeRadius = radiusPx * 0.76f
    drawCircle(
        color = Color(0xFFFFF2E6),
        radius = edgeRadius,
        center = Offset((rect.left + rect.right) / 2f, rect.top),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = edgeRadius,
        center = Offset((rect.left + rect.right) / 2f, rect.top),
        style = Stroke(width = 1.6f),
    )
    drawCircle(
        color = Color(0xFFFFF2E6),
        radius = edgeRadius,
        center = Offset(rect.right, (rect.top + rect.bottom) / 2f),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = edgeRadius,
        center = Offset(rect.right, (rect.top + rect.bottom) / 2f),
        style = Stroke(width = 1.6f),
    )
    drawCircle(
        color = Color(0xFFFFF2E6),
        radius = edgeRadius,
        center = Offset((rect.left + rect.right) / 2f, rect.bottom),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = edgeRadius,
        center = Offset((rect.left + rect.right) / 2f, rect.bottom),
        style = Stroke(width = 1.6f),
    )
    drawCircle(
        color = Color(0xFFFFF2E6),
        radius = edgeRadius,
        center = Offset(rect.left, (rect.top + rect.bottom) / 2f),
    )
    drawCircle(
        color = Color(0xFFFF8A3D),
        radius = edgeRadius,
        center = Offset(rect.left, (rect.top + rect.bottom) / 2f),
        style = Stroke(width = 1.6f),
    )
}

private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawMoveHandle(
    rect: FloatRect,
) {
    if (rect.width < 72f || rect.height < 72f) {
        return
    }

    val centerX = (rect.left + rect.right) / 2f
    val centerY = (rect.top + rect.bottom) / 2f
    val lineHalfLength = 16f
    val lineColor = Color.White.copy(alpha = 0.92f)

    drawLine(
        color = lineColor,
        start = Offset(centerX - lineHalfLength, centerY),
        end = Offset(centerX + lineHalfLength, centerY),
        strokeWidth = 3.5f,
    )
    drawLine(
        color = lineColor,
        start = Offset(centerX, centerY - lineHalfLength),
        end = Offset(centerX, centerY + lineHalfLength),
        strokeWidth = 3.5f,
    )
}

private fun createInitialSelection(displayRect: FloatRect): FloatRect {
    val width = displayRect.width * 0.62f
    val height = displayRect.height * 0.28f
    val left = displayRect.left + (displayRect.width - width) / 2f
    val top = displayRect.top + (displayRect.height - height) / 2f
    return FloatRect(
        left = left,
        top = top,
        right = left + width,
        bottom = top + height,
    )
}

private fun mapSelectionToOriginalRect(
    selectionRect: FloatRect?,
    displayMapping: DisplayMapping?,
    previewBitmap: Bitmap,
    originalBitmap: Bitmap,
    scaleRatio: Float,
): FloatRect? {
    if (selectionRect == null || displayMapping == null || selectionRect.isEmpty) {
        return null
    }

    // 步骤1：预览图 Canvas 坐标 → 预览图 bitmap 坐标
    val previewBitmapRect = runCatching {
        CoordinateMapper.screenRectToBitmapRect(
            screenRect = selectionRect,
            mapping = displayMapping,
        )
    }.getOrNull() ?: return null

    if (previewBitmapRect.isEmpty) {
        return null
    }

    // 步骤2：预览图 bitmap 坐标 → 原图 bitmap 坐标
    // 由于预览图和原图保持相同的宽高比，只需要缩放坐标值
    return FloatRect(
        left = previewBitmapRect.left * scaleRatio,
        top = previewBitmapRect.top * scaleRatio,
        right = previewBitmapRect.right * scaleRatio,
        bottom = previewBitmapRect.bottom * scaleRatio,
    )
}

private fun resolveDragMode(
    point: Offset,
    selectionRect: FloatRect,
    edgeTouchTargetPx: Float,
    cornerTouchTargetPx: Float,
): SelectionDragMode {
    val topLeft = Offset(selectionRect.left, selectionRect.top)
    val topRight = Offset(selectionRect.right, selectionRect.top)
    val bottomLeft = Offset(selectionRect.left, selectionRect.bottom)
    val bottomRight = Offset(selectionRect.right, selectionRect.bottom)

    return when {
        point.isNear(topLeft, cornerTouchTargetPx) -> SelectionDragMode.TopLeft
        point.isNear(topRight, cornerTouchTargetPx) -> SelectionDragMode.TopRight
        point.isNear(bottomLeft, cornerTouchTargetPx) -> SelectionDragMode.BottomLeft
        point.isNear(bottomRight, cornerTouchTargetPx) -> SelectionDragMode.BottomRight
        point.isNearVerticalEdge(
            edgeX = selectionRect.left,
            minY = selectionRect.top,
            maxY = selectionRect.bottom,
            tolerance = edgeTouchTargetPx,
        ) -> SelectionDragMode.Left
        point.isNearVerticalEdge(
            edgeX = selectionRect.right,
            minY = selectionRect.top,
            maxY = selectionRect.bottom,
            tolerance = edgeTouchTargetPx,
        ) -> SelectionDragMode.Right
        point.isNearHorizontalEdge(
            edgeY = selectionRect.top,
            minX = selectionRect.left,
            maxX = selectionRect.right,
            tolerance = edgeTouchTargetPx,
        ) -> SelectionDragMode.Top
        point.isNearHorizontalEdge(
            edgeY = selectionRect.bottom,
            minX = selectionRect.left,
            maxX = selectionRect.right,
            tolerance = edgeTouchTargetPx,
        ) -> SelectionDragMode.Bottom
        selectionRect.contains(point) -> SelectionDragMode.Move
        else -> SelectionDragMode.Create
    }
}

private fun updateSelectionRect(
    startState: SelectionDragState,
    currentPointer: Offset,
    mode: SelectionDragMode,
    bounds: FloatRect,
    minSelectionSize: Float,
): FloatRect {
    val dx = currentPointer.x - startState.pointer.x
    val dy = currentPointer.y - startState.pointer.y
    val startRect = startState.rect

    // 优化：避免创建过多临时 FloatRect 对象，直接修改原有 rect 或复用变量
    val result = when (mode) {
        SelectionDragMode.Create -> FloatRect.normalized(
            startState.pointer.x,
            startState.pointer.y,
            currentPointer.x,
            currentPointer.y,
        ).clamp(bounds)
        SelectionDragMode.Move -> translateRectWithinBounds(startRect, dx, dy, bounds)
        SelectionDragMode.Left -> startRect.copy(
            left = (startRect.left + dx).coerceToRange(
                minimum = bounds.left,
                maximum = kotlin.math.max(bounds.left, startRect.right - minSelectionSize),
            )
        )
        SelectionDragMode.Right -> startRect.copy(
            right = (startRect.right + dx).coerceToRange(
                minimum = kotlin.math.min(bounds.right, startRect.left + minSelectionSize),
                maximum = bounds.right,
            )
        )
        SelectionDragMode.Top -> startRect.copy(
            top = (startRect.top + dy).coerceToRange(
                minimum = bounds.top,
                maximum = kotlin.math.max(bounds.top, startRect.bottom - minSelectionSize),
            )
        )
        SelectionDragMode.Bottom -> startRect.copy(
            bottom = (startRect.bottom + dy).coerceToRange(
                minimum = kotlin.math.min(bounds.bottom, startRect.top + minSelectionSize),
                maximum = bounds.bottom,
            )
        )
        SelectionDragMode.TopLeft -> startRect.copy(
            left = (startRect.left + dx).coerceToRange(
                minimum = bounds.left,
                maximum = kotlin.math.max(bounds.left, startRect.right - minSelectionSize),
            ),
            top = (startRect.top + dy).coerceToRange(
                minimum = bounds.top,
                maximum = kotlin.math.max(bounds.top, startRect.bottom - minSelectionSize),
            )
        )
        SelectionDragMode.TopRight -> startRect.copy(
            top = (startRect.top + dy).coerceToRange(
                minimum = bounds.top,
                maximum = kotlin.math.max(bounds.top, startRect.bottom - minSelectionSize),
            ),
            right = (startRect.right + dx).coerceToRange(
                minimum = kotlin.math.min(bounds.right, startRect.left + minSelectionSize),
                maximum = bounds.right,
            )
        )
        SelectionDragMode.BottomLeft -> startRect.copy(
            left = (startRect.left + dx).coerceToRange(
                minimum = bounds.left,
                maximum = kotlin.math.max(bounds.left, startRect.right - minSelectionSize),
            ),
            bottom = (startRect.bottom + dy).coerceToRange(
                minimum = kotlin.math.min(bounds.bottom, startRect.top + minSelectionSize),
                maximum = bounds.bottom,
            )
        )
        SelectionDragMode.BottomRight -> startRect.copy(
            right = (startRect.right + dx).coerceToRange(
                minimum = kotlin.math.min(bounds.right, startRect.left + minSelectionSize),
                maximum = bounds.right,
            ),
            bottom = (startRect.bottom + dy).coerceToRange(
                minimum = kotlin.math.min(bounds.bottom, startRect.top + minSelectionSize),
                maximum = bounds.bottom,
            )
        )
    }

    return result
}

private fun translateRectWithinBounds(
    rect: FloatRect,
    dx: Float,
    dy: Float,
    bounds: FloatRect,
): FloatRect {
    val maxLeft = bounds.right - rect.width
    val maxTop = bounds.bottom - rect.height
    val newLeft = (rect.left + dx).coerceIn(bounds.left, maxLeft)
    val newTop = (rect.top + dy).coerceIn(bounds.top, maxTop)
    return FloatRect(
        left = newLeft,
        top = newTop,
        right = newLeft + rect.width,
        bottom = newTop + rect.height,
    )
}

private fun FloatRect.contains(point: Offset): Boolean {
    return point.x in left..right && point.y in top..bottom
}

private fun Offset.isNear(target: Offset, tolerance: Float): Boolean {
    val dx = x - target.x
    val dy = y - target.y
    return dx * dx + dy * dy <= tolerance * tolerance
}

private fun Offset.isNearVerticalEdge(
    edgeX: Float,
    minY: Float,
    maxY: Float,
    tolerance: Float,
): Boolean {
    return kotlin.math.abs(x - edgeX) <= tolerance &&
        y in (minY - tolerance)..(maxY + tolerance)
}

private fun Offset.isNearHorizontalEdge(
    edgeY: Float,
    minX: Float,
    maxX: Float,
    tolerance: Float,
): Boolean {
    return kotlin.math.abs(y - edgeY) <= tolerance &&
        x in (minX - tolerance)..(maxX + tolerance)
}

private fun Float.coerceToRange(minimum: Float, maximum: Float): Float {
    if (minimum > maximum) {
        return maximum
    }
    return coerceIn(minimum, maximum)
}

private data class SelectionDragState(
    val pointer: Offset,
    val rect: FloatRect,
)

private enum class SelectionDragMode {
    Create,
    Move,
    Left,
    Right,
    Top,
    Bottom,
    TopLeft,
    TopRight,
    BottomLeft,
    BottomRight,
}
