package com.example.ocr.yemimi.ocrtool.selector

import com.example.ocr.yemimi.ocrtool.model.FloatRect
import com.example.ocr.yemimi.ocrtool.model.IntRect
import kotlin.math.ceil
import kotlin.math.floor

object CoordinateMapper {
    fun screenRectToBitmapRect(screenRect: FloatRect, mapping: DisplayMapping): IntRect {
        val clipped = screenRect.clamp(mapping.displayRect)
        require(!clipped.isEmpty) { "Selection is empty after clipping." }

        val displayRect = mapping.displayRect
        val left = floor((clipped.left - displayRect.left) / mapping.scale).toInt()
        val top = floor((clipped.top - displayRect.top) / mapping.scale).toInt()
        val right = ceil((clipped.right - displayRect.left) / mapping.scale).toInt()
        val bottom = ceil((clipped.bottom - displayRect.top) / mapping.scale).toInt()

        return Cropper.safeRect(
            imageWidth = mapping.sourceWidth,
            imageHeight = mapping.sourceHeight,
            input = IntRect(left, top, right, bottom),
        )
    }
}
