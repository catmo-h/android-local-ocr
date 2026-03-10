package com.example.ocr.yemimi.ocrtool.selector

import com.example.ocr.yemimi.ocrtool.model.IntRect
import com.example.ocr.yemimi.ocrtool.model.PathShape
import kotlin.math.ceil
import kotlin.math.floor

object Cropper {
    fun safeRect(
        imageWidth: Int,
        imageHeight: Int,
        input: IntRect,
    ): IntRect {
        require(imageWidth > 0) { "imageWidth must be > 0." }
        require(imageHeight > 0) { "imageHeight must be > 0." }

        val left = input.left.coerceIn(0, imageWidth)
        val top = input.top.coerceIn(0, imageHeight)
        val right = input.right.coerceIn(0, imageWidth)
        val bottom = input.bottom.coerceIn(0, imageHeight)
        require(right > left && bottom > top) { "Crop rect is empty after clipping." }

        return IntRect(left, top, right, bottom)
    }

    fun lassoBounds(
        imageWidth: Int,
        imageHeight: Int,
        path: PathShape,
    ): IntRect {
        val box = path.boundingBox()
        return safeRect(
            imageWidth = imageWidth,
            imageHeight = imageHeight,
            input = IntRect(
                left = floor(box.left).toInt(),
                top = floor(box.top).toInt(),
                right = ceil(box.right).toInt(),
                bottom = ceil(box.bottom).toInt(),
            ),
        )
    }
}

